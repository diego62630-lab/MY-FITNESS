package fr.fitzone.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioFocusRequest;
import android.speech.tts.UtteranceProgressListener;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.speech.tts.TextToSpeech;
import java.util.ArrayList;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public class RunLocationService extends Service implements LocationListener {
    public static final String ACTION_START="fr.fitzone.app.START";
    public static final String ACTION_PAUSE="fr.fitzone.app.PAUSE";
    public static final String ACTION_RESUME="fr.fitzone.app.RESUME";
    public static final String ACTION_STOP="fr.fitzone.app.STOP";
    private static final String PREF="fitzone_native_run";
    private static final String CHANNEL="fitzone_running";
    private LocationManager locationManager;
    private android.os.PowerManager.WakeLock wakeLock;
    private TextToSpeech tts;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private final AudioManager.OnAudioFocusChangeListener audioFocusListener = change -> {};
    private long startedAt, elapsedBeforePause;
    private double distanceMeters, weightKg=70, lastLat=Double.NaN, lastLon=Double.NaN;
    private long lastFixTime;
    private int nextKm=1;
    private boolean active=false, paused=false, finished=false;
    private final JSONArray points=new JSONArray();
    private final JSONArray splits=new JSONArray();

    @Override public void onCreate() {
        super.onCreate();
        locationManager=(LocationManager)getSystemService(LOCATION_SERVICE);
        audioManager=(AudioManager)getSystemService(AUDIO_SERVICE);
        tts=new TextToSpeech(this, status -> {
            if(status==TextToSpeech.SUCCESS) {
                if(Build.VERSION.SDK_INT>=21) {
                    AudioAttributes voiceAudio=new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                    tts.setAudioAttributes(voiceAudio);
                }
                tts.setLanguage(Locale.FRANCE);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) { abandonMusicAudioFocus(); }
                    @Override public void onError(String utteranceId) { abandonMusicAudioFocus(); }
                });
            }
        });
        createChannel();
        loadState();
        if(active) { acquireWakeLock(); if(!paused) startedAt=System.currentTimeMillis()-elapsedBeforePause*1000; startForeground(9,buildNotification(paused?"Course en pause":"GPS actif · course en cours")); if(!paused) requestUpdates(); }
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?null:intent.getAction();
        if(intent==null && active) { startForeground(9, buildNotification("GPS actif · course en cours")); if(!paused) requestUpdates(); }
        else if(ACTION_START.equals(action)) startRun(intent.getDoubleExtra("weight",70));
        else if(ACTION_PAUSE.equals(action)) pauseRun();
        else if(ACTION_RESUME.equals(action)) resumeRun();
        else if(ACTION_STOP.equals(action)) stopRun();
        return START_STICKY;
    }

    private void startRun(double weight) {
        if(active) return;
        weightKg=weight>20&&weight<300?weight:70;
        distanceMeters=0; elapsedBeforePause=0; startedAt=System.currentTimeMillis(); lastLat=Double.NaN; lastLon=Double.NaN; lastFixTime=0; nextKm=1;
        while(points.length()>0) points.remove(0);
        while(splits.length()>0) splits.remove(0);
        active=true; paused=false; finished=false; saveState();
        acquireWakeLock();
        startForeground(9, buildNotification("GPS actif · course en cours"));
        requestUpdates();
    }

    private void requestUpdates() {
        try {
            if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000,0,this);
            else if(checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER,2000,0,this);
        } catch(Exception ignored) {}
    }

    private void pauseRun() {
        if(!active||paused)return;
        elapsedBeforePause=elapsedSeconds(); paused=true;
        try{locationManager.removeUpdates(this);}catch(Exception ignored){}
        saveState(); updateNotification("Course en pause");
    }

    private void resumeRun() {
        if(!active||!paused)return;
        startedAt=System.currentTimeMillis()-elapsedBeforePause*1000; paused=false;
        requestUpdates(); saveState(); updateNotification("GPS actif · course en cours");
    }

    private void stopRun() {
        if(!active)return;
        try{locationManager.removeUpdates(this);}catch(Exception ignored){}
        active=false; paused=false; finished=true;
        saveState(); releaseWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private long elapsedSeconds() { return paused?elapsedBeforePause:Math.max(0,(System.currentTimeMillis()-startedAt)/1000); }

    @Override public void onLocationChanged(Location loc) {
        if(!active||paused||loc==null||loc.getAccuracy()>60)return;
        double lat=loc.getLatitude(),lon=loc.getLongitude();
        if(!Double.isNaN(lastLat)) {
            float[] result=new float[1]; Location.distanceBetween(lastLat,lastLon,lat,lon,result);
            double step=result[0];
            if(step>2&&step<100) {
                distanceMeters+=step;
                while(distanceMeters>=nextKm*1000) {
                    long elapsed=elapsedSeconds(); long previous=0;
                    for(int i=0;i<splits.length();i++) previous+=splits.optJSONObject(i).optLong("seconds",0);
                    long seconds=Math.max(1,elapsed-previous);
                    try{splits.put(new JSONObject().put("km",nextKm).put("seconds",seconds));}catch(Exception ignored){}
                    announce(nextKm,seconds);
                    nextKm++;
                }
            }
        }
        lastLat=lat;lastLon=lon;lastFixTime=System.currentTimeMillis();
        try{points.put(new JSONObject().put("lat",lat).put("lng",lon));}catch(Exception ignored){}
        saveState();
        updateNotification(String.format(Locale.FRANCE,"%.2f km · %s",distanceMeters/1000,formatTime(elapsedSeconds())));
    }

    private void announce(int km,long seconds) {
        if(tts==null)return;
        requestMusicAudioFocus();
        long min=seconds/60,sec=seconds%60;
        int calories=(int)Math.round(weightKg*1.03*km);
        String msg="Kilomètre "+km+" terminé. Allure : "+min+" minutes "+sec+" secondes au kilomètre. Environ "+calories+" kilocalories dépensées depuis le départ.";
        int result=tts.speak(msg,TextToSpeech.QUEUE_ADD,null,"fitzone-km-"+km);
        if(result==TextToSpeech.ERROR) abandonMusicAudioFocus();
    }

    // Demande temporairement la priorité audio pour que les lecteurs musicaux
    // compatibles baissent leur volume pendant l'annonce, puis la libère à la fin.
    private void requestMusicAudioFocus() {
        if(audioManager==null)return;
        try {
            if(Build.VERSION.SDK_INT>=26) {
                if(audioFocusRequest==null) audioFocusRequest=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setOnAudioFocusChangeListener(audioFocusListener)
                    .setWillPauseWhenDucked(false).build();
                audioManager.requestAudioFocus(audioFocusRequest);
            } else {
                audioManager.requestAudioFocus(audioFocusListener,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch(Exception ignored) {}
    }

    private void abandonMusicAudioFocus() {
        if(audioManager==null)return;
        try {
            if(Build.VERSION.SDK_INT>=26) {
                if(audioFocusRequest!=null)audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else audioManager.abandonAudioFocus(audioFocusListener);
        } catch(Exception ignored) {}
    }

    public static void clearFinished(Context context) { context.getSharedPreferences(PREF,MODE_PRIVATE).edit().putBoolean("finished",false).apply(); }

    public static String snapshot(Context context) {
        android.content.SharedPreferences p=context.getSharedPreferences(PREF,MODE_PRIVATE);
        try {
            JSONObject o=new JSONObject();
            o.put("active",p.getBoolean("active",false)); o.put("paused",p.getBoolean("paused",false));
            o.put("finished",p.getBoolean("finished",false)); o.put("distance",p.getFloat("distance",0));
            o.put("elapsed",p.getLong("elapsed",0)); o.put("points",new JSONArray(p.getString("points","[]")));
            o.put("splits",new JSONArray(p.getString("splits","[]")));
            o.put("accuracy",p.getFloat("accuracy",0));
            return o.toString();
        } catch(Exception e){return "{}";}
    }

    private void saveState() {
        getSharedPreferences(PREF,MODE_PRIVATE).edit().putBoolean("active",active).putBoolean("paused",paused)
            .putBoolean("finished",finished).putFloat("distance",(float)distanceMeters).putLong("elapsed",elapsedSeconds())
            .putString("points",points.toString()).putString("splits",splits.toString()).apply();
    }

    private void loadState() {
        android.content.SharedPreferences p=getSharedPreferences(PREF,MODE_PRIVATE);
        active=p.getBoolean("active",false); paused=p.getBoolean("paused",false); finished=p.getBoolean("finished",false);
        distanceMeters=p.getFloat("distance",0); elapsedBeforePause=p.getLong("elapsed",0);
        try {
            JSONArray oldPoints=new JSONArray(p.getString("points","[]")); for(int i=0;i<oldPoints.length();i++)points.put(oldPoints.get(i));
            JSONArray oldSplits=new JSONArray(p.getString("splits","[]")); for(int i=0;i<oldSplits.length();i++)splits.put(oldSplits.get(i));
        }catch(Exception ignored){}
        nextKm=splits.length()+1;
        if(active&&!paused) startedAt=System.currentTimeMillis()-elapsedBeforePause*1000;
    }

    private void acquireWakeLock() { try { android.os.PowerManager pm=(android.os.PowerManager)getSystemService(POWER_SERVICE); if(wakeLock==null) wakeLock=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"FITZONE:RunGps"); if(!wakeLock.isHeld()) wakeLock.acquire(12*60*60*1000L); } catch(Exception ignored){} }
    private void releaseWakeLock() { try { if(wakeLock!=null&&wakeLock.isHeld()) wakeLock.release(); } catch(Exception ignored){} }

    private void createChannel() {
        if(Build.VERSION.SDK_INT>=26) {
            NotificationChannel channel=new NotificationChannel(CHANNEL,"Course FITZONE",NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }
    private Notification buildNotification(String text) {
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        return b.setContentTitle("FITZONE · Course en cours").setContentText(text).setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentIntent(pi).setOngoing(true).build();
    }
    private void updateNotification(String text) { ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(9,buildNotification(text)); }
    private String formatTime(long s) { return String.format(Locale.FRANCE,"%02d:%02d:%02d",s/3600,(s%3600)/60,s%60); }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider,int status,Bundle extras) {}
    @Override public void onDestroy() { try{locationManager.removeUpdates(this);}catch(Exception ignored){} if(tts!=null)tts.shutdown(); releaseWakeLock(); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
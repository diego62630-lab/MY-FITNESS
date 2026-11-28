package fr.fitzone.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.Locale;

public class HandsFreeVoiceService extends Service {
    public static final String ACTION_START="fr.fitzone.app.VOICE_START";
    public static final String ACTION_STOP="fr.fitzone.app.VOICE_STOP";
    public static final String ACTION_TRANSCRIPT="fr.fitzone.app.VOICE_TRANSCRIPT";
    private static final String CHANNEL="fitzone_handsfree";
    private static final int NOTIFICATION_ID=12;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private PowerManager.WakeLock wakeLock;
    private boolean listening=false;
    private boolean waitingForCommand=false;
    private boolean restarting=false;

    @Override public void onCreate(){
        super.onCreate();
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"FITZONE:VoiceWake");
        createChannel();
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?null:intent.getAction();
        if(ACTION_STOP.equals(action)){stopListening();stopForeground(true);stopSelf();return START_NOT_STICKY;}
        if(ACTION_START.equals(action))startListening();
        return START_STICKY;
    }

    private void startListening(){
        if(listening)return;
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){stopSelf();return;}
        if(!SpeechRecognizer.isRecognitionAvailable(this)){notifyState("Reconnaissance vocale indisponible sur ce téléphone");stopSelf();return;}
        listening=true;
        try{wakeLock.acquire(8*60*60*1000L);}catch(Exception ignored){}
        startForeground(NOTIFICATION_ID,buildNotification("Micro actif · dis « FITZONE »"));
        createRecognizer();
        listenAgain(400);
    }

    private void createRecognizer(){
        if(recognizer!=null){try{recognizer.destroy();}catch(Exception ignored){}}
        recognizer=SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener(){
            @Override public void onReadyForSpeech(android.os.Bundle params){restarting=false;}
            @Override public void onBeginningOfSpeech(){}
            @Override public void onRmsChanged(float rmsdB){}
            @Override public void onBufferReceived(byte[] buffer){}
            @Override public void onEndOfSpeech(){}
            @Override public void onError(int error){if(listening)listenAgain(700);}
            @Override public void onResults(android.os.Bundle results){handleResults(results);if(listening)listenAgain(350);}
            @Override public void onPartialResults(android.os.Bundle partialResults){}
            @Override public void onEvent(int eventType,android.os.Bundle params){}
        });
    }

    private void listenAgain(long delay){
        if(!listening||restarting)return;
        restarting=true;
        handler.postDelayed(()->{
            restarting=false;
            if(!listening||recognizer==null)return;
            try{
                Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"fr-FR");
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"fr-FR");
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,false);
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3);
                recognizer.startListening(intent);
            }catch(Exception e){listenAgain(1200);}
        },delay);
    }

    private void handleResults(android.os.Bundle bundle){
        if(bundle==null)return;
        ArrayList<String> matches=bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if(matches==null||matches.isEmpty())return;
        String heard=matches.get(0).toLowerCase(Locale.FRANCE).trim();
        heard=heard.replace("fit zone","fitzone").replace("fit zon","fitzone");
        int wake=heard.indexOf("fitzone");
        if(wake>=0){
            String command=heard.substring(wake+7).trim();
            if(command.isEmpty()){
                waitingForCommand=true;
                notifyState("FITZONE réveillé · j'attends ta commande");
                speakPrompt();
            }else{
                waitingForCommand=false;
                sendTranscript(command);
            }
        }else if(waitingForCommand){
            waitingForCommand=false;
            sendTranscript(heard);
        }
    }

    private void sendTranscript(String text){
        Intent broadcast=new Intent(ACTION_TRANSCRIPT);
        broadcast.setPackage(getPackageName());
        broadcast.putExtra("text",text);
        sendBroadcast(broadcast);
        notifyState("Commande reçue · écoute active");
    }

    private void speakPrompt(){
        try{
            android.speech.tts.TextToSpeech tts=new android.speech.tts.TextToSpeech(this,status->{
                if(status==android.speech.tts.TextToSpeech.SUCCESS){
                    ttsSafeSpeak();
                }
            });
        }catch(Exception ignored){}
    }
    private void ttsSafeSpeak(){
        // Le retour vocal sera assuré par le coach FITZONE quand la commande sera transmise.
    }

    private void notifyState(String message){
        if(listening){NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.notify(NOTIFICATION_ID,buildNotification(message));}
    }

    private Notification buildNotification(String message){
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent content=PendingIntent.getActivity(this,21,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Intent stop=new Intent(this,HandsFreeVoiceService.class);stop.setAction(ACTION_STOP);
        PendingIntent stopPending=PendingIntent.getService(this,22,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("FITZONE · mode mains libres").setContentText(message).setOngoing(true).setContentIntent(content).addAction(android.R.drawable.ic_media_pause,"Arrêter",stopPending);
        return b.build();
    }

    private void createChannel(){
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel c=new NotificationChannel(CHANNEL,"Assistant vocal FITZONE",NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Indique lorsque l'écoute mains libres est active");
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }

    private void stopListening(){
        listening=false;waitingForCommand=false;handler.removeCallbacksAndMessages(null);
        if(recognizer!=null){try{recognizer.cancel();recognizer.destroy();}catch(Exception ignored){}recognizer=null;}
        if(wakeLock!=null&&wakeLock.isHeld())try{wakeLock.release();}catch(Exception ignored){}
    }
    @Override public void onDestroy(){stopListening();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
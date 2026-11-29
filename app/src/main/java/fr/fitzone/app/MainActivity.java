package fr.fitzone.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import java.util.Locale;
import java.util.ArrayList;
import android.os.Build;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient.FileChooserParams;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final String FITZONE_URL = "https://diego62630-lab.github.io/MY-FITNESS/";
    private static final int PERMISSION_REQUEST = 41;
    private WebView webView;
    private PermissionRequest pendingAudioRequest;
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech textToSpeech;
    private boolean textToSpeechReady = false;
    private String pendingSpeech = null;
    private static final int FILE_CHOOSER_REQUEST = 73;
    private ValueCallback<Uri[]> pendingFileChooser;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initNativeSpeech();
        webView = new WebView(this);
        setContentView(webView);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setGeolocationEnabled(true);
        webView.addJavascriptInterface(new FitZoneBridge(), "FITZONE_NATIVE");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (pendingFileChooser != null) {
                    pendingFileChooser.onReceiveValue(null);
                    pendingFileChooser = null;
                }
                pendingFileChooser = filePathCallback;
                try {
                    Intent intent = fileChooserParams.createIntent();
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                } catch (Exception e) {
                    pendingFileChooser = null;
                    filePathCallback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean trustedOrigin = request.getOrigin() != null
                        && "diego62630-lab.github.io".equals(request.getOrigin().getHost());
                    boolean asksForAudio = false;
                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                            asksForAudio = true;
                            break;
                        }
                    }
                    if (!trustedOrigin || !asksForAudio) {
                        request.deny();
                        return;
                    }
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    } else {
                        // Keep the WebView request pending until Android's runtime permission dialog is answered.
                        pendingAudioRequest = request;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PERMISSION_REQUEST + 1);
                    }
                });
            }
        });
        requestNeededPermissions();
        webView.loadUrl(FITZONE_URL);
    }

    private void requestNeededPermissions() {
        java.util.ArrayList<String> permissions = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!permissions.isEmpty()) requestPermissions(permissions.toArray(new String[0]), PERMISSION_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST + 1 && pendingAudioRequest != null) {
            PermissionRequest request = pendingAudioRequest;
            pendingAudioRequest = null;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            } else {
                request.deny();
            }
        }
    }

    private void initNativeSpeech() {
        textToSpeech = new TextToSpeech(this, status -> runOnUiThread(() -> {
            if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                int languageStatus = textToSpeech.setLanguage(Locale.FRANCE);
                textToSpeech.setSpeechRate(1.0f);
                textToSpeechReady = languageStatus != TextToSpeech.LANG_MISSING_DATA
                    && languageStatus != TextToSpeech.LANG_NOT_SUPPORTED;
                if (textToSpeechReady && pendingSpeech != null) {
                    String message = pendingSpeech;
                    pendingSpeech = null;
                    speakNativeText(message);
                }
            } else {
                textToSpeechReady = false;
            }
        }));
    }

    private void speakNativeText(String message) {
        if (message == null || message.trim().isEmpty()) return;
        runOnUiThread(() -> {
            if (textToSpeech == null || !textToSpeechReady) {
                pendingSpeech = message;
                return;
            }
            if (Build.VERSION.SDK_INT >= 21) {
                textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null, "fitzone-assistant");
            } else {
                textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null);
            }
        });
    }

    private void stopNativeSpeech() {
        runOnUiThread(() -> {
            pendingSpeech = null;
            if (textToSpeech != null) textToSpeech.stop();
        });
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }


    private void sendVoiceStatus(String message) {
        if (webView == null) return;
        webView.evaluateJavascript("window.onFitZoneNativeSpeechStatus && window.onFitZoneNativeSpeechStatus(" + org.json.JSONObject.quote(message) + ")", null);
    }

    private void startNativeVoiceRecognition() {
        runOnUiThread(() -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                sendVoiceStatus("Autorisation du microphone Android manquante. Autorise le micro puis réessaie.");
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PERMISSION_REQUEST + 1);
                return;
            }
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                sendVoiceStatus("Aucun service de reconnaissance vocale Android disponible. Active la saisie vocale dans les paramètres du téléphone.");
                return;
            }
            stopNativeVoiceRecognition();
            try {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) { sendVoiceStatus("🎙️ Je t’écoute… parle maintenant."); }
                    @Override public void onBeginningOfSpeech() { sendVoiceStatus("🎙️ J’écoute ta voix…"); }
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() { sendVoiceStatus("Analyse de ta phrase…"); }
                    @Override public void onError(int error) {
                        String message = (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                            ? "Je n’ai pas compris. Appuie sur le micro et parle à nouveau."
                            : "La reconnaissance vocale Android a rencontré une erreur (" + error + "). Vérifie le service vocal et réessaie.";
                        sendVoiceStatus(message);
                        stopNativeVoiceRecognition();
                    }
                    @Override public void onResults(Bundle results) {
                        ArrayList<String> matches = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            String spoken = org.json.JSONObject.quote(matches.get(0));
                            if (webView != null) webView.evaluateJavascript("if(window.handleCoachVoice){window.handleCoachVoice(" + spoken + ");}", null);
                        } else {
                            sendVoiceStatus("Je n’ai pas reçu de phrase. Réessaie.");
                        }
                        stopNativeVoiceRecognition();
                    }
                    @Override public void onPartialResults(Bundle partialResults) {}
                    @Override public void onEvent(int eventType, Bundle params) {}
                });
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR");
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fr-FR");
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
                speechRecognizer.startListening(intent);
                sendVoiceStatus("Démarrage de la reconnaissance vocale Android…");
            } catch (Exception e) {
                sendVoiceStatus("Impossible de démarrer la reconnaissance vocale Android. Vérifie que le service vocal du téléphone est activé.");
                stopNativeVoiceRecognition();
            }
        });
    }

    private void stopNativeVoiceRecognition() {
        runOnUiThread(() -> {
            if (speechRecognizer != null) {
                try { speechRecognizer.cancel(); } catch (Exception ignored) {}
                try { speechRecognizer.destroy(); } catch (Exception ignored) {}
                speechRecognizer = null;
            }
        });
    }

    private class FitZoneBridge {
        @JavascriptInterface public void startVoiceRecognition() { startNativeVoiceRecognition(); }
        @JavascriptInterface public void stopVoiceRecognition() { stopNativeVoiceRecognition(); }
        @JavascriptInterface public boolean isNativeSpeechAvailable() { return SpeechRecognizer.isRecognitionAvailable(MainActivity.this); }
        @JavascriptInterface public void speakText(String message) { speakNativeText(message); }
        @JavascriptInterface public void stopSpeaking() { stopNativeSpeech(); }

        @JavascriptInterface
        public boolean startTracking(double weightKg) {
            if (!hasLocationPermission()) {
                runOnUiThread(() -> requestNeededPermissions());
                return false;
            }
            Intent intent = new Intent(MainActivity.this, RunLocationService.class);
            intent.setAction(RunLocationService.ACTION_START);
            intent.putExtra("weight", weightKg);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
            return true;
        }

        @JavascriptInterface public void pauseTracking() { sendServiceAction(RunLocationService.ACTION_PAUSE); }
        @JavascriptInterface public void resumeTracking() { sendServiceAction(RunLocationService.ACTION_RESUME); }
        @JavascriptInterface public void stopTracking() { sendServiceAction(RunLocationService.ACTION_STOP); }
        @JavascriptInterface public String snapshot() { return RunLocationService.snapshot(MainActivity.this); }
        @JavascriptInterface public void clearFinished() { RunLocationService.clearFinished(MainActivity.this); }

        private void sendServiceAction(String action) {
            Intent intent = new Intent(MainActivity.this, RunLocationService.class);
            intent.setAction(action);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST && pendingFileChooser != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            pendingFileChooser.onReceiveValue(results);
            pendingFileChooser = null;
        }
    }

    @Override protected void onDestroy() {
        stopNativeVoiceRecognition();
        stopNativeSpeech();
        if (textToSpeech != null) {
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed();
    }
}
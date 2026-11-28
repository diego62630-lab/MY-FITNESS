package fr.fitzone.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final String FITZONE_URL = "https://diego62630-lab.github.io/MY-FITNESS/";
    private static final int PERMISSION_REQUEST = 41;
    private WebView webView;
    private boolean pendingVoiceStart = false;
    private final BroadcastReceiver voiceReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String text = intent.getStringExtra("text");
            if (text != null && webView != null) {
                String quoted = org.json.JSONObject.quote(text);
                runOnUiThread(() -> webView.evaluateJavascript("window.handleNativeVoiceCommand && window.handleNativeVoiceCommand(" + quoted + ")", null));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setGeolocationEnabled(true);
        webView.addJavascriptInterface(new FitZoneBridge(), "FITZONE_NATIVE");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
        });
        requestNeededPermissions();
        IntentFilter voiceFilter = new IntentFilter(HandsFreeVoiceService.ACTION_TRANSCRIPT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(voiceReceiver, voiceFilter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(voiceReceiver, voiceFilter);
        webView.loadUrl(FITZONE_URL);
    }

    private void requestNeededPermissions() {
        java.util.ArrayList<String> permissions = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!permissions.isEmpty()) requestPermissions(permissions.toArray(new String[0]), PERMISSION_REQUEST);
    }

    private void startVoiceServiceIfAllowed() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        Intent intent = new Intent(MainActivity.this, HandsFreeVoiceService.class);
        intent.setAction(HandsFreeVoiceService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 42 && pendingVoiceStart) {
            pendingVoiceStart = false;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startVoiceServiceIfAllowed();
        }
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private class FitZoneBridge {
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
        @JavascriptInterface public void startVoiceListening() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingVoiceStart = true;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 42);
                } else startVoiceServiceIfAllowed();
            });
        }
        @JavascriptInterface public void stopVoiceListening() {
            Intent intent = new Intent(MainActivity.this, HandsFreeVoiceService.class);
            intent.setAction(HandsFreeVoiceService.ACTION_STOP);
            startService(intent);
        }

        private void sendServiceAction(String action) {
            Intent intent = new Intent(MainActivity.this, RunLocationService.class);
            intent.setAction(action);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        }
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(voiceReceiver); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed();
    }
}
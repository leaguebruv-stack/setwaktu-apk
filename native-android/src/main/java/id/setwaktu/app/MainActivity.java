package id.setwaktu.app;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

public class MainActivity extends BridgeActivity {
    private boolean receiverRegistered = false;
    private TextToSpeech textToSpeech;
    private boolean ttsReady = false;
    private String pendingSpeech = null;
    private String pendingSpeechLanguage = "id-ID";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver controlReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !TimerForegroundService.ACTION_CONTROL_EVENT.equals(intent.getAction())) return;
            String cmd = intent.getStringExtra(TimerForegroundService.EXTRA_CMD);
            if (cmd == null || cmd.isEmpty()) return;
            runOnUiThread(() -> {
                WebView wv = getBridge() != null ? getBridge().getWebView() : null;
                if (wv != null) {
                    String safeCmd = cmd.replace("'", "\\'");
                    wv.evaluateJavascript("window.onNativeTimerControl && window.onNativeTimerControl('" + safeCmd + "');", null);
                }
            });
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ApkUpdaterPlugin.class);
        super.onCreate(savedInstanceState);
        textToSpeech = new TextToSpeech(getApplicationContext(), status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) {
                int result = textToSpeech.setLanguage(new Locale("id", "ID"));
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech.setLanguage(Locale.getDefault());
                }
                if (pendingSpeech != null) {
                    speakPendingText();
                }
            }
        });
        runOnUiThread(() -> {
            WebView wv = getBridge() != null ? getBridge().getWebView() : null;
            if (wv != null) wv.addJavascriptInterface(new TimerBridge(), "SetWaktuNative");
        });
    }


    private void speakPendingText() {
        if (textToSpeech == null || !ttsReady || pendingSpeech == null) return;
        Locale locale = Locale.forLanguageTag(pendingSpeechLanguage);
        int result = textToSpeech.setLanguage(locale);
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            textToSpeech.setLanguage(Locale.getDefault());
        }
        String message = pendingSpeech;
        pendingSpeech = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null, "setwaktu-phase-" + System.currentTimeMillis());
        } else {
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null);
        }
    }

    @Override public void onStart() { super.onStart(); registerControlReceiver(); }
    @Override public void onStop() { unregisterControlReceiver(); super.onStop(); }

    private void registerControlReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter(TimerForegroundService.ACTION_CONTROL_EVENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(controlReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(controlReceiver, filter);
        receiverRegistered = true;
    }

    private void unregisterControlReceiver() {
        if (!receiverRegistered) return;
        try { unregisterReceiver(controlReceiver); } catch (IllegalArgumentException ignored) {}
        receiverRegistered = false;
    }

    @Override
    protected void onDestroy() {
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        super.onDestroy();
    }

    public class TimerBridge {
        @JavascriptInterface
        public void syncTimer(String jsonPayload) {
            try {
                JSONObject obj = new JSONObject(jsonPayload);
                Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
                intent.setAction(TimerForegroundService.ACTION_SYNC);
                intent.putExtra(TimerForegroundService.EXTRA_PHASE, obj.optString("phase", "WORK"));
                intent.putExtra(TimerForegroundService.EXTRA_PHASE_KEY, obj.optString("phaseKey", "WORK"));
                intent.putExtra(TimerForegroundService.EXTRA_QUEUE_INDEX, obj.optInt("queueIndex", 0));
                intent.putExtra(TimerForegroundService.EXTRA_TOTAL_REMAINING_SEC, obj.optInt("totalRemainingSec", 0));
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_PHASE, obj.optString("nextPhase", "REST"));
                intent.putExtra(TimerForegroundService.EXTRA_REMAINING_SEC, obj.optInt("remainingSec", 0));
                intent.putExtra(TimerForegroundService.EXTRA_ROUND, obj.optInt("round", 1));
                intent.putExtra(TimerForegroundService.EXTRA_TOTAL_ROUNDS, obj.optInt("totalRounds", 1));
                intent.putExtra(TimerForegroundService.EXTRA_RUNNING, obj.optBoolean("running", false));
                intent.putExtra(TimerForegroundService.EXTRA_COLOR_HEX, obj.optString("colorHex", "#E53935"));
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_COLOR_HEX, obj.optString("nextColorHex", "#8EF03C"));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent); else startService(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public String getTimerState() {
            return getSharedPreferences(TimerForegroundService.STATE_PREFS, MODE_PRIVATE)
                    .getString(TimerForegroundService.STATE_JSON, "{}");
        }

        @JavascriptInterface
        public void stopTimer() {
            Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
            intent.setAction(TimerForegroundService.ACTION_STOP);
            startService(intent);
        }

        @JavascriptInterface
        public void speakText(String text, String languageTag) {
            if (text == null || text.trim().isEmpty()) return;
            mainHandler.post(() -> {
                pendingSpeech = text;
                pendingSpeechLanguage = languageTag == null ? "id-ID" : languageTag;
                if (ttsReady) speakPendingText();
            });
        }

        @JavascriptInterface
        public void stopSpeech() {
            mainHandler.post(() -> {
                pendingSpeech = null;
                if (textToSpeech != null) textToSpeech.stop();
            });
        }

        @JavascriptInterface
        public boolean hasMediaAccess() {
            String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            if (enabled == null) return false;
            ComponentName component = new ComponentName(MainActivity.this, MediaSessionNotificationListener.class);
            return enabled.contains(component.flattenToString());
        }

        @JavascriptInterface
        public void openMediaAccessSettings() {
            try {
                Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public boolean controlMedia(String command) {
            if (!hasMediaAccess()) return false;
            try {
                MediaSessionManager manager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
                if (manager == null) return false;
                List<MediaController> sessions = manager.getActiveSessions(new ComponentName(MainActivity.this, MediaSessionNotificationListener.class));
                if (sessions == null || sessions.isEmpty()) return false;
                MediaController chosen = null;
                for (MediaController controller : sessions) {
                    PlaybackState state = controller.getPlaybackState();
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING) { chosen = controller; break; }
                    if (chosen == null && state != null) chosen = controller;
                }
                if (chosen == null) return false;
                MediaController.TransportControls controls = chosen.getTransportControls();
                PlaybackState state = chosen.getPlaybackState();
                if ("previous".equals(command)) controls.skipToPrevious();
                else if ("next".equals(command)) controls.skipToNext();
                else if ("toggle".equals(command)) {
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING) controls.pause(); else controls.play();
                } else return false;
                return true;
            } catch (RuntimeException e) { return false; }
        }
    }
}

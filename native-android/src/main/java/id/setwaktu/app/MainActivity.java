package id.setwaktu.app;

import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public class MainActivity extends BridgeActivity {
    private static final int REQ_EXPORT_BACKUP = 4107;
    private String pendingBackupJson = null;
    private boolean receiverRegistered = false;
    private TextToSpeech textToSpeech;
    private boolean ttsReady = false;
    private String lastTtsLangTag = "";
    private float pendingSpeechRate = 1.0f;
    private float pendingSpeechPitch = 1.0f;
    private String activeUtteranceId = "";
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus = false;
    private String pendingSpeech = null;
    private String pendingSpeechLanguage = "id-ID";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable focusTimeoutRunnable = this::abandonTtsAudioFocus;

    private void requestTtsAudioFocus() {
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return;
            if (!hasAudioFocus) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (audioFocusRequest == null) {
                        AudioAttributes attrs = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build();
                        audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                                .setAudioAttributes(attrs)
                                .setWillPauseWhenDucked(false)
                                .setOnAudioFocusChangeListener(focusChange -> {})
                                .build();
                    }
                    int res = audioManager.requestAudioFocus(audioFocusRequest);
                    hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
                } else {
                    int res = audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                    hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
                }
            }
            mainHandler.removeCallbacks(focusTimeoutRunnable);
            mainHandler.postDelayed(focusTimeoutRunnable, 6500L);
        } catch (Exception ignored) {}
    }

    private void abandonTtsAudioFocus() {
        mainHandler.removeCallbacks(focusTimeoutRunnable);
        activeUtteranceId = "";
        if (!hasAudioFocus) return;
        try {
            if (audioManager != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                    audioManager.abandonAudioFocusRequest(audioFocusRequest);
                } else {
                    audioManager.abandonAudioFocus(null);
                }
            }
        } catch (Exception ignored) {}
        hasAudioFocus = false;
    }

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
        super.onCreate(savedInstanceState);
        textToSpeech = new TextToSpeech(getApplicationContext(), status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady && textToSpeech != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    try {
                        AudioAttributes speechAttrs = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build();
                        textToSpeech.setAudioAttributes(speechAttrs);
                    } catch (Exception ignored) {}
                }
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        mainHandler.post(() -> {
                            if (utteranceId != null && utteranceId.equals(activeUtteranceId)) {
                                abandonTtsAudioFocus();
                            }
                        });
                    }
                    @Override public void onError(String utteranceId) {
                        mainHandler.post(() -> {
                            if (utteranceId != null && utteranceId.equals(activeUtteranceId)) {
                                abandonTtsAudioFocus();
                            }
                        });
                    }
                });
                int result = textToSpeech.setLanguage(new Locale("id", "ID"));
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech.setLanguage(Locale.getDefault());
                } else {
                    lastTtsLangTag = "id-ID";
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
        String targetTag = (pendingSpeechLanguage == null || pendingSpeechLanguage.trim().isEmpty()) ? "id-ID" : pendingSpeechLanguage.trim();
        if (!targetTag.equals(lastTtsLangTag)) {
            Locale locale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
                    ? Locale.forLanguageTag(targetTag)
                    : (targetTag.startsWith("en") ? Locale.US : new Locale("id", "ID"));
            int result = textToSpeech.setLanguage(locale);
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                locale = targetTag.startsWith("en") ? Locale.US : new Locale("id", "ID");
                result = textToSpeech.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech.setLanguage(Locale.getDefault());
                }
            }
            lastTtsLangTag = targetTag;
        }
        float basePitch = Math.max(0.6f, Math.min(1.5f, pendingSpeechPitch));
        textToSpeech.setSpeechRate(Math.max(0.6f, Math.min(1.6f, pendingSpeechRate)));
        textToSpeech.setPitch(basePitch);
        String message = pendingSpeech;
        pendingSpeech = null;
        String uttId = "setwaktu-phase-" + System.currentTimeMillis();
        activeUtteranceId = uttId;
        requestTtsAudioFocus();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, params, uttId);
        } else {
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        registerControlReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();
        runOnUiThread(() -> {
            WebView wv = getBridge() != null ? getBridge().getWebView() : null;
            if (wv != null) {
                wv.evaluateJavascript("window.restoreNativeTimerState && window.restoreNativeTimerState(true);", null);
            }
        });
    }

    @Override
    public void onStop() {
        unregisterControlReceiver();
        super.onStop();
    }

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

    private void notifyBackupExportResult(boolean ok, String reason) {
        runOnUiThread(() -> {
            WebView wv = getBridge() != null ? getBridge().getWebView() : null;
            if (wv != null) {
                String safeReason = (reason == null ? "" : reason).replace("'", "");
                wv.evaluateJavascript("window.onNativeBackupExport && window.onNativeBackupExport(" + ok + ", '" + safeReason + "');", null);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_EXPORT_BACKUP) {
            String payload = pendingBackupJson;
            pendingBackupJson = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && payload != null) {
                Uri uri = data.getData();
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        notifyBackupExportResult(false, "error");
                        return;
                    }
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    notifyBackupExportResult(true, "saved");
                } catch (Exception e) {
                    notifyBackupExportResult(false, "error");
                }
            } else if (resultCode == RESULT_CANCELED) {
                notifyBackupExportResult(false, "cancelled");
            } else {
                notifyBackupExportResult(false, "error");
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onDestroy() {
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        abandonTtsAudioFocus();
        super.onDestroy();
    }

    private void populateAudioPrefs(Intent intent, JSONObject obj) {
        if (obj.has("muted")) intent.putExtra(TimerForegroundService.EXTRA_MUTED, obj.optBoolean("muted", false));
        if (obj.has("voiceEnabled")) intent.putExtra(TimerForegroundService.EXTRA_VOICE_ENABLED, obj.optBoolean("voiceEnabled", true));
        if (obj.has("voiceRate")) intent.putExtra(TimerForegroundService.EXTRA_VOICE_RATE, (float) obj.optDouble("voiceRate", 1.0));
        if (obj.has("voicePitch")) intent.putExtra(TimerForegroundService.EXTRA_VOICE_PITCH, (float) obj.optDouble("voicePitch", 1.0));
        if (obj.has("voiceCountdown")) intent.putExtra(TimerForegroundService.EXTRA_VOICE_COUNTDOWN, obj.optBoolean("voiceCountdown", false));
        if (obj.has("voiceTiming")) intent.putExtra(TimerForegroundService.EXTRA_VOICE_TIMING, obj.optString("voiceTiming", "start"));
        if (obj.has("countdownSec")) intent.putExtra(TimerForegroundService.EXTRA_COUNTDOWN_SEC, obj.optInt("countdownSec", 3));
        if (obj.has("halfwayEnabled")) intent.putExtra(TimerForegroundService.EXTRA_HALFWAY_ENABLED, obj.optBoolean("halfwayEnabled", true));
        if (obj.has("hapticEnabled")) intent.putExtra(TimerForegroundService.EXTRA_HAPTIC_ENABLED, obj.optBoolean("hapticEnabled", true));
        if (obj.has("halfwayText")) intent.putExtra(TimerForegroundService.EXTRA_HALFWAY_TEXT, obj.optString("halfwayText", "Setengah jalan!"));
        if (obj.has("tenSecText")) intent.putExtra(TimerForegroundService.EXTRA_TEN_SEC_TEXT, obj.optString("tenSecText", "10 detik lagi"));
        if (obj.has("doneLabel")) intent.putExtra(TimerForegroundService.EXTRA_DONE_LABEL, obj.optString("doneLabel", "Selesai"));
        if (obj.has("lang")) intent.putExtra(TimerForegroundService.EXTRA_LANG, obj.optString("lang", "id"));
        if (obj.has("themeMode")) intent.putExtra(TimerForegroundService.EXTRA_THEME_MODE, obj.optString("themeMode", "dark"));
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
                intent.putExtra(TimerForegroundService.EXTRA_PHASE_DURATION_SEC, obj.optInt("phaseDurationSec", 0));
                intent.putExtra(TimerForegroundService.EXTRA_QUEUE_INDEX, obj.optInt("queueIndex", 0));
                intent.putExtra(TimerForegroundService.EXTRA_TOTAL_REMAINING_SEC, obj.optInt("totalRemainingSec", 0));
                if (obj.has("elapsedSec")) intent.putExtra(TimerForegroundService.EXTRA_ELAPSED_SEC, obj.optInt("elapsedSec", 0));
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_PHASE, obj.optString("nextPhase", "REST"));
                intent.putExtra(TimerForegroundService.EXTRA_REMAINING_SEC, obj.optInt("remainingSec", 0));
                intent.putExtra(TimerForegroundService.EXTRA_ROUND, obj.optInt("round", 1));
                intent.putExtra(TimerForegroundService.EXTRA_TOTAL_ROUNDS, obj.optInt("totalRounds", 1));
                intent.putExtra(TimerForegroundService.EXTRA_RUNNING, obj.optBoolean("running", false));
                intent.putExtra(TimerForegroundService.EXTRA_COLOR_HEX, obj.optString("colorHex", "#E53935"));
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_COLOR_HEX, obj.optString("nextColorHex", "#8EF03C"));
                intent.putExtra(TimerForegroundService.EXTRA_QUEUE_JSON, obj.optString("queueJson", ""));
                intent.putExtra(TimerForegroundService.EXTRA_SYNC_SEQ, obj.optLong("syncSeq", 0L));
                intent.putExtra(TimerForegroundService.EXTRA_PRESERVE_CLOCK, obj.optBoolean("preserveClock", false));
                intent.putExtra(TimerForegroundService.EXTRA_ANNOUNCE_PHASE, obj.optBoolean("announcePhase", false));
                intent.putExtra(TimerForegroundService.EXTRA_BEEP_MODE, obj.optString("beepMode", ""));
                populateAudioPrefs(intent, obj);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent); else startService(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void updateTimerPrefs(String jsonPayload) {
            try {
                if (!TimerForegroundService.isActive()) return;
                JSONObject obj = new JSONObject(jsonPayload);
                Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
                intent.setAction(TimerForegroundService.ACTION_UPDATE_PREFS);
                populateAudioPrefs(intent, obj);
                startService(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public boolean isTimerServiceActive() {
            return TimerForegroundService.isActive();
        }

        @JavascriptInterface
        public void duckAudio(int durationMs) {
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am == null) return;
                int dur = Math.max(120, Math.min(4000, durationMs));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(attrs)
                            .setWillPauseWhenDucked(false)
                            .build();
                    am.requestAudioFocus(req);
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        try { am.abandonAudioFocusRequest(req); } catch (Exception ignored) {}
                    }, dur);
                } else {
                    am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        try { am.abandonAudioFocus(null); } catch (Exception ignored) {}
                    }, dur);
                }
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public String getTimerState() {
            return getSharedPreferences(TimerForegroundService.STATE_PREFS, MODE_PRIVATE)
                    .getString(TimerForegroundService.STATE_JSON, "{}");
        }

        @JavascriptInterface
        public void stopTimer() {
            try {
                Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
                intent.setAction(TimerForegroundService.ACTION_STOP);
                startService(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void speakText(String text, String languageTag) {
            speakTextWithOptions(text, languageTag, 1.0f, 1.0f);
        }

        @JavascriptInterface
        public void speakTextWithOptions(String text, String languageTag, float rate, float pitch) {
            if (text == null || text.trim().isEmpty()) return;
            mainHandler.post(() -> {
                pendingSpeech = text;
                pendingSpeechLanguage = languageTag == null ? "id-ID" : languageTag;
                pendingSpeechRate = rate > 0f ? rate : 1.0f;
                pendingSpeechPitch = pitch > 0f ? pitch : 1.0f;
                if (ttsReady) speakPendingText();
            });
        }

        @JavascriptInterface
        public boolean saveImageToGallery(String dataUrlOrBase64, String fileName) {
            try {
                if (dataUrlOrBase64 == null || dataUrlOrBase64.trim().isEmpty()) return false;
                String base64 = dataUrlOrBase64;
                int comma = base64.indexOf(',');
                if (comma >= 0) base64 = base64.substring(comma + 1);
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                String safeName = (fileName == null || fileName.trim().isEmpty())
                        ? ("setwaktu-summary-" + System.currentTimeMillis() + ".png")
                        : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
                if (!safeName.toLowerCase(Locale.ROOT).endsWith(".png")) safeName += ".png";

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SetWaktu");
                    values.put(MediaStore.Images.Media.IS_PENDING, 1);
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) return false;
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) return false;
                        out.write(bytes);
                        out.flush();
                    }
                    values.clear();
                    values.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(uri, values, null, null);
                    return true;
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SetWaktu");
                    if (!dir.exists() && !dir.mkdirs()) return false;
                    File outFile = new File(dir, safeName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(bytes);
                        fos.flush();
                    }
                    sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(outFile)));
                    return true;
                }
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void vibrate(long durationMs) {
            try {
                long ms = Math.max(20L, Math.min(durationMs, 1000L));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                    if (vm != null) {
                        vm.getDefaultVibrator().vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                    }
                } else {
                    Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (v != null && v.hasVibrator()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                        } else {
                            v.vibrate(ms);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void stopSpeech() {
            abandonTtsAudioFocus();
            mainHandler.post(() -> {
                pendingSpeech = null;
                if (textToSpeech != null) textToSpeech.stop();
            });
        }

        @JavascriptInterface
        public boolean exportBackupJson(String jsonContent, String fileName) {
            if (jsonContent == null || jsonContent.trim().isEmpty()) {
                notifyBackupExportResult(false, "error");
                return false;
            }
            String safeName = (fileName == null || fileName.trim().isEmpty())
                    ? "setwaktu-backup.json"
                    : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (!safeName.toLowerCase(Locale.ROOT).endsWith(".json")) safeName += ".json";
            final String finalSafeName = safeName;
            pendingBackupJson = jsonContent;
            mainHandler.post(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/json");
                    intent.putExtra(Intent.EXTRA_TITLE, finalSafeName);
                    startActivityForResult(intent, REQ_EXPORT_BACKUP);
                } catch (Exception e) {
                    pendingBackupJson = null;
                    notifyBackupExportResult(false, "error");
                }
            });
            return true;
        }
    }
}

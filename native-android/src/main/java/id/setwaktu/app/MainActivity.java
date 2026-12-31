package id.setwaktu.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Base64;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Set;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

import org.json.JSONObject;

import java.util.Locale;

public class MainActivity extends BridgeActivity {
    private boolean receiverRegistered = false;
    private TextToSpeech textToSpeech;
    private boolean ttsReady = false;
    private String pendingSpeechGender = "female";
    private float pendingSpeechRate = 1.0f;
    private float pendingSpeechPitch = 1.0f;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;

    private void requestTtsAudioFocus() {
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest == null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                    audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(focusChange -> {})
                        .build();
                }
                audioManager.requestAudioFocus(audioFocusRequest);
            } else {
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Exception ignored) {}
    }

    private void abandonTtsAudioFocus() {
        try {
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                audioManager.abandonAudioFocus(null);
            }
        } catch (Exception ignored) {}
    }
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
        super.onCreate(savedInstanceState);
        textToSpeech = new TextToSpeech(getApplicationContext(), status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) {
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) { abandonTtsAudioFocus(); }
                    @Override public void onError(String utteranceId) { abandonTtsAudioFocus(); }
                });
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


    private boolean applyPreferredVoice(Locale locale, String gender) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || textToSpeech == null) return false;
        try {
            Set<Voice> voices = textToSpeech.getVoices();
            if (voices == null || voices.isEmpty()) return false;
            String want = "male".equalsIgnoreCase(gender) ? "male" : "female";
            String langCode = locale.getLanguage().toLowerCase(Locale.ROOT);
            Voice matched = null;
            Voice fallbackLang = null;
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                String vLang = v.getLocale().getLanguage().toLowerCase(Locale.ROOT);
                if (!vLang.equals(langCode)) continue;
                if (fallbackLang == null) fallbackLang = v;
                String vName = (v.getName() == null ? "" : v.getName()).toLowerCase(Locale.ROOT);
                Set<String> feats = v.getFeatures();
                String featStr = feats == null ? "" : feats.toString().toLowerCase(Locale.ROOT);
                if (want.equals("male")) {
                    if (vName.contains("male") && !vName.contains("female")
                            || vName.contains("-b-") || vName.contains("-d-") || vName.contains("#male")
                            || (featStr.contains("male") && !featStr.contains("female"))) {
                        matched = v;
                        break;
                    }
                } else {
                    if (vName.contains("female")
                            || vName.contains("-a-") || vName.contains("-c-") || vName.contains("#female")
                            || featStr.contains("female")) {
                        matched = v;
                        break;
                    }
                }
            }
            if (matched != null) {
                textToSpeech.setVoice(matched);
                return true;
            }
            if (fallbackLang != null) {
                textToSpeech.setVoice(fallbackLang);
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void speakPendingText() {
        if (textToSpeech == null || !ttsReady || pendingSpeech == null) return;
        Locale locale = Locale.forLanguageTag(pendingSpeechLanguage);
        int result = textToSpeech.setLanguage(locale);
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            locale = Locale.getDefault();
            textToSpeech.setLanguage(locale);
        }
        boolean matchedGenderVoice = applyPreferredVoice(locale, pendingSpeechGender);
        float basePitch = Math.max(0.6f, Math.min(1.5f, pendingSpeechPitch));
        if (!matchedGenderVoice) {
            basePitch = "male".equalsIgnoreCase(pendingSpeechGender) ? basePitch * 0.86f : basePitch * 1.08f;
        }
        textToSpeech.setSpeechRate(Math.max(0.6f, Math.min(1.6f, pendingSpeechRate)));
        textToSpeech.setPitch(Math.max(0.5f, Math.min(1.8f, basePitch)));
        String message = pendingSpeech;
        pendingSpeech = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            requestTtsAudioFocus();
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null, "setwaktu-phase-" + System.currentTimeMillis());
        } else {
            requestTtsAudioFocus();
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
    public void onDestroy() {
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        abandonTtsAudioFocus();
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
                intent.putExtra(TimerForegroundService.EXTRA_QUEUE_JSON, obj.optString("queueJson", ""));
                intent.putExtra(TimerForegroundService.EXTRA_THEME_MODE, obj.optString("themeMode", "dark"));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent); else startService(intent);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void duckAudio(int durationMs) {
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(android.content.Context.AUDIO_SERVICE);
                if (am == null) return;
                int dur = Math.max(120, Math.min(4000, durationMs));
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    android.media.AudioFocusRequest req = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(attrs)
                            .setWillPauseWhenDucked(false)
                            .build();
                    am.requestAudioFocus(req);
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        try { am.abandonAudioFocusRequest(req); } catch (Exception ignored) {}
                    }, dur);
                } else {
                    am.requestAudioFocus(null, android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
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
            Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
            intent.setAction(TimerForegroundService.ACTION_STOP);
            startService(intent);
        }

        @JavascriptInterface
        public void speakText(String text, String languageTag) {
            speakTextWithOptions(text, languageTag, "female", 1.0f, 1.0f);
        }

        @JavascriptInterface
        public void speakTextWithOptions(String text, String languageTag, String gender, float rate, float pitch) {
            if (text == null || text.trim().isEmpty()) return;
            mainHandler.post(() -> {
                pendingSpeech = text;
                pendingSpeechLanguage = languageTag == null ? "id-ID" : languageTag;
                pendingSpeechGender = (gender == null || gender.trim().isEmpty()) ? "female" : gender.trim().toLowerCase(Locale.ROOT);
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


    }
}

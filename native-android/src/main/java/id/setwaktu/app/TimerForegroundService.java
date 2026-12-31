package id.setwaktu.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TimerForegroundService extends Service {
    public static final String CHANNEL_ID = "setwaktu_timer_plus";
    public static final int NOTIF_ID = 4041;

    public static final String ACTION_SYNC = "id.setwaktu.app.action.SYNC";
    public static final String ACTION_UPDATE_PREFS = "id.setwaktu.app.action.UPDATE_PREFS";
    public static final String ACTION_TOGGLE = "id.setwaktu.app.action.TOGGLE";
    public static final String ACTION_PAUSE = "id.setwaktu.app.action.PAUSE";
    public static final String ACTION_RESUME = "id.setwaktu.app.action.RESUME";
    public static final String ACTION_STOP = "id.setwaktu.app.action.STOP";
    public static final String ACTION_CONTROL_EVENT = "id.setwaktu.app.action.CONTROL_EVENT";

    public static final String EXTRA_PHASE = "phase";
    public static final String EXTRA_PHASE_KEY = "phaseKey";
    public static final String EXTRA_PHASE_DURATION_SEC = "phaseDurationSec";
    public static final String EXTRA_QUEUE_INDEX = "queueIndex";
    public static final String EXTRA_TOTAL_REMAINING_SEC = "totalRemainingSec";
    public static final String EXTRA_ELAPSED_SEC = "elapsedSec";
    public static final String EXTRA_NEXT_PHASE = "nextPhase";
    public static final String EXTRA_DONE_LABEL = "doneLabel";
    public static final String EXTRA_LANG = "lang";
    public static final String EXTRA_REMAINING_SEC = "remainingSec";
    public static final String EXTRA_ROUND = "round";
    public static final String EXTRA_TOTAL_ROUNDS = "totalRounds";
    public static final String EXTRA_RUNNING = "running";
    public static final String EXTRA_COLOR_HEX = "colorHex";
    public static final String EXTRA_NEXT_COLOR_HEX = "nextColorHex";
    public static final String EXTRA_CMD = "cmd";
    public static final String EXTRA_QUEUE_JSON = "queueJson";
    public static final String EXTRA_THEME_MODE = "themeMode";
    public static final String EXTRA_SYNC_SEQ = "syncSeq";
    public static final String EXTRA_PRESERVE_CLOCK = "preserveClock";
    public static final String EXTRA_ANNOUNCE_PHASE = "announcePhase";
    public static final String EXTRA_BEEP_MODE = "beepMode";

    public static final String EXTRA_MUTED = "muted";
    public static final String EXTRA_VOICE_ENABLED = "voiceEnabled";
    public static final String EXTRA_VOICE_RATE = "voiceRate";
    public static final String EXTRA_VOICE_PITCH = "voicePitch";
    public static final String EXTRA_VOICE_COUNTDOWN = "voiceCountdown";
    public static final String EXTRA_VOICE_TIMING = "voiceTiming";
    public static final String EXTRA_COUNTDOWN_SEC = "countdownSec";
    public static final String EXTRA_HALFWAY_ENABLED = "halfwayEnabled";
    public static final String EXTRA_HAPTIC_ENABLED = "hapticEnabled";
    public static final String EXTRA_HALFWAY_TEXT = "halfwayText";
    public static final String EXTRA_TEN_SEC_TEXT = "tenSecText";

    public static final String STATE_PREFS = "setwaktu_native_timer_state";
    public static final String STATE_JSON = "state_json";

    private static volatile boolean serviceActive = false;

    public static boolean isActive() {
        return serviceActive;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService beepExecutor = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wakeLock;
    private Bitmap cachedIconBmp;

    // Native audio / TTS owned by foreground service so cues keep playing when screen is off
    private TextToSpeech textToSpeech;
    private boolean ttsReady = false;
    private String lastTtsLangTag = "";
    private String pendingSpeechText = null;
    private long pendingSpeechTimeMs = 0L;
    private String activeUtteranceId = "";
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus = false;

    private final Runnable focusTimeoutRunnable = this::abandonAudioFocusNow;
    private Runnable pendingSpeakRunnable = null;
    private final Runnable pendingSecondBeepRunnable = () -> playSineBeep(1318, 280, 0.30f, false);
    private final Runnable finishDetachRunnable = () -> {
        serviceActive = false;
        releaseWakeLock();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_DETACH);
            } else {
                stopForeground(false);
            }
        } catch (Exception ignored) {}
    };

    // Timer state
    private String phase = "WORK";
    private String phaseKey = "WORK";
    private String nextPhase = "REST";
    private String doneLabel = "Selesai";
    private String lang = "id";
    private int queueIndex = 0;
    private int totalRemainingSec = 45;
    private int workoutElapsedSec = 0;
    private boolean active = false;
    private boolean completed = false;
    private String runToken = "";
    private long syncSeq = 0L;
    private int remainingSec = 45;
    private int phaseDurationSec = 45;
    private int round = 1;
    private int totalRounds = 4;
    private boolean running = false;
    private boolean awaitingPausedSync = false;
    private boolean awaitingRunningSync = false;
    private long targetEndElapsedMs = 0L;
    private String colorHex = "#E53935";
    private String nextColorHex = "#8EF03C";
    private String queueJson = "";
    private String themeMode = "dark";
    private JSONArray queueArray = new JSONArray();

    // Audio / Cue preferences synced from JS
    private boolean muted = false;
    private boolean voiceEnabled = true;
    private float voiceRate = 1.0f;
    private float voicePitch = 1.0f;
    private boolean voiceCountdown = false;
    private String voiceTiming = "start";
    private int countdownSec = 3;
    private boolean halfwayEnabled = true;
    private boolean hapticEnabled = true;
    private String halfwayText = "Setengah jalan!";
    private String tenSecText = "10 detik lagi";

    private int lastHalfwayCueQueueIdx = -1;
    private int lastTenSecCueQueueIdx = -1;
    private int lastCountdownCueKey = -1;

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SetWaktu::TimerWakeLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4 * 60 * 60 * 1000L);
            }
        } catch (Exception ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {}
    }

    private void initTts() {
        try {
            textToSpeech = new TextToSpeech(getApplicationContext(), status -> {
                ttsReady = (status == TextToSpeech.SUCCESS);
                if (!ttsReady || textToSpeech == null) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    try {
                        AudioAttributes speechAttrs = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build();
                        textToSpeech.setAudioAttributes(speechAttrs);
                    } catch (Throwable ignored) {}
                }
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {}

                    @Override
                    public void onDone(String utteranceId) {
                        handler.post(() -> {
                            if (utteranceId != null && utteranceId.equals(activeUtteranceId)) {
                                abandonAudioFocusNow();
                            }
                        });
                    }

                    @Override
                    public void onError(String utteranceId) {
                        handler.post(() -> {
                            if (utteranceId != null && utteranceId.equals(activeUtteranceId)) {
                                abandonAudioFocusNow();
                            }
                        });
                    }
                });
                applyTtsLanguage();
                if (pendingSpeechText != null) {
                    long age = SystemClock.elapsedRealtime() - pendingSpeechTimeMs;
                    String text = pendingSpeechText;
                    pendingSpeechText = null;
                    if (age >= 0L && age < 5000L && !muted && voiceEnabled && running) {
                        speakTextNow(text, false);
                    }
                }
            });
        } catch (Throwable ignored) {
            ttsReady = false;
        }
    }

    private void applyTtsLanguage() {
        if (textToSpeech == null || !ttsReady) return;
        String langTag = "en".equalsIgnoreCase(lang) ? "en-US" : "id-ID";
        if (langTag.equals(lastTtsLangTag)) return;
        try {
            Locale target = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
                    ? Locale.forLanguageTag(langTag)
                    : ("en".equalsIgnoreCase(lang) ? Locale.US : new Locale("id", "ID"));
            int res = textToSpeech.setLanguage(target);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                Locale fallback = "en".equalsIgnoreCase(lang) ? Locale.US : new Locale("id", "ID");
                res = textToSpeech.setLanguage(fallback);
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech.setLanguage(Locale.getDefault());
                }
            }
            lastTtsLangTag = langTag;
        } catch (Throwable ignored) {}
    }

    private void requestAudioFocusWithTimeout(long timeoutMs) {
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
            handler.removeCallbacks(focusTimeoutRunnable);
            handler.postDelayed(focusTimeoutRunnable, Math.max(250L, Math.min(8000L, timeoutMs)));
        } catch (Throwable ignored) {}
    }

    private void abandonAudioFocusNow() {
        handler.removeCallbacks(focusTimeoutRunnable);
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
        } catch (Throwable ignored) {}
        hasAudioFocus = false;
    }

    private void cancelPendingSpeech() {
        if (pendingSpeakRunnable != null) {
            handler.removeCallbacks(pendingSpeakRunnable);
            pendingSpeakRunnable = null;
        }
        pendingSpeechText = null;
    }

    private void stopSpeechAndFocus() {
        cancelPendingSpeech();
        handler.removeCallbacks(pendingSecondBeepRunnable);
        try {
            if (textToSpeech != null) textToSpeech.stop();
        } catch (Throwable ignored) {}
        abandonAudioFocusNow();
    }

    private void speakTextNow(String text, boolean holdFocusIfMissing) {
        if (muted || !voiceEnabled || text == null || text.trim().isEmpty()) {
            if (!holdFocusIfMissing) abandonAudioFocusNow();
            return;
        }
        final String msg = text.trim();
        if (textToSpeech == null || !ttsReady) {
            pendingSpeechText = msg;
            pendingSpeechTimeMs = SystemClock.elapsedRealtime();
            return;
        }
        try {
            applyTtsLanguage();
            textToSpeech.setSpeechRate(Math.max(0.6f, Math.min(1.6f, voiceRate)));
            textToSpeech.setPitch(Math.max(0.6f, Math.min(1.5f, voicePitch)));
            String uttId = "sw-svc-" + SystemClock.elapsedRealtime() + "-" + queueIndex;
            activeUtteranceId = uttId;
            requestAudioFocusWithTimeout(6500L);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Bundle params = new Bundle();
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
                textToSpeech.speak(msg, TextToSpeech.QUEUE_FLUSH, params, uttId);
            } else {
                textToSpeech.speak(msg, TextToSpeech.QUEUE_FLUSH, null);
            }
        } catch (Throwable ignored) {
            abandonAudioFocusNow();
        }
    }

    private void playSineBeep(final int freqHz, final int durationMs, final float volume, final boolean holdFocusAfter) {
        if (muted) return;
        final int dur = Math.max(40, Math.min(1000, durationMs));
        final float vol = Math.max(0.05f, Math.min(0.60f, volume * 1.25f));
        final int sampleRate = 22050;
        final int numSamples = Math.max(1, (sampleRate * dur) / 1000);
        final short[] samples = new short[numSamples];
        final double omega = 2.0 * Math.PI * freqHz / sampleRate;
        final int attackSamples = Math.min(numSamples / 4, (sampleRate * 4) / 1000);
        for (int i = 0; i < numSamples; i++) {
            double t = (double) i / (double) numSamples;
            double env = Math.pow(0.01, t);
            if (attackSamples > 0 && i < attackSamples) {
                env *= ((double) i / (double) attackSamples);
            }
            double val = Math.sin(omega * i) * env * vol;
            int s = (int) Math.round(val * 32767.0);
            if (s > 32767) s = 32767;
            else if (s < -32768) s = -32768;
            samples[i] = (short) s;
        }
        final int byteSize = numSamples * 2;
        requestAudioFocusWithTimeout(holdFocusAfter ? 6500L : (dur + 380L));
        try {
            beepExecutor.execute(() -> {
                AudioTrack track = null;
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        AudioAttributes attrs = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build();
                        AudioFormat format = new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build();
                        track = new AudioTrack(attrs, format, byteSize, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
                    } else {
                        track = new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                                AudioFormat.ENCODING_PCM_16BIT, byteSize, AudioTrack.MODE_STATIC);
                    }
                    track.write(samples, 0, numSamples);
                    track.play();
                    Thread.sleep(dur + 80L);
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.stop(); } catch (Throwable ignored) {}
                        try { track.release(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private void playBeepAndSpeak(int freqHz, int durationMs, float volume, String speechText, long speakDelayMs) {
        cancelPendingSpeech();
        boolean willSpeak = !muted && voiceEnabled && speechText != null && !speechText.trim().isEmpty();
        if (!muted && freqHz > 0 && durationMs > 0) {
            playSineBeep(freqHz, durationMs, volume, willSpeak);
        }
        if (willSpeak) {
            final String txt = speechText.trim();
            if (speakDelayMs > 0L) {
                pendingSpeakRunnable = () -> {
                    pendingSpeakRunnable = null;
                    if (running) speakTextNow(txt, false);
                };
                handler.postDelayed(pendingSpeakRunnable, speakDelayMs);
            } else {
                speakTextNow(txt, false);
            }
        }
    }

    private void triggerHaptic(long durationMs) {
        if (!hapticEnabled) return;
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
        } catch (Throwable ignored) {}
    }

    private String getSpokenTextForCurrentPhase() {
        if (queueArray != null && queueIndex >= 0 && queueIndex < queueArray.length()) {
            JSONObject obj = queueArray.optJSONObject(queueIndex);
            if (obj != null) {
                String sp = safeString(obj.optString("spokenText"), "");
                if (!sp.isEmpty()) return sp;
            }
        }
        String pk = phaseKey != null ? phaseKey.toUpperCase(Locale.US) : "WORK";
        boolean isEn = "en".equalsIgnoreCase(lang);
        if (pk.contains("PREP")) return isEn ? "Preparation starts" : "Persiapan dimulai";
        if (pk.contains("REST")) return isEn ? "Rest time" : "Waktu istirahat";
        if (pk.contains("WORK")) return isEn ? "Work starts" : "Mulai kerja";
        return safeString(phase, pk);
    }

    private boolean isWorkPhase() {
        String pk = phaseKey != null ? phaseKey.toUpperCase(Locale.US) : "WORK";
        return !pk.contains("REST") && !pk.contains("PREP");
    }

    private void resetCueTrackers() {
        lastHalfwayCueQueueIdx = -1;
        lastTenSecCueQueueIdx = -1;
        lastCountdownCueKey = -1;
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            int prevRem = remainingSec;
            long diffMs = targetEndElapsedMs - now;
            remainingSec = (int) Math.max(0L, (diffMs + 999L) / 1000L);
            int delta = Math.max(0, prevRem - remainingSec);

            if (delta == 0 && remainingSec > 0) {
                scheduleNextTick(now);
                return;
            }

            totalRemainingSec = Math.max(remainingSec, totalRemainingSec - delta);
            workoutElapsedSec += delta;

            if (remainingSec <= 0) {
                if (queueArray != null && queueIndex + 1 < queueArray.length()) {
                    queueIndex++;
                    JSONObject nxtObj = queueArray.optJSONObject(queueIndex);
                    if (nxtObj != null) {
                        phaseKey = safeString(nxtObj.optString("k"), "WORK");
                        phase = safeString(nxtObj.optString("label"), phaseKey);
                        remainingSec = Math.max(1, nxtObj.optInt("s", 1));
                        phaseDurationSec = remainingSec;
                        round = Math.max(1, nxtObj.optInt("r", round));
                        totalRounds = Math.max(1, nxtObj.optInt("tot", totalRounds));
                        colorHex = safeColor(nxtObj.optString("colorHex"), colorHex);
                        JSONObject afterObj = (queueIndex + 1 < queueArray.length()) ? queueArray.optJSONObject(queueIndex + 1) : null;
                        if (afterObj != null) {
                            nextPhase = safeString(afterObj.optString("nextText"), afterObj.optString("k", "REST"));
                            nextColorHex = safeColor(afterObj.optString("colorHex"), "#10B981");
                        } else {
                            nextPhase = safeString(doneLabel, "en".equalsIgnoreCase(lang) ? "Done" : "Selesai");
                            nextColorHex = "#10B981";
                        }
                        targetEndElapsedMs = now + (remainingSec * 1000L);
                        int beepFreq = isWorkPhase() ? 1174 : 660;
                        playBeepAndSpeak(beepFreq, 220, 0.30f, getSpokenTextForCurrentPhase(), 150L);
                        triggerHaptic(160L);
                        persistState();
                        updateNotification();
                        sendControlBroadcast("sync");
                        scheduleNextTick(now);
                        return;
                    }
                }
                completeWorkout();
                return;
            }

            // Mid-phase cues — all run natively even when screen is off
            boolean spokeThisTick = false;
            if (halfwayEnabled && isWorkPhase() && phaseDurationSec >= 10) {
                int halfSec = phaseDurationSec / 2;
                if (prevRem > halfSec && remainingSec <= halfSec && lastHalfwayCueQueueIdx != queueIndex) {
                    lastHalfwayCueQueueIdx = queueIndex;
                    String hw = safeString(halfwayText, "en".equalsIgnoreCase(lang) ? "Halfway there!" : "Setengah jalan!");
                    playBeepAndSpeak(1046, 130, 0.25f, hw, 120L);
                    triggerHaptic(90L);
                    spokeThisTick = true;
                }
            }

            if (!spokeThisTick && "start_10s".equals(voiceTiming) && phaseDurationSec >= 15
                    && prevRem > 10 && remainingSec <= 10 && lastTenSecCueQueueIdx != queueIndex) {
                lastTenSecCueQueueIdx = queueIndex;
                String t10 = safeString(tenSecText, "en".equalsIgnoreCase(lang) ? "10 seconds left" : "10 detik lagi");
                if (!muted && voiceEnabled) {
                    speakTextNow(t10, false);
                    spokeThisTick = true;
                }
            }

            int cdKey = (queueIndex * 10000) + remainingSec;
            if (remainingSec > 0 && lastCountdownCueKey != cdKey) {
                boolean wantVoiceCd = !spokeThisTick && voiceCountdown && remainingSec <= 3;
                boolean wantBeepCd = countdownSec > 0 && remainingSec <= countdownSec;
                if (wantVoiceCd && wantBeepCd) {
                    lastCountdownCueKey = cdKey;
                    playBeepAndSpeak(880, 110, 0.22f, String.valueOf(remainingSec), 95L);
                } else if (wantVoiceCd) {
                    lastCountdownCueKey = cdKey;
                    if (!muted && voiceEnabled) speakTextNow(String.valueOf(remainingSec), false);
                } else if (wantBeepCd) {
                    lastCountdownCueKey = cdKey;
                    if (!muted) playSineBeep(880, 110, 0.22f, false);
                }
            }

            persistState();
            updateNotification();
            scheduleNextTick(now);
        }
    };

    private void scheduleNextTick(long now) {
        if (!running || remainingSec <= 0) return;
        long nextBoundaryMs = targetEndElapsedMs - ((remainingSec - 1L) * 1000L);
        long delay = nextBoundaryMs - now + 20L;
        if (delay < 150L) delay = 150L;
        if (delay > 1050L) delay = 1050L;
        handler.postDelayed(ticker, delay);
    }

    private void completeWorkout() {
        running = false;
        completed = true;
        remainingSec = 0;
        totalRemainingSec = 0;
        targetEndElapsedMs = 0L;
        nextPhase = safeString(doneLabel, "en".equalsIgnoreCase(lang) ? "Done" : "Selesai");
        runToken = "run-" + syncSeq + "-" + System.currentTimeMillis();
        handler.removeCallbacks(ticker);
        cancelPendingSpeech();
        releaseWakeLock();
        if (!muted) {
            playSineBeep(987, 160, 0.30f, false);
            handler.removeCallbacks(pendingSecondBeepRunnable);
            handler.postDelayed(pendingSecondBeepRunnable, 180L);
        }
        persistState();
        updateNotification();
        sendControlBroadcast("complete");
        handler.removeCallbacks(finishDetachRunnable);
        handler.postDelayed(finishDetachRunnable, 950L);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        initTts();
        try {
            cachedIconBmp = BitmapFactory.decodeResource(getResources(), R.drawable.ic_setwaktu_color);
        } catch (Exception ignored) {}
    }

    private void applyPrefsFromIntent(Intent intent) {
        if (intent.hasExtra(EXTRA_MUTED)) muted = intent.getBooleanExtra(EXTRA_MUTED, muted);
        if (intent.hasExtra(EXTRA_VOICE_ENABLED)) voiceEnabled = intent.getBooleanExtra(EXTRA_VOICE_ENABLED, voiceEnabled);
        if (intent.hasExtra(EXTRA_VOICE_RATE)) voiceRate = Math.max(0.6f, Math.min(1.6f, intent.getFloatExtra(EXTRA_VOICE_RATE, voiceRate)));
        if (intent.hasExtra(EXTRA_VOICE_PITCH)) voicePitch = Math.max(0.6f, Math.min(1.5f, intent.getFloatExtra(EXTRA_VOICE_PITCH, voicePitch)));
        if (intent.hasExtra(EXTRA_VOICE_COUNTDOWN)) voiceCountdown = intent.getBooleanExtra(EXTRA_VOICE_COUNTDOWN, voiceCountdown);
        if (intent.hasExtra(EXTRA_VOICE_TIMING)) voiceTiming = safeString(intent.getStringExtra(EXTRA_VOICE_TIMING), voiceTiming);
        if (intent.hasExtra(EXTRA_COUNTDOWN_SEC)) countdownSec = Math.max(0, intent.getIntExtra(EXTRA_COUNTDOWN_SEC, countdownSec));
        if (intent.hasExtra(EXTRA_HALFWAY_ENABLED)) halfwayEnabled = intent.getBooleanExtra(EXTRA_HALFWAY_ENABLED, halfwayEnabled);
        if (intent.hasExtra(EXTRA_HAPTIC_ENABLED)) hapticEnabled = intent.getBooleanExtra(EXTRA_HAPTIC_ENABLED, hapticEnabled);
        if (intent.hasExtra(EXTRA_HALFWAY_TEXT)) halfwayText = safeString(intent.getStringExtra(EXTRA_HALFWAY_TEXT), halfwayText);
        if (intent.hasExtra(EXTRA_TEN_SEC_TEXT)) tenSecText = safeString(intent.getStringExtra(EXTRA_TEN_SEC_TEXT), tenSecText);
        if (intent.hasExtra(EXTRA_DONE_LABEL)) doneLabel = safeString(intent.getStringExtra(EXTRA_DONE_LABEL), doneLabel);
        if (intent.hasExtra(EXTRA_LANG)) {
            String newLang = safeString(intent.getStringExtra(EXTRA_LANG), lang);
            if (!newLang.equalsIgnoreCase(lang)) {
                lang = newLang;
                lastTtsLangTag = "";
            }
        }
        String incomingTheme = intent.getStringExtra(EXTRA_THEME_MODE);
        if (incomingTheme != null && !incomingTheme.trim().isEmpty()) themeMode = incomingTheme.trim();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        long now = SystemClock.elapsedRealtime();

        if (ACTION_STOP.equals(action)) {
            handler.removeCallbacks(finishDetachRunnable);
            handler.removeCallbacks(ticker);
            stopSpeechAndFocus();
            running = false;
            completed = false;
            awaitingPausedSync = false;
            awaitingRunningSync = false;
            targetEndElapsedMs = 0L;
            active = false;
            serviceActive = false;
            runToken = "";
            resetCueTrackers();
            releaseWakeLock();
            persistState();
            sendControlBroadcast("stop");
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIF_ID);
            } catch (Exception ignored) {}
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_UPDATE_PREFS.equals(action)) {
            if (!active) {
                return START_NOT_STICKY;
            }
            applyPrefsFromIntent(intent);
            if (muted || !voiceEnabled) {
                cancelPendingSpeech();
                try {
                    if (textToSpeech != null) textToSpeech.stop();
                } catch (Throwable ignored) {}
                if (muted) abandonAudioFocusNow();
            }
            updateNotification();
            return START_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            if (running) {
                pauseFromNotification(now);
            } else {
                awaitingPausedSync = true;
                awaitingRunningSync = false;
                releaseWakeLock();
                stopSpeechAndFocus();
                sendControlBroadcast("pause");
                updateNotification();
            }
            return START_STICKY;
        }

        if (ACTION_RESUME.equals(action)) {
            if (!running && !completed && remainingSec > 0) {
                resumeFromNotification(now);
            } else if (!completed) {
                awaitingRunningSync = true;
                awaitingPausedSync = false;
                sendControlBroadcast("resume");
                updateNotification();
            }
            return START_STICKY;
        }

        if (ACTION_TOGGLE.equals(action)) {
            if (running) {
                pauseFromNotification(now);
            } else if (!completed && remainingSec > 0) {
                resumeFromNotification(now);
            }
            return START_STICKY;
        }

        if (action != null && !ACTION_SYNC.equals(action)) {
            return START_STICKY;
        }

        handler.removeCallbacks(finishDetachRunnable);
        long incomingSyncSeq = intent.getLongExtra(EXTRA_SYNC_SEQ, 0L);
        boolean preserveClock = intent.getBooleanExtra(EXTRA_PRESERVE_CLOCK, false);
        boolean incomingRunning = intent.getBooleanExtra(EXTRA_RUNNING, false);

        if (incomingSyncSeq > 0L && incomingSyncSeq > syncSeq) {
            awaitingPausedSync = false;
            awaitingRunningSync = false;
        }

        if (!preserveClock && awaitingPausedSync) {
            if (incomingRunning) {
                startForeground(NOTIF_ID, buildNotification());
                return START_STICKY;
            }
            awaitingPausedSync = false;
        }

        if (!preserveClock && awaitingRunningSync) {
            if (!incomingRunning) {
                startForeground(NOTIF_ID, buildNotification());
                return START_STICKY;
            }
            awaitingRunningSync = false;
        }

        if (incomingSyncSeq > 0L) syncSeq = incomingSyncSeq;
        applyPrefsFromIntent(intent);

        String incomingQueueJson = intent.getStringExtra(EXTRA_QUEUE_JSON);
        if (incomingQueueJson != null && !incomingQueueJson.trim().isEmpty()) {
            try {
                queueArray = new JSONArray(incomingQueueJson);
                queueJson = incomingQueueJson;
            } catch (Exception ignored) {}
        }

        if (preserveClock && active) {
            if (queueArray != null && queueIndex >= 0 && queueIndex < queueArray.length()) {
                JSONObject curObj = queueArray.optJSONObject(queueIndex);
                if (curObj != null) {
                    phase = safeString(curObj.optString("label"), phase);
                    phaseKey = safeString(curObj.optString("k"), phaseKey);
                    colorHex = safeColor(curObj.optString("colorHex"), colorHex);
                }
                JSONObject afterObj = (queueIndex + 1 < queueArray.length()) ? queueArray.optJSONObject(queueIndex + 1) : null;
                if (afterObj != null) {
                    nextPhase = safeString(afterObj.optString("nextText"), afterObj.optString("k", "REST"));
                    nextColorHex = safeColor(afterObj.optString("colorHex"), "#10B981");
                } else {
                    nextPhase = safeString(doneLabel, "en".equalsIgnoreCase(lang) ? "Done" : "Selesai");
                    nextColorHex = "#10B981";
                }
            }
            serviceActive = true;
            persistState();
            startForeground(NOTIF_ID, buildNotification());
            return START_STICKY;
        }

        // Normal full sync
        phase = safeString(intent.getStringExtra(EXTRA_PHASE), "WORK");
        phaseKey = safeString(intent.getStringExtra(EXTRA_PHASE_KEY), "WORK");
        queueIndex = Math.max(0, intent.getIntExtra(EXTRA_QUEUE_INDEX, 0));
        totalRemainingSec = Math.max(0, intent.getIntExtra(EXTRA_TOTAL_REMAINING_SEC, 0));
        if (intent.hasExtra(EXTRA_ELAPSED_SEC)) {
            workoutElapsedSec = Math.max(0, intent.getIntExtra(EXTRA_ELAPSED_SEC, 0));
        }
        nextPhase = safeString(intent.getStringExtra(EXTRA_NEXT_PHASE), doneLabel);
        remainingSec = Math.max(0, intent.getIntExtra(EXTRA_REMAINING_SEC, 0));

        // Preserve original full phase duration so notification progress bar shrinks accurately
        int incomingDuration = intent.getIntExtra(EXTRA_PHASE_DURATION_SEC, 0);
        if (incomingDuration <= 0 && queueArray != null && queueIndex >= 0 && queueIndex < queueArray.length()) {
            JSONObject curObj = queueArray.optJSONObject(queueIndex);
            if (curObj != null) incomingDuration = curObj.optInt("s", 0);
        }
        if (incomingDuration <= 0) incomingDuration = Math.max(1, remainingSec);
        phaseDurationSec = Math.max(incomingDuration, Math.max(1, remainingSec));

        active = true;
        serviceActive = true;
        completed = false;
        runToken = "";
        round = Math.max(1, intent.getIntExtra(EXTRA_ROUND, 1));
        totalRounds = Math.max(1, intent.getIntExtra(EXTRA_TOTAL_ROUNDS, 1));
        running = incomingRunning;
        colorHex = safeColor(intent.getStringExtra(EXTRA_COLOR_HEX), "#E53935");
        nextColorHex = safeColor(intent.getStringExtra(EXTRA_NEXT_COLOR_HEX), "#8EF03C");

        resetCueTrackers();
        handler.removeCallbacks(ticker);
        cancelPendingSpeech();
        handler.removeCallbacks(pendingSecondBeepRunnable);

        if (running && remainingSec > 0) {
            targetEndElapsedMs = now + (remainingSec * 1000L);
            acquireWakeLock();
            boolean announcePhase = intent.getBooleanExtra(EXTRA_ANNOUNCE_PHASE, false);
            String beepMode = safeString(intent.getStringExtra(EXTRA_BEEP_MODE), "");
            int freq = 0;
            int dur = 0;
            float vol = 0.25f;
            long delayMs = 0L;
            if ("start".equals(beepMode)) {
                freq = 880; dur = 140; vol = 0.25f; delayMs = 130L;
            } else if ("resume".equals(beepMode)) {
                freq = 784; dur = 90; vol = 0.20f; delayMs = 95L;
            } else if ("step".equals(beepMode)) {
                freq = 880; dur = 120; vol = 0.22f; delayMs = 115L;
            }
            if (freq > 0 || announcePhase) {
                playBeepAndSpeak(freq, dur, vol, announcePhase ? getSpokenTextForCurrentPhase() : null, delayMs);
            }
            handler.postDelayed(ticker, 1000L);
        } else {
            targetEndElapsedMs = 0L;
            stopSpeechAndFocus();
            releaseWakeLock();
        }

        persistState();
        startForeground(NOTIF_ID, buildNotification());
        return START_STICKY;
    }

    private void pauseFromNotification(long now) {
        if (targetEndElapsedMs > 0L) {
            int prevRem = remainingSec;
            long diffMs = targetEndElapsedMs - now;
            remainingSec = (int) Math.max(0L, (diffMs + 999L) / 1000L);
            int delta = Math.max(0, prevRem - remainingSec);
            totalRemainingSec = Math.max(remainingSec, totalRemainingSec - delta);
            workoutElapsedSec += delta;
        }
        running = false;
        awaitingPausedSync = true;
        awaitingRunningSync = false;
        targetEndElapsedMs = 0L;
        handler.removeCallbacks(ticker);
        stopSpeechAndFocus();
        releaseWakeLock();
        persistState();
        sendControlBroadcast("pause");
        updateNotification();
    }

    private void resumeFromNotification(long now) {
        running = true;
        completed = false;
        awaitingRunningSync = true;
        awaitingPausedSync = false;
        targetEndElapsedMs = now + (remainingSec * 1000L);
        handler.removeCallbacks(ticker);
        acquireWakeLock();
        playBeepAndSpeak(784, 90, 0.20f, getSpokenTextForCurrentPhase(), 95L);
        handler.postDelayed(ticker, 1000L);
        persistState();
        sendControlBroadcast("resume");
        updateNotification();
    }

    private void persistState() {
        try {
            JSONObject state = new JSONObject();
            state.put("active", active);
            state.put("completed", completed);
            state.put("runToken", runToken);
            state.put("syncSeq", syncSeq);
            state.put("phase", phase);
            state.put("phaseKey", phaseKey);
            state.put("queueIndex", queueIndex);
            state.put("remainingSec", remainingSec);
            state.put("phaseDurationSec", phaseDurationSec);
            state.put("totalRemainingSec", totalRemainingSec);
            state.put("elapsedSec", workoutElapsedSec);
            state.put("round", round);
            state.put("totalRounds", totalRounds);
            state.put("running", running);
            getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putString(STATE_JSON, state.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void sendControlBroadcast(String cmd) {
        Intent ev = new Intent(ACTION_CONTROL_EVENT);
        ev.setPackage(getPackageName());
        ev.putExtra(EXTRA_CMD, cmd);
        sendBroadcast(ev);
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        String pkg = getPackageName();
        boolean isLight = "light".equalsIgnoreCase(themeMode);
        String resolvedDone = safeString(doneLabel, "en".equalsIgnoreCase(lang) ? "Done" : "Selesai");

        String pk = phaseKey != null ? phaseKey.toUpperCase(Locale.US) : "WORK";
        int pillBg = R.drawable.bg_notif_pill_work;
        int btnBg = R.drawable.bg_notif_btn_work;
        int pillTextColor = Color.WHITE;
        boolean isRestPhase = pk.contains("REST");
        boolean isPrepPhase = pk.contains("PREP");
        boolean isWorkPhase = !isRestPhase && !isPrepPhase;
        if (completed) {
            pillBg = R.drawable.bg_notif_pill_rest;
            btnBg = R.drawable.bg_notif_btn_rest;
            isRestPhase = true;
            isPrepPhase = false;
            isWorkPhase = false;
        } else if (isRestPhase) {
            pillBg = R.drawable.bg_notif_pill_rest;
            btnBg = R.drawable.bg_notif_btn_rest;
        } else if (isPrepPhase) {
            pillBg = R.drawable.bg_notif_pill_prep;
            btnBg = R.drawable.bg_notif_btn_prep;
            pillTextColor = Color.parseColor("#111827");
        }

        int cardBg = isLight ? R.drawable.bg_notif_card_light : R.drawable.bg_notif_card;
        int badgeBg = isLight ? R.drawable.bg_notif_badge_light : R.drawable.bg_notif_badge;
        int stopBg = isLight ? R.drawable.bg_notif_btn_secondary_light : R.drawable.bg_notif_btn_secondary;
        int clockColor = isLight ? Color.parseColor("#0F172A") : Color.WHITE;
        int mutedColor = isLight ? Color.parseColor("#475569") : Color.parseColor("#94A3B8");
        int roundTextColor = isLight ? Color.parseColor("#1E293B") : Color.parseColor("#E2E8F0");
        int stopTextColor = isLight ? Color.parseColor("#0F172A") : Color.parseColor("#F8FAFC");

        int pct = (completed || phaseDurationSec <= 0)
                ? 0
                : Math.max(0, Math.min(100, (int) Math.round((remainingSec * 100.0) / phaseDurationSec)));

        String displayPhase = completed ? resolvedDone.toUpperCase(Locale.US) : phase;
        String displayNext = completed ? resolvedDone : nextPhase;
        String displayClock = completed ? "00:00" : formatMmSs(remainingSec);

        // Compact (collapsed / lock screen) view
        RemoteViews compact = new RemoteViews(pkg, R.layout.notif_timer_compact);
        compact.setInt(R.id.notif_root, "setBackgroundResource", cardBg);
        compact.setTextViewText(R.id.notif_round, round + " / " + totalRounds);
        compact.setTextColor(R.id.notif_round, mutedColor);
        compact.setTextViewText(R.id.notif_phase, displayPhase);
        compact.setInt(R.id.notif_phase, "setBackgroundResource", pillBg);
        compact.setTextColor(R.id.notif_phase, pillTextColor);
        compact.setTextViewText(R.id.notif_clock, displayClock);
        compact.setTextColor(R.id.notif_clock, clockColor);
        compact.setViewVisibility(R.id.notif_progress_work, isWorkPhase ? View.VISIBLE : View.GONE);
        compact.setViewVisibility(R.id.notif_progress_rest, isRestPhase ? View.VISIBLE : View.GONE);
        compact.setViewVisibility(R.id.notif_progress_prep, isPrepPhase ? View.VISIBLE : View.GONE);
        compact.setProgressBar(R.id.notif_progress_work, 100, pct, false);
        compact.setProgressBar(R.id.notif_progress_rest, 100, pct, false);
        compact.setProgressBar(R.id.notif_progress_prep, 100, pct, false);

        // Expanded view
        RemoteViews expanded = new RemoteViews(pkg, R.layout.notif_timer_plus);
        expanded.setInt(R.id.notif_root, "setBackgroundResource", cardBg);
        expanded.setTextViewText(R.id.notif_brand, "SETWAKTU");
        expanded.setTextColor(R.id.notif_brand, mutedColor);
        expanded.setTextViewText(R.id.notif_round, round + " / " + totalRounds);
        expanded.setInt(R.id.notif_round, "setBackgroundResource", badgeBg);
        expanded.setTextColor(R.id.notif_round, roundTextColor);
        expanded.setTextViewText(R.id.notif_phase, displayPhase);
        expanded.setInt(R.id.notif_phase, "setBackgroundResource", pillBg);
        expanded.setTextColor(R.id.notif_phase, pillTextColor);
        expanded.setTextViewText(R.id.notif_clock, displayClock);
        expanded.setTextColor(R.id.notif_clock, clockColor);
        expanded.setTextViewText(R.id.notif_next, displayNext);
        expanded.setTextColor(R.id.notif_next, mutedColor);
        expanded.setViewVisibility(R.id.notif_progress_work, isWorkPhase ? View.VISIBLE : View.GONE);
        expanded.setViewVisibility(R.id.notif_progress_rest, isRestPhase ? View.VISIBLE : View.GONE);
        expanded.setViewVisibility(R.id.notif_progress_prep, isPrepPhase ? View.VISIBLE : View.GONE);
        expanded.setProgressBar(R.id.notif_progress_work, 100, pct, false);
        expanded.setProgressBar(R.id.notif_progress_rest, 100, pct, false);
        expanded.setProgressBar(R.id.notif_progress_prep, 100, pct, false);

        expanded.setViewVisibility(R.id.notif_btn_toggle, completed ? View.GONE : View.VISIBLE);
        expanded.setTextViewText(R.id.notif_btn_toggle, running ? "Pause" : "Resume");
        expanded.setInt(R.id.notif_btn_toggle, "setBackgroundResource", btnBg);
        expanded.setTextColor(R.id.notif_btn_toggle, pillTextColor);
        expanded.setTextViewText(R.id.notif_btn_stop, completed ? resolvedDone : "Stop");
        expanded.setInt(R.id.notif_btn_stop, "setBackgroundResource", stopBg);
        expanded.setTextColor(R.id.notif_btn_stop, stopTextColor);

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent controlIntent = new Intent(this, TimerForegroundService.class);
        controlIntent.setAction(running ? ACTION_PAUSE : ACTION_RESUME);
        int controlReqCode = running ? 11 : 13;
        PendingIntent controlPi = PendingIntent.getService(
                this, controlReqCode, controlIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, TimerForegroundService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 12, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        expanded.setOnClickPendingIntent(R.id.notif_btn_toggle, controlPi);
        expanded.setOnClickPendingIntent(R.id.notif_btn_stop, stopPi);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_setwaktu)
                .setCustomContentView(compact)
                .setCustomBigContentView(expanded)
                .setContentIntent(openPi)
                .setOngoing(!completed)
                .setAutoCancel(completed)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT);

        if (cachedIconBmp != null) builder.setLargeIcon(cachedIconBmp);

        return builder.build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "SetWaktu Timer Aktif",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("Notifikasi ongoing fase latihan SetWaktu");
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private static String formatMmSs(int totalSec) {
        int safe = Math.max(0, totalSec);
        int m = safe / 60;
        int s = safe % 60;
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static String safeString(String v, String fallback) {
        return (v == null || v.trim().isEmpty()) ? fallback : v.trim();
    }

    private static String safeColor(String hex, String fallback) {
        try {
            if (hex != null && !hex.trim().isEmpty()) {
                Color.parseColor(hex.trim());
                return hex.trim();
            }
        } catch (IllegalArgumentException ignored) {}
        return fallback;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        serviceActive = false;
        handler.removeCallbacks(finishDetachRunnable);
        handler.removeCallbacks(ticker);
        stopSpeechAndFocus();
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
                textToSpeech.shutdown();
            } catch (Throwable ignored) {}
            textToSpeech = null;
        }
        beepExecutor.shutdownNow();
        releaseWakeLock();
        super.onDestroy();
    }
}

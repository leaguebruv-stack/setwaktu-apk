package id.setwaktu.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.Locale;

public class TimerForegroundService extends Service {
    public static final String CHANNEL_ID = "setwaktu_timer_plus";
    public static final int NOTIF_ID = 4041;

    public static final String ACTION_SYNC = "id.setwaktu.app.action.SYNC";
    public static final String ACTION_TOGGLE = "id.setwaktu.app.action.TOGGLE";
    public static final String ACTION_PAUSE = "id.setwaktu.app.action.PAUSE";
    public static final String ACTION_RESUME = "id.setwaktu.app.action.RESUME";
    public static final String ACTION_STOP = "id.setwaktu.app.action.STOP";
    public static final String ACTION_CONTROL_EVENT = "id.setwaktu.app.action.CONTROL_EVENT";

    public static final String EXTRA_PHASE = "phase";
    public static final String EXTRA_PHASE_KEY = "phaseKey";
    public static final String EXTRA_QUEUE_INDEX = "queueIndex";
    public static final String EXTRA_TOTAL_REMAINING_SEC = "totalRemainingSec";
    public static final String EXTRA_NEXT_PHASE = "nextPhase";
    public static final String STATE_PREFS = "setwaktu_native_timer_state";
    public static final String STATE_JSON = "state_json";
    public static final String EXTRA_REMAINING_SEC = "remainingSec";
    public static final String EXTRA_ROUND = "round";
    public static final String EXTRA_TOTAL_ROUNDS = "totalRounds";
    public static final String EXTRA_RUNNING = "running";
    public static final String EXTRA_COLOR_HEX = "colorHex";
    public static final String EXTRA_NEXT_COLOR_HEX = "nextColorHex";
    public static final String EXTRA_CMD = "cmd";
    public static final String EXTRA_QUEUE_JSON = "queueJson";
    public static final String EXTRA_THEME_MODE = "themeMode";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private android.graphics.Bitmap cachedIconBmp;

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
    private String phase = "WORK";
    private String phaseKey = "WORK";
    private String nextPhase = "REST";
    private int queueIndex = 0;
    private int totalRemainingSec = 45;
    private boolean active = false;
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
    private org.json.JSONArray queueArray = new org.json.JSONArray();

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
            totalRemainingSec = Math.max(remainingSec, totalRemainingSec - delta);

            if (remainingSec <= 0) {
                if (queueArray != null && queueIndex + 1 < queueArray.length()) {
                    queueIndex++;
                    org.json.JSONObject nxtObj = queueArray.optJSONObject(queueIndex);
                    if (nxtObj != null) {
                        phaseKey = safeString(nxtObj.optString("k"), "WORK");
                        phase = safeString(nxtObj.optString("label"), phaseKey);
                        remainingSec = Math.max(1, nxtObj.optInt("s", 1));
                        phaseDurationSec = remainingSec;
                        round = Math.max(1, nxtObj.optInt("r", round));
                        totalRounds = Math.max(1, nxtObj.optInt("tot", totalRounds));
                        colorHex = safeColor(nxtObj.optString("colorHex"), colorHex);
                        org.json.JSONObject afterObj = (queueIndex + 1 < queueArray.length()) ? queueArray.optJSONObject(queueIndex + 1) : null;
                        if (afterObj != null) {
                            nextPhase = safeString(afterObj.optString("nextText"), afterObj.optString("k", "REST"));
                            nextColorHex = safeColor(afterObj.optString("colorHex"), "#10B981");
                        } else {
                            nextPhase = "Done";
                            nextColorHex = "#10B981";
                        }
                        targetEndElapsedMs = now + (remainingSec * 1000L);
                        persistState();
                        updateNotification();
                        handler.postDelayed(this, 1000L);
                        return;
                    }
                }
                running = false;
                targetEndElapsedMs = 0L;
                releaseWakeLock();
                persistState();
                updateNotification();
                return;
            }

            persistState();
            updateNotification();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        try {
            cachedIconBmp = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.ic_setwaktu_color);
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        long now = SystemClock.elapsedRealtime();

        if (ACTION_STOP.equals(action)) {
            running = false;
            awaitingPausedSync = false;
            awaitingRunningSync = false;
            targetEndElapsedMs = 0L;
            active = false;
            persistState();
            handler.removeCallbacks(ticker);
            sendControlBroadcast("stop");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            if (running) {
                pauseFromNotification(now);
            } else {
                awaitingPausedSync = true;
                awaitingRunningSync = false;
                sendControlBroadcast("pause");
                updateNotification();
            }
            return START_STICKY;
        }

        if (ACTION_RESUME.equals(action)) {
            if (!running && remainingSec > 0) {
                resumeFromNotification(now);
            } else {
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
            } else if (remainingSec > 0) {
                resumeFromNotification(now);
            }
            return START_STICKY;
        }

        if (action != null && !ACTION_SYNC.equals(action)) {
            return START_STICKY;
        }

        boolean incomingRunning = intent.getBooleanExtra(EXTRA_RUNNING, false);

        if (awaitingPausedSync) {
            if (incomingRunning) {
                startForeground(NOTIF_ID, buildNotification());
                return START_STICKY;
            }
            awaitingPausedSync = false;
        }

        if (awaitingRunningSync) {
            if (!incomingRunning) {
                startForeground(NOTIF_ID, buildNotification());
                return START_STICKY;
            }
            awaitingRunningSync = false;
        }

        phase = safeString(intent.getStringExtra(EXTRA_PHASE), "WORK");
        phaseKey = safeString(intent.getStringExtra(EXTRA_PHASE_KEY), "WORK");
        queueIndex = Math.max(0, intent.getIntExtra(EXTRA_QUEUE_INDEX, 0));
        totalRemainingSec = Math.max(0, intent.getIntExtra(EXTRA_TOTAL_REMAINING_SEC, 0));
        nextPhase = safeString(intent.getStringExtra(EXTRA_NEXT_PHASE), "REST");
        remainingSec = Math.max(0, intent.getIntExtra(EXTRA_REMAINING_SEC, 0));
        phaseDurationSec = Math.max(1, remainingSec);
        active = true;
        round = Math.max(1, intent.getIntExtra(EXTRA_ROUND, 1));
        totalRounds = Math.max(1, intent.getIntExtra(EXTRA_TOTAL_ROUNDS, 1));
        running = incomingRunning;
        colorHex = safeColor(intent.getStringExtra(EXTRA_COLOR_HEX), "#E53935");
        nextColorHex = safeColor(intent.getStringExtra(EXTRA_NEXT_COLOR_HEX), "#8EF03C");
        String incomingTheme = intent.getStringExtra(EXTRA_THEME_MODE);
        if (incomingTheme != null && !incomingTheme.trim().isEmpty()) themeMode = incomingTheme.trim();
        String incomingQueueJson = intent.getStringExtra(EXTRA_QUEUE_JSON);
        if (incomingQueueJson != null && !incomingQueueJson.trim().isEmpty()) {
            try {
                queueArray = new org.json.JSONArray(incomingQueueJson);
                queueJson = incomingQueueJson;
            } catch (Exception ignored) {}
        }

        handler.removeCallbacks(ticker);
        if (running && remainingSec > 0) {
            targetEndElapsedMs = now + (remainingSec * 1000L);
            acquireWakeLock();
            handler.post(ticker);
        } else {
            targetEndElapsedMs = 0L;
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
        }
        running = false;
        awaitingPausedSync = true;
        awaitingRunningSync = false;
        targetEndElapsedMs = 0L;
        handler.removeCallbacks(ticker);
        persistState();
        sendControlBroadcast("pause");
        updateNotification();
    }

    private void resumeFromNotification(long now) {
        running = true;
        awaitingRunningSync = true;
        awaitingPausedSync = false;
        targetEndElapsedMs = now + (remainingSec * 1000L);
        handler.removeCallbacks(ticker);
        acquireWakeLock();
            handler.post(ticker);
        persistState();
        sendControlBroadcast("resume");
        updateNotification();
    }

    private void persistState() {
        try {
            org.json.JSONObject state = new org.json.JSONObject();
            state.put("active", active);
            state.put("phase", phase);
            state.put("phaseKey", phaseKey);
            state.put("queueIndex", queueIndex);
            state.put("remainingSec", remainingSec);
            state.put("totalRemainingSec", totalRemainingSec);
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

        String pk = phaseKey != null ? phaseKey.toUpperCase(Locale.US) : "WORK";
        int pillBg = R.drawable.bg_notif_pill_work;
        int btnBg = R.drawable.bg_notif_btn_work;
        int progBg = R.drawable.progress_notif_work;
        int pillTextColor = Color.WHITE;
        if (pk.contains("REST")) {
            pillBg = R.drawable.bg_notif_pill_rest;
            btnBg = R.drawable.bg_notif_btn_rest;
            progBg = R.drawable.progress_notif_rest;
        } else if (pk.contains("PREP")) {
            pillBg = R.drawable.bg_notif_pill_prep;
            btnBg = R.drawable.bg_notif_btn_prep;
            progBg = R.drawable.progress_notif_prep;
            pillTextColor = Color.parseColor("#111827");
        }

        int cardBg = isLight ? R.drawable.bg_notif_card_light : R.drawable.bg_notif_card;
        int badgeBg = isLight ? R.drawable.bg_notif_badge_light : R.drawable.bg_notif_badge;
        int stopBg = isLight ? R.drawable.bg_notif_btn_secondary_light : R.drawable.bg_notif_btn_secondary;
        int clockColor = isLight ? Color.parseColor("#0F172A") : Color.WHITE;
        int mutedColor = isLight ? Color.parseColor("#475569") : Color.parseColor("#94A3B8");
        int roundTextColor = isLight ? Color.parseColor("#1E293B") : Color.parseColor("#E2E8F0");
        int stopTextColor = isLight ? Color.parseColor("#0F172A") : Color.parseColor("#F8FAFC");

        int pct = phaseDurationSec > 0 ? Math.max(0, Math.min(100, (int) Math.round((remainingSec * 100.0) / phaseDurationSec))) : 0;

        // Compact (collapsed / lock screen) view
        RemoteViews compact = new RemoteViews(pkg, R.layout.notif_timer_compact);
        compact.setInt(R.id.notif_root, "setBackgroundResource", cardBg);
        compact.setTextViewText(R.id.notif_round, round + " / " + totalRounds);
        compact.setTextColor(R.id.notif_round, mutedColor);
        compact.setTextViewText(R.id.notif_phase, phase);
        compact.setInt(R.id.notif_phase, "setBackgroundResource", pillBg);
        compact.setTextColor(R.id.notif_phase, pillTextColor);
        compact.setTextViewText(R.id.notif_clock, formatMmSs(remainingSec));
        compact.setTextColor(R.id.notif_clock, clockColor);
        boolean isRestPhase = pk.contains("REST");
        boolean isPrepPhase = pk.contains("PREP");
        boolean isWorkPhase = !isRestPhase && !isPrepPhase;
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
        expanded.setTextViewText(R.id.notif_phase, phase);
        expanded.setInt(R.id.notif_phase, "setBackgroundResource", pillBg);
        expanded.setTextColor(R.id.notif_phase, pillTextColor);
        expanded.setTextViewText(R.id.notif_clock, formatMmSs(remainingSec));
        expanded.setTextColor(R.id.notif_clock, clockColor);
        expanded.setTextViewText(R.id.notif_next, nextPhase);
        expanded.setTextColor(R.id.notif_next, mutedColor);
        expanded.setViewVisibility(R.id.notif_progress_work, isWorkPhase ? View.VISIBLE : View.GONE);
        expanded.setViewVisibility(R.id.notif_progress_rest, isRestPhase ? View.VISIBLE : View.GONE);
        expanded.setViewVisibility(R.id.notif_progress_prep, isPrepPhase ? View.VISIBLE : View.GONE);
        expanded.setProgressBar(R.id.notif_progress_work, 100, pct, false);
        expanded.setProgressBar(R.id.notif_progress_rest, 100, pct, false);
        expanded.setProgressBar(R.id.notif_progress_prep, 100, pct, false);

        expanded.setTextViewText(R.id.notif_btn_toggle, running ? "Pause" : "Resume");
        expanded.setInt(R.id.notif_btn_toggle, "setBackgroundResource", btnBg);
        expanded.setTextColor(R.id.notif_btn_toggle, pillTextColor);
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
                .setOngoing(true)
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
        int m = totalSec / 60;
        int s = totalSec % 60;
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

    private static int parseColorSafe(String hex, int fallback) {
        try {
            if (hex != null && !hex.trim().isEmpty()) {
                return Color.parseColor(hex.trim());
            }
        } catch (IllegalArgumentException ignored) {}
        return fallback;
    }

    private static boolean isLightColor(int color) {
        double r = Color.red(color) / 255.0;
        double g = Color.green(color) / 255.0;
        double b = Color.blue(color) / 255.0;
        double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return luma > 0.6;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(ticker);
        releaseWakeLock();
        super.onDestroy();
    }
}

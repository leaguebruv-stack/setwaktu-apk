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
import android.widget.RemoteViews;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

public class TimerForegroundService extends Service {
    public static final String CHANNEL_ID = "setwaktu_timer_plus";
    public static final int NOTIF_ID = 4041;

    public static final String ACTION_SYNC = "id.setwaktu.app.action.SYNC";
    public static final String ACTION_TOGGLE = "id.setwaktu.app.action.TOGGLE";
    public static final String ACTION_STOP = "id.setwaktu.app.action.STOP";
    public static final String ACTION_CONTROL_EVENT = "id.setwaktu.app.action.CONTROL_EVENT";

    public static final String EXTRA_PHASE = "phase";
    public static final String EXTRA_NEXT_PHASE = "nextPhase";
    public static final String EXTRA_REMAINING_SEC = "remainingSec";
    public static final String EXTRA_ROUND = "round";
    public static final String EXTRA_TOTAL_ROUNDS = "totalRounds";
    public static final String EXTRA_RUNNING = "running";
    public static final String EXTRA_COLOR_HEX = "colorHex";
    public static final String EXTRA_NEXT_COLOR_HEX = "nextColorHex";
    public static final String EXTRA_CMD = "cmd";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String phase = "WORK";
    private String nextPhase = "REST";
    private int remainingSec = 45;
    private int round = 1;
    private int totalRounds = 4;
    private boolean running = false;
    private long targetEndMs = 0L;
    private String colorHex = "#E53935";
    private String nextColorHex = "#8EF03C";

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (running) {
                long diffMs = targetEndMs - System.currentTimeMillis();
                remainingSec = (int) Math.max(0L, (diffMs + 999L) / 1000L);
                updateNotification();
                if (remainingSec > 0) {
                    handler.postDelayed(this, 500L);
                }
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            running = false;
            targetEndMs = 0L;
            handler.removeCallbacks(ticker);
            sendControlBroadcast("stop");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE.equals(action)) {
            if (running) {
                if (targetEndMs > 0L) {
                    long diffMs = targetEndMs - System.currentTimeMillis();
                    remainingSec = (int) Math.max(0L, (diffMs + 999L) / 1000L);
                }
                running = false;
                targetEndMs = 0L;
                handler.removeCallbacks(ticker);
            } else {
                running = true;
                targetEndMs = System.currentTimeMillis() + (remainingSec * 1000L);
                handler.removeCallbacks(ticker);
                handler.post(ticker);
            }
            sendControlBroadcast("toggle");
            updateNotification();
            return START_STICKY;
        }

        phase = safeString(intent.getStringExtra(EXTRA_PHASE), "WORK");
        nextPhase = safeString(intent.getStringExtra(EXTRA_NEXT_PHASE), "REST");
        remainingSec = Math.max(0, intent.getIntExtra(EXTRA_REMAINING_SEC, 0));
        round = Math.max(1, intent.getIntExtra(EXTRA_ROUND, 1));
        totalRounds = Math.max(1, intent.getIntExtra(EXTRA_TOTAL_ROUNDS, 1));
        running = intent.getBooleanExtra(EXTRA_RUNNING, false);
        colorHex = safeColor(intent.getStringExtra(EXTRA_COLOR_HEX), "#E53935");
        nextColorHex = safeColor(intent.getStringExtra(EXTRA_NEXT_COLOR_HEX), "#8EF03C");

        handler.removeCallbacks(ticker);
        if (running && remainingSec > 0) {
            targetEndMs = System.currentTimeMillis() + (remainingSec * 1000L);
            handler.post(ticker);
        } else {
            targetEndMs = 0L;
        }

        startForeground(NOTIF_ID, buildNotification());
        return START_STICKY;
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
        RemoteViews views = new RemoteViews(pkg, R.layout.notif_timer_plus);

        int bgColor = parseColorSafe(colorHex, Color.parseColor("#E53935"));
        int nextBg = parseColorSafe(nextColorHex, Color.parseColor("#8EF03C"));

        views.setInt(R.id.notif_root, "setBackgroundColor", bgColor);
        views.setTextViewText(R.id.notif_brand, "SetWaktu");
        views.setTextViewText(R.id.notif_round, round + "/" + totalRounds);
        views.setTextViewText(R.id.notif_phase, phase);
        views.setTextViewText(R.id.notif_clock, formatMmSs(remainingSec));

        views.setTextViewText(R.id.notif_next, nextPhase);
        views.setInt(R.id.notif_next, "setBackgroundColor", nextBg);
        views.setTextColor(R.id.notif_next, isLightColor(nextBg) ? Color.parseColor("#111827") : Color.WHITE);

        views.setTextViewText(R.id.notif_btn_toggle, running ? "Pause" : "Resume");

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent toggleIntent = new Intent(this, TimerForegroundService.class);
        toggleIntent.setAction(ACTION_TOGGLE);
        PendingIntent togglePi = PendingIntent.getService(
                this, 11, toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, TimerForegroundService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 12, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        views.setOnClickPendingIntent(R.id.notif_btn_toggle, togglePi);
        views.setOnClickPendingIntent(R.id.notif_btn_stop, stopPi);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_setwaktu)
                .setCustomContentView(views)
                .setCustomBigContentView(views)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT);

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
        return String.format("%02d:%02d", m, s);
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
        super.onDestroy();
    }
}

package id.setwaktu.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

import org.json.JSONObject;

public class MainActivity extends BridgeActivity {
    private boolean receiverRegistered = false;

    private final BroadcastReceiver controlReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (!TimerForegroundService.ACTION_CONTROL_EVENT.equals(intent.getAction())) return;

            String cmd = intent.getStringExtra(TimerForegroundService.EXTRA_CMD);
            if (cmd == null || cmd.isEmpty()) return;

            runOnUiThread(() -> {
                WebView wv = getBridge() != null ? getBridge().getWebView() : null;
                if (wv != null) {
                    String safeCmd = cmd.replace("'", "\\'");
                    String js = "window.onNativeTimerControl && window.onNativeTimerControl('" + safeCmd + "');";
                    wv.evaluateJavascript(js, null);
                }
            });
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ApkUpdaterPlugin.class);
        super.onCreate(savedInstanceState);

        runOnUiThread(() -> {
            WebView wv = getBridge() != null ? getBridge().getWebView() : null;
            if (wv != null) {
                wv.addJavascriptInterface(new TimerBridge(), "SetWaktuNative");
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        registerControlReceiver();
    }

    @Override
    public void onStop() {
        unregisterControlReceiver();
        super.onStop();
    }

    private void registerControlReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter(TimerForegroundService.ACTION_CONTROL_EVENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(controlReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(controlReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void unregisterControlReceiver() {
        if (!receiverRegistered) return;
        try {
            unregisterReceiver(controlReceiver);
        } catch (IllegalArgumentException ignored) {}
        receiverRegistered = false;
    }

    public class TimerBridge {
        @JavascriptInterface
        public void syncTimer(String jsonPayload) {
            try {
                JSONObject obj = new JSONObject(jsonPayload);
                String phase = obj.optString("phase", "WORK");
                String nextPhase = obj.optString("nextPhase", "REST");
                int remainingSec = obj.optInt("remainingSec", 0);
                int round = obj.optInt("round", 1);
                int totalRounds = obj.optInt("totalRounds", 1);
                boolean running = obj.optBoolean("running", false);
                String colorHex = obj.optString("colorHex", "#E53935");
                String nextColorHex = obj.optString("nextColorHex", "#8EF03C");

                Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
                intent.setAction(TimerForegroundService.ACTION_SYNC);
                intent.putExtra(TimerForegroundService.EXTRA_PHASE, phase);
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_PHASE, nextPhase);
                intent.putExtra(TimerForegroundService.EXTRA_REMAINING_SEC, remainingSec);
                intent.putExtra(TimerForegroundService.EXTRA_ROUND, round);
                intent.putExtra(TimerForegroundService.EXTRA_TOTAL_ROUNDS, totalRounds);
                intent.putExtra(TimerForegroundService.EXTRA_RUNNING, running);
                intent.putExtra(TimerForegroundService.EXTRA_COLOR_HEX, colorHex);
                intent.putExtra(TimerForegroundService.EXTRA_NEXT_COLOR_HEX, nextColorHex);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent);
                } else {
                    startService(intent);
                }
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void stopTimer() {
            Intent intent = new Intent(MainActivity.this, TimerForegroundService.class);
            intent.setAction(TimerForegroundService.ACTION_STOP);
            startService(intent);
        }
    }
}

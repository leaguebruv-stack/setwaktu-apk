package id.setwaktu.app;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;

@CapacitorPlugin(name = "ApkUpdater")
public class ApkUpdaterPlugin extends Plugin {
    private long downloadId = -1;
    private PluginCall activeCall;
    private DownloadManager downloadManager;

    private final BroadcastReceiver onComplete = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
            long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
            if (id != downloadId || activeCall == null) return;

            unregisterCompletionReceiver(context);
            DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
            Cursor cursor = null;
            try {
                cursor = downloadManager.query(query);
                if (cursor == null || !cursor.moveToFirst()) {
                    rejectActiveCall("Status unduhan tidak dapat diperiksa");
                    return;
                }
                int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                if (status != DownloadManager.STATUS_SUCCESSFUL) {
                    int reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                    rejectActiveCall("Unduhan APK gagal (kode " + reason + ")");
                    return;
                }

                File apkFile = new File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SetWaktu-update.apk");
                if (!apkFile.isFile() || apkFile.length() < 1024) {
                    rejectActiveCall("File APK tidak ditemukan atau tidak valid");
                    return;
                }

                Uri apkUri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apkFile);
                Intent install = new Intent(Intent.ACTION_VIEW);
                install.setDataAndType(apkUri, "application/vnd.android.package-archive");
                install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(install);

                JSObject result = new JSObject();
                result.put("started", true);
                activeCall.resolve(result);
                activeCall = null;
            } catch (Exception e) {
                rejectActiveCall("Gagal menyiapkan instalasi APK: " + e.getMessage());
            } finally {
                if (cursor != null) cursor.close();
            }
        }
    };

    @PluginMethod
    public synchronized void downloadAndInstall(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.trim().isEmpty()) {
            call.reject("URL APK kosong");
            return;
        }
        Uri source = Uri.parse(url.trim());
        if (!"https".equalsIgnoreCase(source.getScheme()) || source.getHost() == null ||
                !(source.getHost().equalsIgnoreCase("github.com") || source.getHost().endsWith(".githubusercontent.com"))) {
            call.reject("URL update harus HTTPS dari GitHub");
            return;
        }
        if (activeCall != null) {
            call.reject("Proses unduhan APK sedang berlangsung");
            return;
        }

        Context context = getContext();
        downloadManager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (downloadManager == null) {
            call.reject("Layanan unduhan Android tidak tersedia");
            return;
        }

        try {
            File target = new File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SetWaktu-update.apk");
            if (target.exists() && !target.delete()) {
                call.reject("Tidak dapat menghapus file APK lama");
                return;
            }

            DownloadManager.Request request = new DownloadManager.Request(source)
                    .setTitle("SetWaktu Update")
                    .setDescription("Mengunduh APK terbaru...")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                    .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "SetWaktu-update.apk")
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(false);

            IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(onComplete, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(onComplete, filter);
            }

            activeCall = call;
            downloadId = downloadManager.enqueue(request);
        } catch (Exception e) {
            unregisterCompletionReceiver(context);
            activeCall = null;
            call.reject("Tidak dapat memulai unduhan APK: " + e.getMessage());
        }
    }

    private void unregisterCompletionReceiver(Context context) {
        try { context.unregisterReceiver(onComplete); } catch (Exception ignored) {}
    }

    private void rejectActiveCall(String message) {
        if (activeCall != null) {
            activeCall.reject(message);
            activeCall = null;
        }
    }
}

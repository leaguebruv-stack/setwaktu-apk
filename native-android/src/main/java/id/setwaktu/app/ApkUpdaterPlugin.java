package id.setwaktu.app;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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

    private final BroadcastReceiver onComplete = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
            if (id != downloadId || activeCall == null) return;
            try {
                getContext().unregisterReceiver(this);
            } catch (Exception ignored) {}

            File apkFile = new File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SetWaktu-update.apk");
            Uri apkUri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apkFile);

            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(install);

            JSObject res = new JSObject();
            res.put("started", true);
            activeCall.resolve(res);
            activeCall = null;
        }
    };

    @PluginMethod
    public void downloadAndInstall(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("URL APK kosong");
            return;
        }

        Context ctx = getContext();
        File target = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SetWaktu-update.apk");
        if (target.exists()) target.delete();

        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
            .setTitle("SetWaktu Update")
            .setDescription("Mengunduh APK terbaru...")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true);

        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.registerReceiver(onComplete, filter, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(onComplete, filter);
        }

        activeCall = call;
        DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
        downloadId = dm.enqueue(req);
    }
}

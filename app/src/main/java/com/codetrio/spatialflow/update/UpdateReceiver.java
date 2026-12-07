package com.codetrio.spatialflow.update;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UpdateReceiver extends BroadcastReceiver {

    private static final String TAG = "UpdateReceiver";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
            return;
        }

        long downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);

        if (downloadId < 0) return;
        Context app = context.getApplicationContext();
        PendingResult pending = goAsync();
        try {
            WORKER.execute(() -> {
                try {
                    SharedPreferences prefs = app.getSharedPreferences("update_prefs", Context.MODE_PRIVATE);
                    if (prefs.getLong("download_id", -1) != downloadId) return;
                    DownloadManager manager = (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
                    if (manager == null) return;
                    DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
                    try (Cursor cursor = manager.query(query)) {
                        if (cursor == null || !cursor.moveToFirst()) return;
                        int status = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        int localUri = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
                        if (status < 0 || localUri < 0 || cursor.getInt(status) != DownloadManager.STATUS_SUCCESSFUL) return;
                        String value = cursor.getString(localUri);
                        if (value == null) return;
                        Uri uri = Uri.parse(value);
                        String path = uri.getPath();
                        if (!"file".equals(uri.getScheme()) || path == null) return;
                        installApk(app, new File(path));
                    }
                } catch (RuntimeException error) {
                    Log.e(TAG, "Cannot handle completed update", error);
                } finally {
                    pending.finish();
                }
            });
        } catch (RuntimeException error) {
            pending.finish();
            Log.e(TAG, "Cannot schedule update check", error);
        }
    }

    private void installApk(Context context, File apkFile) {
        // Check install permission for Android 8+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                Log.e(TAG, "Cannot request package installs permission");
                // Need to request permission first, but can't do from BroadcastReceiver
                return;
            }
        }

        try {
            Uri apkUri;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                apkUri = FileProvider.getUriForFile(
                        context,
                        context.getPackageName() + ".fileprovider",
                        apkFile
                );
            } else {
                apkUri = Uri.fromFile(apkFile);
            }

            Intent installIntent = new Intent(Intent.ACTION_VIEW);
            installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); // ✅ CRITICAL FLAG
            context.startActivity(installIntent);

        } catch (Exception e) {
            Log.e(TAG, "Failed to install APK", e);
        }
    }
}

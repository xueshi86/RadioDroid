package net.programmierecke.radiodroid2.updater;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 应用更新下载器。
 * <p>
 * 为保证安装包来源可追溯、并避免 Play Protect 把「应用内直接拉起安装器」判定为
 * 可疑下载器（Issue #62），下载完成后只把 APK 保存到系统“下载”目录，
 * 由用户通过系统文件管理器/安装器完成安装，应用本身不再申请
 * {@code REQUEST_INSTALL_PACKAGES} 权限。
 */
public class UpdateDownloader {
    private static final String TAG = "UpdateDownloader";
    /** 更新可用与下载完成通知使用高重要性渠道，确保用户能看到（Issue #55） */
    private static final String CHANNEL_ID = "app_update_v2";
    /** 下载进度使用低重要性渠道，避免反复打扰 */
    private static final String CHANNEL_ID_PROGRESS = "app_update_progress";
    /** 旧渠道（低重要性），升级后删除以免残留 */
    private static final String LEGACY_CHANNEL_ID = "app_update";
    private static final int NOTIFICATION_ID = 0x5EED;

    /** 下载到系统“下载”目录下的子目录，便于用户查找 */
    private static final String DOWNLOAD_SUBDIR = "RadioDroid";
    private static final String APK_MIME_TYPE = "application/vnd.android.package-archive";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile boolean isDownloading = false;
    private static volatile DownloadCallback downloadCallback;

    private UpdateDownloader() {
    }

    /** 供设置页在前台展示「下载完成」对话框，回调在主线程执行 */
    public interface DownloadCallback {
        /**
         * @param savedLocation 用户可见的保存位置（如 {@code Download/RadioDroid/xxx.apk}）
         */
        void onDownloadFinished(String savedLocation);

        void onDownloadFailed();
    }

    public static void setDownloadCallback(DownloadCallback callback) {
        downloadCallback = callback;
    }

    public static void startDownload(Context context, UpdateInfo info) {
        if (isDownloading || info == null || info.apkUrl == null) {
            return;
        }
        isDownloading = true;
        createChannels(context);
        Toast.makeText(context, R.string.update_download_started, Toast.LENGTH_SHORT).show();
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            try {
                // 清理旧版本遗留在缓存目录中的安装包
                deleteDirContents(new File(appContext.getCacheDir(), "update"));
                String savedLocation = downloadApk(appContext, info);
                showDownloadCompleteNotification(appContext, savedLocation);
                notifyDownloadFinished(savedLocation);
            } catch (Exception e) {
                Log.w(TAG, "Download failed: " + e.getMessage());
                showDownloadFailedNotification(appContext);
                notifyDownloadFailed(appContext);
            } finally {
                isDownloading = false;
            }
        }, "AppUpdateDownload").start();
    }

    private static void notifyDownloadFinished(final String savedLocation) {
        final DownloadCallback callback = downloadCallback;
        if (callback != null) {
            MAIN_HANDLER.post(() -> callback.onDownloadFinished(savedLocation));
        }
    }

    private static void notifyDownloadFailed(final Context context) {
        MAIN_HANDLER.post(() -> {
            Toast.makeText(context, R.string.update_download_failed, Toast.LENGTH_LONG).show();
            DownloadCallback callback = downloadCallback;
            if (callback != null) {
                callback.onDownloadFailed();
            }
        });
    }

    /**
     * 打开系统「下载」界面，由用户自行点击 APK 安装。
     * 应用不再主动拉起安装器，因此无需「安装未知应用」权限。
     */
    public static void openDownloadsFolder(Context context) {
        Intent intent = new Intent("android.intent.action.VIEW_DOWNLOADS");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) != null) {
            try {
                context.startActivity(intent);
                return;
            } catch (ActivityNotFoundException ignored) {
                // 继续尝试下面的兜底入口
            }
        }

        Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
        fallback.setType("*/*");
        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(fallback);
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "No downloads UI found: " + e.getMessage());
            Toast.makeText(context, R.string.update_open_downloads_failed, Toast.LENGTH_LONG).show();
        }
    }

    public static void showUpdateAvailableNotification(Context context, UpdateInfo info) {
        createChannels(context);
        Intent intent = new Intent(context, UpdateReceiver.class);
        intent.setAction(UpdateReceiver.ACTION_DOWNLOAD_UPDATE);
        intent.putExtra(UpdateReceiver.EXTRA_VERSION, info.latestVersion);
        intent.putExtra(UpdateReceiver.EXTRA_URL, info.apkUrl);
        intent.putExtra(UpdateReceiver.EXTRA_FILE_NAME, info.apkFileName);
        intent.putExtra(UpdateReceiver.EXTRA_SIZE, info.apkSize);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.update_found_title, info.latestVersion))
                .setContentText(context.getString(R.string.update_download))
                .setSmallIcon(R.drawable.ic_refresh)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
        ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, notification);
    }

    static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_app_update_name),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(context.getString(R.string.notification_channel_app_update_description));
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setShowBadge(true);
            manager.createNotificationChannel(channel);

            NotificationChannel progressChannel = new NotificationChannel(
                    CHANNEL_ID_PROGRESS,
                    context.getString(R.string.notification_channel_app_update_progress_name),
                    NotificationManager.IMPORTANCE_LOW);
            progressChannel.setDescription(context.getString(R.string.notification_channel_app_update_description));
            progressChannel.enableLights(false);
            progressChannel.enableVibration(false);
            progressChannel.setShowBadge(false);
            manager.createNotificationChannel(progressChannel);

            // 旧的低重要性渠道会导致「下载完成」通知不弹出，升级后删除
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID);
        }
    }

    /**
     * 下载 APK 到系统“下载/RadioDroid”目录。
     *
     * @return 用户可见的保存位置
     */
    private static String downloadApk(Context context, UpdateInfo info) throws IOException {
        String fileName = (info.apkFileName != null && !info.apkFileName.isEmpty())
                ? info.apkFileName : "RadioDroid-update.apk";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return downloadToMediaStore(context, info, fileName);
        }
        return downloadToLegacyDownloads(context, info, fileName);
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static String downloadToMediaStore(Context context, UpdateInfo info, String fileName) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME_TYPE);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + File.separator + DOWNLOAD_SUBDIR);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("Cannot create download entry");
        }

        boolean success = false;
        try {
            OutputStream output = resolver.openOutputStream(uri);
            if (output == null) {
                throw new IOException("Cannot open download stream");
            }
            try {
                copyApk(context, info, output);
            } finally {
                output.close();
            }

            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            success = true;

            String actualName = queryDisplayName(resolver, uri, fileName);
            return Environment.DIRECTORY_DOWNLOADS + File.separator + DOWNLOAD_SUBDIR + File.separator + actualName;
        } finally {
            if (!success) {
                resolver.delete(uri, null, null);
            }
        }
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri, String fallback) {
        try (Cursor cursor = resolver.query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot query saved file name: " + e.getMessage());
        }
        return fallback;
    }

    /**
     * Android 9 及以下没有 MediaStore.Downloads；优先写公共“下载”目录
     * （需要存储权限），权限缺失时退回应用专属外部目录，保证更新流程不中断。
     */
    @SuppressWarnings("deprecation")
    private static String downloadToLegacyDownloads(Context context, UpdateInfo info, String fileName) throws IOException {
        boolean canWritePublic = ContextCompat.checkSelfPermission(context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;

        File base = canWritePublic
                ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                : context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) {
            base = context.getFilesDir();
        }
        File dir = new File(base, DOWNLOAD_SUBDIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create download directory");
        }

        File apkFile = new File(dir, fileName);
        if (apkFile.exists() && !apkFile.delete()) {
            throw new IOException("Cannot overwrite old update file");
        }
        try (OutputStream output = new FileOutputStream(apkFile)) {
            copyApk(context, info, output);
        }

        return canWritePublic
                ? Environment.DIRECTORY_DOWNLOADS + File.separator + DOWNLOAD_SUBDIR + File.separator + fileName
                : apkFile.getAbsolutePath();
    }

    private static void copyApk(Context context, UpdateInfo info, OutputStream output) throws IOException {
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        OkHttpClient client = app.getHttpClient().newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
        Request request = new Request.Builder().url(info.apkUrl).build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            long total = response.body().contentLength();
            if (total <= 0) {
                total = info.apkSize;
            }
            try (InputStream input = response.body().byteStream()) {
                byte[] buffer = new byte[8192];
                long written = 0;
                int lastPercent = -1;
                long lastProgressUpdate = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    written += read;
                    int percent = total > 0 ? (int) (written * 100 / total) : -1;
                    // 限制进度通知频率：系统对同一应用有每秒约 5 条的通知限流，
                    // 刷新过快会导致「下载完成」通知被直接丢弃（Issue #55）
                    long now = SystemClock.elapsedRealtime();
                    if (percent >= 0 && percent != lastPercent && now - lastProgressUpdate >= 1000) {
                        lastPercent = percent;
                        lastProgressUpdate = now;
                        updateProgressNotification(context, percent);
                    }
                }
                output.flush();
            }
        }
    }

    private static void updateProgressNotification(Context context, int percent) {
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID_PROGRESS)
                .setContentTitle(context.getString(R.string.update_downloading))
                .setContentText(percent + "%")
                .setSmallIcon(R.drawable.ic_refresh)
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build();
        ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, notification);
    }

    private static void showDownloadCompleteNotification(Context context, String savedLocation) {
        Intent intent = new Intent("android.intent.action.VIEW_DOWNLOADS");
        if (intent.resolveActivity(context.getPackageManager()) == null) {
            intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.update_download_complete_title))
                .setContentText(context.getString(R.string.update_download_complete))
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(context.getString(R.string.update_download_complete_message, savedLocation)))
                .setSmallIcon(R.drawable.ic_refresh)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build();
        ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, notification);
    }

    private static void showDownloadFailedNotification(Context context) {
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.update_download_failed))
                .setSmallIcon(R.drawable.ic_refresh)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
        ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID, notification);
    }

    private static void deleteDirContents(File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}

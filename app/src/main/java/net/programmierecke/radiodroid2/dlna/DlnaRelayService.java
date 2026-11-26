package net.programmierecke.radiodroid2.dlna;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;

/**
 * DLNA 中继期间的前台服务。
 * <p>
 * 中继依赖应用进程持续运行，只持有 WakeLock 时应用切到后台仍可能被系统冻结或回收，
 * 表现为“手机一离开前台，音箱就断流”。用前台服务把进程保持为活跃状态，
 * 同时在通知里显示当前投放的电台，并提供停止入口。
 */
public class DlnaRelayService extends Service {
    private static final String CHANNEL_ID = "dlna_relay";
    private static final int NOTIFICATION_ID = 4711;

    private static final String ACTION_START = "net.programmierecke.radiodroid2.action.DLNA_RELAY_START";
    private static final String ACTION_STOP = "net.programmierecke.radiodroid2.action.DLNA_RELAY_STOP";
    private static final String EXTRA_STATION_NAME = "station_name";

    public static void start(@NonNull Context context, @NonNull String stationName) {
        Intent intent = new Intent(context, DlnaRelayService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_STATION_NAME, stationName);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stop(@NonNull Context context) {
        context.stopService(new Intent(context, DlnaRelayService.class));
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            if (app != null) {
                app.getDlnaManager().stop();
            }
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (!ACTION_START.equals(action)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        String stationName = intent.getStringExtra(EXTRA_STATION_NAME);
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification(stationName));
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.dlna_relay_notification_title),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(@Nullable String stationName) {
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE;

        Intent openIntent = new Intent(this, ActivityMain.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent, pendingIntentFlags);

        Intent stopIntent = new Intent(this, DlnaRelayService.class).setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, pendingIntentFlags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_play_arrow_white_24dp)
                .setContentTitle(getString(R.string.dlna_relay_notification_title))
                .setContentText(stationName)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_stop_white_24dp, getString(R.string.action_stop), stopPendingIntent)
                .build();
    }
}

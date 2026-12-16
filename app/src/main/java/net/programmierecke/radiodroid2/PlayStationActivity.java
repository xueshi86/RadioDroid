package net.programmierecke.radiodroid2;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import net.programmierecke.radiodroid2.service.PlayerService;

/**
 * 外部自动化（MacroDroid 等）的透明跳板入口。
 *
 * <p>只负责把 Intent 转发给 {@link PlayerService}，不显示界面也不持有播放状态。
 * 外部工具启动 Activity 时应用处于前台，从而可以合法启动前台播放服务；
 * 熄屏/锁屏或 force-stop 后仍受系统后台限制，无法保证起播。</p>
 *
 * <p>公开接口（保持兼容，勿改名）：
 * action：{@link PlayerService#ACTION_EXTERNAL_PLAY_STATION}、
 * {@link PlayerService#ACTION_EXTERNAL_PAUSE}、{@link PlayerService#ACTION_EXTERNAL_STOP}；
 * 播放额外参数：station_uuid（兼容 station_id、STATION_UUID）。</p>
 */
public class PlayStationActivity extends Activity {
    private static final String TAG = "ExternalPlay";
    /**
     * 延迟结束透明 Activity，避免紧接其后的第二条命令命中正在 finish 的实例而丢失。
     */
    private static final long FINISH_DELAY_MS = 400L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable finishRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing()) {
                finish();
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(finishRunnable);
        super.onDestroy();
    }

    private void handleIntent(@Nullable Intent intent) {
        if (intent == null) {
            scheduleFinish();
            return;
        }

        String action = intent.getAction();
        String serviceAction;
        String stationUuid = null;
        if (PlayerService.ACTION_EXTERNAL_PLAY_STATION.equals(action)) {
            serviceAction = action;
            stationUuid = firstNonEmpty(
                    intent.getStringExtra(PlayerService.EXTRA_EXTERNAL_STATION_UUID),
                    intent.getStringExtra("station_id"),
                    intent.getStringExtra("STATION_UUID"));
            if (stationUuid != null) {
                stationUuid = stationUuid.trim();
            }
            if (TextUtils.isEmpty(stationUuid)) {
                Log.w(TAG, "Play station ignored: missing station_uuid");
                scheduleFinish();
                return;
            }
        } else if (PlayerService.ACTION_EXTERNAL_PAUSE.equals(action)) {
            serviceAction = action;
        } else if (PlayerService.ACTION_EXTERNAL_STOP.equals(action)) {
            serviceAction = action;
        } else {
            Log.w(TAG, "Ignored unsupported external action: " + action);
            scheduleFinish();
            return;
        }

        Intent serviceIntent = new Intent(this, PlayerService.class);
        serviceIntent.setAction(serviceAction);
        if (stationUuid != null) {
            serviceIntent.putExtra(PlayerService.EXTRA_EXTERNAL_STATION_UUID, stationUuid);
        }

        try {
            if (PlayerService.ACTION_EXTERNAL_PLAY_STATION.equals(serviceAction)) {
                ContextCompat.startForegroundService(this, serviceIntent);
            } else {
                startService(serviceIntent);
            }
            Log.i(TAG, "Forwarded external command: " + serviceAction
                    + (stationUuid == null ? "" : " uuid=" + stationUuid));
        } catch (RuntimeException e) {
            Log.e(TAG, "Unable to forward external command: " + serviceAction, e);
        }
        scheduleFinish();
    }

    private void scheduleFinish() {
        handler.removeCallbacks(finishRunnable);
        handler.postDelayed(finishRunnable, FINISH_DELAY_MS);
    }

    @Nullable
    private static String firstNonEmpty(@Nullable String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        }
        return null;
    }
}

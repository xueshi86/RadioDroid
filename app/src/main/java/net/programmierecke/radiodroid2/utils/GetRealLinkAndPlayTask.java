package net.programmierecke.radiodroid2.utils;

import android.content.Context;
import android.os.RemoteException;
import android.util.Log;

import net.programmierecke.radiodroid2.IPlayerService;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.lang.ref.WeakReference;

/**
 * 直接使用本地存储的电台 URL 播放（原 AsyncTask 版本的后台工作体早已清空，
 * 仅剩主线程播放动作，随 AsyncTask 弃用一并简化为直接调用）。
 * {@link #run()} 必须在主线程调用。
 */
public class GetRealLinkAndPlayTask {
    private static final String TAG = "GetRealLinkAndPlayTask";

    private WeakReference<Context> contextRef;
    private DataRadioStation station;
    private WeakReference<IPlayerService> playerServiceRef;

    public GetRealLinkAndPlayTask(Context context, DataRadioStation station, IPlayerService playerService) {
        this.contextRef = new WeakReference<>(context);
        this.station = station;
        this.playerServiceRef = new WeakReference<>(playerService);
    }

    public void run() {
        IPlayerService playerService = playerServiceRef.get();
        if (playerService != null) {
            try {
                // 直接使用本地存储的电台URL，不再获取"真实"链接
                if (station.StreamUrl != null && !station.StreamUrl.isEmpty()) {
                    station.playableUrl = station.StreamUrl;
                    playerService.SetStation(station);
                    playerService.Play(false);
                } else {
                    Log.w(TAG, "Station StreamUrl is null or empty: " + station.StationUuid);
                }
            } catch (RemoteException e) {
                Log.e(TAG, "Error playing station", e);
            }
        }
    }
}

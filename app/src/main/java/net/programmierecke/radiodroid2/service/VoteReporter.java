package net.programmierecke.radiodroid2.service;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioBrowserServerManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 点赞投票上报（radio-browser vote 端点 json/vote/&lt;uuid&gt;）。
 *
 * 规则：
 * - 与播放点击共用社区上报总开关 {@link ClickReporter#PREF_REPORTING_ENABLED}，
 *   关闭时不发起任何请求（投票按钮点击后提示去设置里打开）；
 * - 每台电台只能投一票：投过的 uuid 记录在本地，重复点击只提示不请求；
 * - 请求进行中的 uuid 加锁，连点不会产生重复请求；
 * - 成功后立即写入本地集合，界面把心形点亮为红色（区别于收藏的黄色五角星）；
 * - 失败静默：弹一条短提示后结束，不自动重试。
 */
public class VoteReporter {

    private static final String TAG = "AMA-Vote";

    /** 已投票电台 uuid 集合 */
    private static final String PREF_VOTED_UUIDS = "voted_station_uuids";

    /** 请求进行中的 uuid，防止连点重复请求 */
    private static final Set<String> inFlight = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public interface VoteCallback {
        /**
         * 投票流程结束（在主线程回调）。
         *
         * @param success 是否已成功投票（含本次刚投成功）
         */
        void onFinished(boolean success);
    }

    private VoteReporter() {
    }

    public static boolean isVoted(Context context, String stationUuid) {
        if (context == null || stationUuid == null || stationUuid.isEmpty()) {
            return false;
        }
        Set<String> voted = getVotedUuids(context);
        return voted.contains(stationUuid);
    }

    /**
     * 本机已投票的电台数量。
     */
    public static int getVotedCount(Context context) {
        if (context == null) {
            return 0;
        }
        return getVotedUuids(context).size();
    }

    private static Set<String> getVotedUuids(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        Set<String> voted = prefs.getStringSet(PREF_VOTED_UUIDS, null);
        return voted == null ? Collections.emptySet() : voted;
    }

    /**
     * 为电台投票。线程安全，可从 UI 线程直接调用，结果通过回调通知。
     */
    public static void vote(Context context, DataRadioStation station, VoteCallback callback) {
        if (context == null || station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
            notifyFinished(callback, false);
            return;
        }

        final Context appContext = context.getApplicationContext();
        final String stationUuid = station.StationUuid;

        if (!ClickReporter.isReportingEnabled(appContext)) {
            toast(appContext, R.string.vote_disabled);
            notifyFinished(callback, false);
            return;
        }

        if (isVoted(appContext, stationUuid)) {
            toast(appContext, R.string.vote_already);
            notifyFinished(callback, false);
            return;
        }

        if (!inFlight.add(stationUuid)) {
            // 已有同样的请求在路上，忽略这次点击
            notifyFinished(callback, false);
            return;
        }

        String currentServer = RadioBrowserServerManager.getCurrentServer(appContext);
        if (currentServer == null) {
            inFlight.remove(stationUuid);
            toast(appContext, R.string.vote_failed);
            notifyFinished(callback, false);
            return;
        }

        String url = RadioBrowserServerManager.constructEndpoint(currentServer, "json/vote/" + stationUuid);
        Request request = new Request.Builder().url(url).get().build();

        try {
            RadioDroidApp app = (RadioDroidApp) appContext;
            app.getHttpClient().newCall(request).enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    inFlight.remove(stationUuid);
                    Log.d(TAG, "vote failed (silent): " + stationUuid + " err=" + e.getMessage());
                    toast(appContext, R.string.vote_failed);
                    notifyFinished(callback, false);
                }

                @Override
                public void onResponse(Call call, Response response) {
                    boolean success = false;
                    try {
                        success = response.isSuccessful();
                        if (success) {
                            markVoted(appContext, stationUuid);
                            Log.d(TAG, "vote reported OK: " + stationUuid);
                        } else {
                            Log.d(TAG, "vote HTTP " + response.code() + ": " + stationUuid);
                        }
                    } finally {
                        if (response != null) {
                            response.close();
                        }
                        inFlight.remove(stationUuid);
                    }
                    toast(appContext, success ? R.string.vote_success : R.string.vote_failed);
                    notifyFinished(callback, success);
                }
            });
        } catch (Exception e) {
            inFlight.remove(stationUuid);
            Log.d(TAG, "vote exception (silent): " + e.getMessage());
            notifyFinished(callback, false);
        }
    }

    private static void markVoted(Context context, String stationUuid) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        // getStringSet 返回的集合不可直接修改，先复制
        Set<String> current = prefs.getStringSet(PREF_VOTED_UUIDS, null);
        Set<String> updated = current == null ? new HashSet<>() : new HashSet<>(current);
        if (!updated.add(stationUuid)) {
            return;
        }
        prefs.edit().putStringSet(PREF_VOTED_UUIDS, updated).apply();

        // 通知所有正在展示该电台的列表/播放器刷新心形状态
        Intent intent = new Intent(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED);
        intent.putExtra(DataRadioStation.RADIO_STATION_UUID, stationUuid);
        LocalBroadcastManager.getInstance(context.getApplicationContext()).sendBroadcast(intent);
    }

    private static void toast(Context context, int resId) {
        new Handler(Looper.getMainLooper()).post(
                () -> Toast.makeText(context, resId, Toast.LENGTH_SHORT).show());
    }

    private static void notifyFinished(VoteCallback callback, boolean success) {
        if (callback == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> callback.onFinished(success));
    }
}

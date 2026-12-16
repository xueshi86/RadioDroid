package net.programmierecke.radiodroid2.service;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import com.google.android.material.snackbar.Snackbar;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioBrowserServerManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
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
 * - 点击后先进入 {@link #UNDO_WINDOW_MS} 的撤销窗口：心形立即点亮，界面底部
 *   弹出「已投票 · 撤销」条；窗口内撤销则完全不发请求，超时才真正上报；
 * - 撤销窗口只存内存：进程结束即丢弃，不会留下未上报的幽灵票；
 * - 每台电台只能投一票：投过的 uuid 记录在本地，重复点击只提示不请求；
 * - 请求进行中的 uuid 加锁，连点不会产生重复请求；
 * - 成功后立即写入本地集合，界面把心形点亮为红色（区别于收藏的黄色五角星）；
 * - 失败弹一条短提示并恢复空心，不自动重试；
 * - 社区端点没有减票接口，票一旦上报就无法撤回，因此已投电台再次点击只提示。
 */
public class VoteReporter {

    private static final String TAG = "AMA-Vote";

    /** 撤销窗口时长：点击后在此时长内撤销不会产生任何网络请求 */
    public static final long UNDO_WINDOW_MS = 10000L;

    /** 已投票电台 uuid 集合 */
    private static final String PREF_VOTED_UUIDS = "voted_station_uuids";

    /** 撤销窗口中待提交的投票：uuid → 待执行的提交任务（仅内存） */
    private static final Map<String, Runnable> pendingVotes = new ConcurrentHashMap<>();

    /** 请求进行中的 uuid，防止连点重复请求 */
    private static final Set<String> inFlight = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** 当前展示的撤销条：同一时间只保留一条，新的点赞替换旧的 */
    private static Snackbar currentSnackbar;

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

    /**
     * 是否已成功投票（票已上报给社区）。
     */
    public static boolean isVoted(Context context, String stationUuid) {
        if (context == null || stationUuid == null || stationUuid.isEmpty()) {
            return false;
        }
        return getVotedUuids(context).contains(stationUuid);
    }

    /**
     * 是否处于撤销窗口（心形已点亮，但请求尚未发出）。
     */
    public static boolean isPending(Context context, String stationUuid) {
        return stationUuid != null && !stationUuid.isEmpty() && pendingVotes.containsKey(stationUuid);
    }

    /**
     * 界面是否应显示为已投票（已上报或在撤销窗口中）。
     */
    public static boolean isActive(Context context, String stationUuid) {
        return isVoted(context, stationUuid) || isPending(context, stationUuid);
    }

    /**
     * 本机已投票的电台数量（只计已上报的，撤销窗口中的不计入）。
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
     * 点赞并进入撤销窗口。窗口内可调用 {@link #undo(Context, String)} 撤销，
     * 超时后才真正上报。
     *
     * @return true 表示已进入撤销窗口；false 表示未开始（开关关闭、已投过、
     *         已在撤销窗口或参数无效），此时不会发起请求
     */
    public static boolean voteDeferred(Context context, DataRadioStation station, VoteCallback callback) {
        if (context == null || station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
            return false;
        }

        final Context appContext = context.getApplicationContext();
        final String stationUuid = station.StationUuid;

        if (!ClickReporter.isReportingEnabled(appContext)) {
            toast(appContext, R.string.vote_disabled);
            return false;
        }

        if (isVoted(appContext, stationUuid)) {
            toast(appContext, R.string.vote_already);
            return false;
        }

        if (isPending(appContext, stationUuid)) {
            return false;
        }

        final Runnable commitTask = () -> commitVote(appContext, station, callback);
        if (pendingVotes.putIfAbsent(stationUuid, commitTask) != null) {
            return false;
        }

        broadcastStationChanged(appContext, stationUuid);
        mainHandler.postDelayed(commitTask, UNDO_WINDOW_MS);
        return true;
    }

    /**
     * 撤销撤销窗口内的投票：取消待提交任务，心形恢复空心，不发起任何请求。
     *
     * @return true 表示撤销成功；false 表示该电台不在撤销窗口内
     */
    public static boolean undo(Context context, String stationUuid) {
        if (context == null || stationUuid == null || stationUuid.isEmpty()) {
            return false;
        }
        final Context appContext = context.getApplicationContext();
        final Runnable commitTask = pendingVotes.remove(stationUuid);
        if (commitTask == null) {
            return false;
        }
        mainHandler.removeCallbacks(commitTask);
        Log.d(TAG, "vote undone before report: " + stationUuid);
        broadcastStationChanged(appContext, stationUuid);
        return true;
    }

    /**
     * 展示「已投票 · 撤销」条，窗口结束（10 秒）时自动收起，与上报时刻一致。
     *
     * @param anyView 任意已附着到窗口的视图，内部会定位到 Activity 内容区作为锚点
     */
    public static void showUndoSnackbar(Context context, View anyView, DataRadioStation station) {
        if (context == null || anyView == null || station == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        final String stationUuid = station.StationUuid;
        final String stationName = station.Name == null ? "" : station.Name;

        mainHandler.post(() -> {
            if (currentSnackbar != null) {
                currentSnackbar.dismiss();
                currentSnackbar = null;
            }

            // 锚定到 Activity 内容区：列表项会随滚动离开，直接以 itemView 为锚点会错位
            View root = anyView.getRootView();
            View content = root.findViewById(android.R.id.content);
            View anchor = content != null ? content : root;

            Snackbar snackbar = Snackbar.make(anchor,
                    appContext.getString(R.string.vote_snackbar_voted, stationName),
                    Snackbar.LENGTH_LONG);
            snackbar.setAction(R.string.vote_undo, v -> undo(appContext, stationUuid));
            snackbar.addCallback(new Snackbar.Callback() {
                @Override
                public void onDismissed(Snackbar transientBottomBar, int event) {
                    if (currentSnackbar == transientBottomBar) {
                        currentSnackbar = null;
                    }
                }
            });
            currentSnackbar = snackbar;
            snackbar.show();

            // 与上报时刻同时收起，避免票已提交后仍能点到「撤销」
            mainHandler.postDelayed(() -> {
                if (currentSnackbar == snackbar) {
                    snackbar.dismiss();
                    currentSnackbar = null;
                }
            }, UNDO_WINDOW_MS);
        });
    }

    private static void commitVote(Context appContext, DataRadioStation station, VoteCallback callback) {
        final String stationUuid = station.StationUuid;

        // 已被撤销（与撤销操作并发时的兜底）
        if (pendingVotes.remove(stationUuid) == null) {
            notifyFinished(callback, false);
            return;
        }

        if (isVoted(appContext, stationUuid)) {
            notifyFinished(callback, false);
            return;
        }

        if (!inFlight.add(stationUuid)) {
            // 已有同样的请求在路上
            notifyFinished(callback, false);
            return;
        }

        String currentServer = RadioBrowserServerManager.getCurrentServer(appContext);
        if (currentServer == null) {
            inFlight.remove(stationUuid);
            toast(appContext, R.string.vote_failed);
            broadcastStationChanged(appContext, stationUuid);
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
                    broadcastStationChanged(appContext, stationUuid);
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

                    if (success) {
                        // 成功不再弹提示：心形保持红色即为结果，撤销条已在此期间告知
                        broadcastStationChanged(appContext, stationUuid);
                    } else {
                        toast(appContext, R.string.vote_failed);
                        broadcastStationChanged(appContext, stationUuid);
                    }
                    notifyFinished(callback, success);
                }
            });
        } catch (Exception e) {
            inFlight.remove(stationUuid);
            Log.d(TAG, "vote exception (silent): " + e.getMessage());
            toast(appContext, R.string.vote_failed);
            broadcastStationChanged(appContext, stationUuid);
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
    }

    /** 通知所有正在展示该电台的列表/播放器刷新心形状态 */
    private static void broadcastStationChanged(Context context, String stationUuid) {
        Intent intent = new Intent(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED);
        intent.putExtra(DataRadioStation.RADIO_STATION_UUID, stationUuid);
        LocalBroadcastManager.getInstance(context.getApplicationContext()).sendBroadcast(intent);
    }

    private static void toast(Context context, int resId) {
        mainHandler.post(() -> Toast.makeText(context, resId, Toast.LENGTH_SHORT).show());
    }

    private static void notifyFinished(VoteCallback callback, boolean success) {
        if (callback == null) {
            return;
        }
        mainHandler.post(() -> callback.onFinished(success));
    }
}

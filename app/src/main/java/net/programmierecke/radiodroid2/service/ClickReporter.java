package net.programmierecke.radiodroid2.service;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import android.util.Log;

import net.programmierecke.radiodroid2.RadioBrowserServerManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 播放点击上报（radio-browser click 端点）。
 *
 * 规则：
 * - 播放成功（进入 Playing 首次分支）时触发；
 * - 同一电台 5 秒冷却，防止缓冲抖动/重复播放刷屏；
 * - 若本次播放已通过 getRealStationLink（json/url/&lt;uuid&gt;，服务端已计一次点击）
 *   解析过真实链接，则跳过网络上报（防双计）；
 * - 上报走异步 OkHttp enqueue，不阻塞播放线程；失败静默（仅 Debug 日志）；
 * - 上报成功后本地 clickcount+1（同步间隔内排序即时生效，下次同步以服务器值为准）；
 * - 隐私开关 report_click_counts 关闭时完全不发起网络请求。
 */
public class ClickReporter {

    private static final String TAG = "AMA-Click";
    private static final long COOLDOWN_MS = 5000L;

    /** 社区上报总开关（播放点击 + 点赞投票共用），关闭时不发任何社区请求 */
    public static final String PREF_REPORTING_ENABLED = "report_click_counts";

    /** 本机累计成功上报的播放点击次数（设置页可见性展示用，不含本地点击计数） */
    private static final String PREF_REPORTED_CLICK_COUNT = "reported_click_count";

    private static final Map<String, Long> lastReportedAt = new ConcurrentHashMap<>();

    private ClickReporter() {
    }

    /**
     * 社区上报总开关状态。关闭时播放点击与点赞投票都不发往社区。
     */
    public static boolean isReportingEnabled(Context context) {
        if (context == null) {
            return false;
        }
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .getBoolean(PREF_REPORTING_ENABLED, true);
    }

    /**
     * 本机已成功上报给社区的播放点击次数。
     */
    public static int getReportedClickCount(Context context) {
        if (context == null) {
            return 0;
        }
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .getInt(PREF_REPORTED_CLICK_COUNT, 0);
    }

    private static void countReportedClick(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        prefs.edit().putInt(PREF_REPORTED_CLICK_COUNT, prefs.getInt(PREF_REPORTED_CLICK_COUNT, 0) + 1).apply();
    }

    /**
     * 播放成功回调。线程安全，可安全从播放线程调用。
     */
    public static void report(Context context, DataRadioStation station) {
        if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
            return;
        }
        if (context == null) {
            return;
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        boolean enabled = prefs.getBoolean(PREF_REPORTING_ENABLED, true);
        if (!enabled) {
            Log.d(TAG, "click reporting disabled by preference, skip: " + station.StationUuid);
            return;
        }

        // 防双计：本次播放已通过 click 端点解析过链接（服务端已计数）
        if (Utils.lastResolveUsedClickEndpoint) {
            Utils.lastResolveUsedClickEndpoint = false;
            // 服务端已完成计数，同样记入「本机已上报点击」统计
            countReportedClick(context);
            Log.d(TAG, "click already counted via resolve endpoint, skip: " + station.StationUuid);
            return;
        }

        // 5 秒冷却
        long now = System.currentTimeMillis();
        Long last = lastReportedAt.get(station.StationUuid);
        if (last != null && now - last < COOLDOWN_MS) {
            Log.d(TAG, "click cooldown active, skip: " + station.StationUuid);
            return;
        }
        lastReportedAt.put(station.StationUuid, now);

        String currentServer = RadioBrowserServerManager.getCurrentServer(context);
        if (currentServer == null) {
            Log.d(TAG, "no server available, skip click report");
            return;
        }

        final String stationUuid = station.StationUuid;
        String url = RadioBrowserServerManager.constructEndpoint(currentServer, "json/url/" + stationUuid);
        Request request = new Request.Builder().url(url).get().build();

        try {
            RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
            app.getHttpClient().newCall(request).enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    // 失败静默：不重试，不打扰用户
                    Log.d(TAG, "click report failed (silent): " + stationUuid + " err=" + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) {
                    try {
                        if (response.isSuccessful()) {
                            incrementLocalClick(context, stationUuid);
                            countReportedClick(context);
                            Log.d(TAG, "click reported OK: " + stationUuid);
                        } else {
                            Log.d(TAG, "click report HTTP " + response.code() + ": " + stationUuid);
                        }
                    } finally {
                        if (response != null) {
                            response.close();
                        }
                    }
                }
            });
        } catch (Exception e) {
            Log.d(TAG, "click report exception (silent): " + e.getMessage());
        }
    }

    private static void incrementLocalClick(Context context, String stationUuid) {
        RadioStationRepository repository = RadioStationRepository.getInstance(context);
        if (repository != null) {
            repository.incrementStationClickCount(stationUuid);
        }
    }
}

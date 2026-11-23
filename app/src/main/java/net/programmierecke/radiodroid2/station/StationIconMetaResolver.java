package net.programmierecke.radiodroid2.station;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import net.programmierecke.radiodroid2.database.RadioDroidDatabase;
import net.programmierecke.radiodroid2.database.RadioStationDao;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 按 stationUuid 从本地数据库补齐「图标地址 + 主页地址」。
 *
 * <p>用于只记录了 iconUrl 的派生列表（曲目历史、收听统计等）。这些列表的条目在入库时
 * 只保存了当时的 {@code IconUrl}，而数据源中相当一部分电台没有 favicon 字段（该值为空）；
 * 播放器侧是靠 {@code HomePageUrl} 抓站点 favicon 才显示出图标的
 * （见 {@code FragmentPlayerFull} 的图标回退链路）。列表侧若只认 IconUrl 就会退化成占位图，
 * 因此必须用同一套回退链路把主页地址补上。
 *
 * <p>结果（含「查不到」的空结果）按 uuid 缓存在实例内，查询串行跑在数据库 executor 上，
 * 回调切回主线程。缓存未命中且正在查询中的 uuid 不会重复发起查询。
 */
public final class StationIconMetaResolver {

    /** 一条电台的图标来源。空字符串表示该字段在库中为空。 */
    public static final class Meta {
        public final String iconUrl;
        public final String homePageUrl;

        Meta(String iconUrl, String homePageUrl) {
            this.iconUrl = iconUrl != null ? iconUrl : "";
            this.homePageUrl = homePageUrl != null ? homePageUrl : "";
        }

        /** 是否拿到了可用于加载图标的地址（主图标，或主页 favicon 兜底）。 */
        public boolean hasAnyUrl() {
            return !TextUtils.isEmpty(iconUrl) || !TextUtils.isEmpty(homePageUrl);
        }
    }

    /** 解析完成回调，在主线程执行。 */
    public interface OnResolvedListener {
        /**
         * @param resolvedUuids 本批次完成解析的电台 UUID（含查询不到的空结果），供调用方按项刷新
         */
        void onResolved(Collection<String> resolvedUuids);
    }

    private static final Meta EMPTY_META = new Meta("", "");

    /** 单次 IN 查询的 UUID 数量，留出余量避免触碰 SQLite 的绑定变量上限。 */
    private static final int BATCH_SIZE = 200;

    private final RadioDroidDatabase database;
    private final RadioStationDao dao;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Map<String, Meta> cache = new HashMap<>();
    private final Set<String> inFlight = new HashSet<>();

    public StationIconMetaResolver(RadioDroidDatabase database) {
        this.database = database;
        this.dao = database.radioStationDao();
    }

    /**
     * 已解析到的结果；尚未解析过返回 null（调用方据此决定是否等待或先显示占位图）。
     */
    public Meta getCached(String stationUuid) {
        if (TextUtils.isEmpty(stationUuid)) {
            return null;
        }
        return cache.get(stationUuid);
    }

    /**
     * 解析给定 UUID 集合中尚未缓存的部分。全部命中缓存时不查库、不回调。
     *
     * @param stationUuids 需要补齐的电台 UUID（可含空值，会被跳过）
     * @param listener     解析完成回调（主线程）；批次内无有效 UUID 时不会被调用
     */
    public void resolve(Collection<String> stationUuids, OnResolvedListener listener) {
        final List<String> pending = new ArrayList<>();
        for (String uuid : stationUuids) {
            if (!TextUtils.isEmpty(uuid) && !cache.containsKey(uuid) && inFlight.add(uuid)) {
                pending.add(uuid);
            }
        }
        if (pending.isEmpty()) {
            return;
        }

        database.getQueryExecutor().execute(() -> {
            final Map<String, Meta> loaded = new HashMap<>();
            for (int start = 0; start < pending.size(); start += BATCH_SIZE) {
                List<String> chunk = pending.subList(start, Math.min(start + BATCH_SIZE, pending.size()));
                try {
                    List<DataRadioStation> stations = dao.getStationsByIds(chunk);
                    if (stations != null) {
                        for (DataRadioStation station : stations) {
                            if (station != null && !TextUtils.isEmpty(station.StationUuid)) {
                                loaded.put(station.StationUuid, new Meta(station.IconUrl, station.HomePageUrl));
                            }
                        }
                    }
                } catch (Exception ignore) {
                    // 查询失败按「无地址」处理，走占位图，不阻断列表
                }
            }

            mainHandler.post(() -> {
                for (String uuid : pending) {
                    Meta meta = loaded.get(uuid);
                    cache.put(uuid, meta != null ? meta : EMPTY_META);
                    inFlight.remove(uuid);
                }
                if (listener != null) {
                    listener.onResolved(new ArrayList<>(pending));
                }
            });
        });
    }
}

package net.programmierecke.radiodroid2;

import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 电台累计收听时长管理器（Issue #58 用户反馈的第 3 点）。
 *
 * 数据语义：自本 App 安装起、按电台累计的收听时长，持久保存直至卸载应用；
 * 与旧版「累计收听」（播放服务运行期间全部电台合计、服务停止即清零）语义不同。
 *
 * 持久化在默认 SharedPreferences（键 station_listen_stats）中，因此
 * 「导出/导入设置」与 WebDAV 设置备份/恢复会自动携带本数据
 * （SettingsBackupHelper 序列化全部默认 SharedPreferences，且本键不在排除列表）。
 */
public class ListenStatsManager {

    /** 一台电台的累计收听统计条目。 */
    public static class Entry {
        public final String stationUuid;
        public String stationName;
        public String stationIconUrl;
        public long seconds;

        Entry(String stationUuid, String stationName, String stationIconUrl, long seconds) {
            this.stationUuid = stationUuid;
            this.stationName = stationName;
            this.stationIconUrl = stationIconUrl;
            this.seconds = seconds;
        }
    }

    /** Gson 序列化结构：uuid -&gt; {n:名称, i:图标地址, s:累计秒数}。 */
    private static class EntryData {
        String n;
        String i;
        long s;
    }

    private static final String PREF_KEY = "station_listen_stats";

    /**
     * 记录条数上限。统计数据自安装起累计且没有天然上限，UUID 变化或失效电台会让条目
     * 只增不减，进而放大每分钟全量序列化写盘、内存占用与设置备份体积。
     * 超过上限时淘汰累计收听最少的条目（正在播放的电台始终保留）。
     */
    private static final int MAX_ENTRIES = 500;

    private final SharedPreferences prefs;
    private final Gson gson = new Gson();
    private final Type jsonType = new TypeToken<HashMap<String, EntryData>>() { }.getType();

    /** uuid -&gt; 条目（保持插入顺序，输出时再按时长排序）。 */
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    /** 亚秒余数缓存：累计毫秒不足 1 秒的部分，待下次结算凑满再落盘。 */
    private final HashMap<String, Long> pendingMillis = new HashMap<>();

    /**
     * @param prefs 默认 SharedPreferences（与设置导出/备份共用同一存储，保证数据随设置正确导出导入）
     */
    public ListenStatsManager(SharedPreferences prefs) {
        this.prefs = prefs;
        reload();
        prefs.registerOnSharedPreferenceChangeListener(new OnSharedPreferenceChangeListener() {
            @Override
            public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                // 设置导入/备份恢复会直接覆写该键，此时重建内存缓存
                if (PREF_KEY.equals(key)) {
                    reload();
                }
            }
        });
    }

    /** 累加收听毫秒数（播放服务在状态结算与周期落盘时调用）。 */
    public void addMillis(String stationUuid, String stationName, String stationIconUrl, long millis) {
        if (stationUuid == null || stationUuid.isEmpty() || millis <= 0) {
            return;
        }
        Entry entry = entries.get(stationUuid);
        if (entry == null) {
            entry = new Entry(stationUuid,
                    stationName != null ? stationName : "",
                    stationIconUrl != null ? stationIconUrl : "",
                    0);
            entries.put(stationUuid, entry);
        } else {
            // 名称/图标以最近一次播放为准，电台改名后统计列表同步更新
            if (stationName != null && !stationName.isEmpty()) {
                entry.stationName = stationName;
            }
            if (stationIconUrl != null && !stationIconUrl.isEmpty()) {
                entry.stationIconUrl = stationIconUrl;
            }
        }

        long pending = pendingMillis.containsKey(stationUuid) ? pendingMillis.get(stationUuid) : 0L;
        pending += millis;
        long seconds = pending / 1000;
        pendingMillis.put(stationUuid, pending % 1000);
        if (seconds > 0) {
            entry.seconds += seconds;
            trimToLimit(stationUuid);
            persist();
        }
    }

    /**
     * 条目数超过上限时淘汰累计收听最少的条目，直到回到上限以内。
     *
     * @param keepUuid 需要始终保留的电台（正在播放的电台），可为 null
     */
    private void trimToLimit(String keepUuid) {
        while (entries.size() > MAX_ENTRIES) {
            String victimUuid = null;
            long victimSeconds = Long.MAX_VALUE;
            for (Entry entry : entries.values()) {
                if (entry.stationUuid.equals(keepUuid)) {
                    continue;
                }
                if (entry.seconds < victimSeconds) {
                    victimSeconds = entry.seconds;
                    victimUuid = entry.stationUuid;
                }
            }
            if (victimUuid == null) {
                return;
            }
            entries.remove(victimUuid);
            pendingMillis.remove(victimUuid);
        }
    }

    /** 指定电台的累计收听秒数（从未听过返回 0）。 */
    public long getSeconds(String stationUuid) {
        if (stationUuid == null) {
            return 0;
        }
        Entry entry = entries.get(stationUuid);
        return entry == null ? 0 : entry.seconds;
    }

    /**
     * 电台 UUID 变化（数据库重建）时把累计时长迁移到新 UUID：
     * 两边都有记录时时长累加，名称/图标保留较新的有效值。
     */
    public void migrateUuid(String oldUuid, String newUuid) {
        if (oldUuid == null || newUuid == null || oldUuid.equals(newUuid)) {
            return;
        }
        Entry oldEntry = entries.get(oldUuid);
        if (oldEntry == null) {
            return;
        }
        Entry newEntry = entries.get(newUuid);
        if (newEntry == null) {
            entries.put(newUuid, new Entry(newUuid, oldEntry.stationName, oldEntry.stationIconUrl, oldEntry.seconds));
        } else {
            newEntry.seconds += oldEntry.seconds;
            if (newEntry.stationName == null || newEntry.stationName.isEmpty()) {
                newEntry.stationName = oldEntry.stationName;
            }
            if (newEntry.stationIconUrl == null || newEntry.stationIconUrl.isEmpty()) {
                newEntry.stationIconUrl = oldEntry.stationIconUrl;
            }
        }
        entries.remove(oldUuid);

        Long pending = pendingMillis.remove(oldUuid);
        if (pending != null) {
            Long newPending = pendingMillis.get(newUuid);
            pendingMillis.put(newUuid, (newPending != null ? newPending : 0L) + pending);
        }
        persist();
    }

    /** 听过的电台列表（未听过的电台不列入），按累计时长从多到少排序。 */
    public List<Entry> getEntriesSortedByTime() {
        List<Entry> list = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.seconds > 0) {
                list.add(entry);
            }
        }
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.seconds, a.seconds);
            }
        });
        return list;
    }

    private void persist() {
        HashMap<String, EntryData> data = new HashMap<>();
        for (Entry entry : entries.values()) {
            EntryData d = new EntryData();
            d.n = entry.stationName;
            d.i = entry.stationIconUrl;
            d.s = entry.seconds;
            data.put(entry.stationUuid, d);
        }
        prefs.edit().putString(PREF_KEY, gson.toJson(data)).apply();
    }

    private void reload() {
        entries.clear();
        pendingMillis.clear();
        try {
            String json = prefs.getString(PREF_KEY, null);
            if (json == null || json.isEmpty()) {
                return;
            }
            HashMap<String, EntryData> data = gson.fromJson(json, jsonType);
            if (data != null) {
                for (Map.Entry<String, EntryData> it : data.entrySet()) {
                    EntryData d = it.getValue();
                    if (d == null) {
                        continue;
                    }
                    entries.put(it.getKey(), new Entry(it.getKey(),
                            d.n != null ? d.n : "",
                            d.i != null ? d.i : "",
                            d.s > 0 ? d.s : 0));
                }
            }
        } catch (Exception ex) {
            // 数据损坏时清空重来，避免反复解析失败
            prefs.edit().remove(PREF_KEY).apply();
        }

        // 旧版本数据可能已超过上限：载入后立即裁剪并回写，避免继续膨胀
        int sizeBeforeTrim = entries.size();
        trimToLimit(null);
        if (entries.size() != sizeBeforeTrim) {
            persist();
        }
    }
}

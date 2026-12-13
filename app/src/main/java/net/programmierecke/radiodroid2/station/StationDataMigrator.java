package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import android.util.Log;

import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.database.RadioDroidDatabase;

import org.json.JSONObject;

import java.util.Map;
import java.util.Set;

/**
 * 电台 UUID 变化后的本地数据迁移。
 *
 * <p>当 {@link StationIdentityResolver} 发现某电台在本地数据库中的 UUID 已变化时调用：
 * 先记录到 {@link StationUuidAliases}，再把以旧 UUID 为键的本地数据迁移到新 UUID，
 * 包括备注、累计收听统计、曲目历史、逐台均衡器配置和闹钟里保存的电台对象。</p>
 *
 * <p>迁移只在名称/流地址能可靠匹配到同一电台时触发，且新键已有数据时保留新数据
 * （收听时长做累加），不会覆盖用户更新过的配置。</p>
 */
public final class StationDataMigrator {
    private static final String TAG = "StationDataMigrator";
    private static final String EQ_STATION_PREFIX = "station_eq_";
    private static final String ALARM_IDS_KEY = "alarm.ids";
    private static final String ALARM_STATION_KEY = "alarm.%s.station";

    private StationDataMigrator() {
    }

    /**
     * 把旧 UUID 下的本地数据迁移到新 UUID。
     *
     * <p>static synchronized：收藏/历史加载与启动自愈可能同时发现同一个旧 UUID，
     * 串行执行可避免收听时长等可累加数据被重复合并。</p>
     */
    public static synchronized void migrateUuid(Context context, String oldUuid, String newUuid) {
        if (context == null || oldUuid == null || newUuid == null
                || oldUuid.isEmpty() || newUuid.isEmpty() || oldUuid.equals(newUuid)) {
            return;
        }
        Context appContext = context.getApplicationContext();

        // 先记录别名：即使后续某一步迁移失败，旧 UUID 的入口（快捷方式等）仍能解析到当前电台
        StationUuidAliases.record(appContext, oldUuid, newUuid);

        if (appContext instanceof RadioDroidApp) {
            RadioDroidApp app = (RadioDroidApp) appContext;
            if (app.getStationNoteManager() != null) {
                app.getStationNoteManager().migrateUuid(oldUuid, newUuid);
            }
            if (app.getListenStatsManager() != null) {
                app.getListenStatsManager().migrateUuid(oldUuid, newUuid);
            }
        }

        try {
            RadioDroidDatabase.getDatabase(appContext).songHistoryDao().migrateStationUuid(oldUuid, newUuid);
        } catch (RuntimeException e) {
            Log.e(TAG, "track history migration failed", e);
        }

        migrateEqualizerPrefs(appContext, oldUuid, newUuid);
        migrateAlarms(appContext, oldUuid, newUuid);
    }

    /** 逐台均衡器配置：station_eq_&lt;旧UUID&gt;_* -> station_eq_&lt;新UUID&gt;_*。 */
    private static void migrateEqualizerPrefs(Context context, String oldUuid, String newUuid) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String oldPrefix = EQ_STATION_PREFIX + oldUuid + "_";
        String newPrefix = EQ_STATION_PREFIX + newUuid + "_";
        SharedPreferences.Editor editor = null;
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(oldPrefix)) {
                continue;
            }
            String newKey = newPrefix + key.substring(oldPrefix.length());
            if (prefs.contains(newKey)) {
                continue;
            }
            if (editor == null) {
                editor = prefs.edit();
            }
            Object value = entry.getValue();
            if (value instanceof String) {
                editor.putString(newKey, (String) value);
            } else if (value instanceof Integer) {
                editor.putInt(newKey, (Integer) value);
            } else if (value instanceof Long) {
                editor.putLong(newKey, (Long) value);
            } else if (value instanceof Float) {
                editor.putFloat(newKey, (Float) value);
            } else if (value instanceof Boolean) {
                editor.putBoolean(newKey, (Boolean) value);
            } else if (value instanceof Set) {
                @SuppressWarnings("unchecked")
                Set<String> stringSet = (Set<String>) value;
                editor.putStringSet(newKey, stringSet);
            } else {
                continue;
            }
            editor.remove(key);
        }
        if (editor != null) {
            editor.apply();
        }
    }

    /** 闹钟里保存的是整台电台 JSON，需要把其中的旧 UUID 换成当前 UUID。 */
    private static void migrateAlarms(Context context, String oldUuid, String newUuid) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String ids = prefs.getString(ALARM_IDS_KEY, "");
        if (ids == null || ids.isEmpty()) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;
        for (String id : ids.split(",")) {
            if (id.trim().isEmpty()) {
                continue;
            }
            String key = String.format(ALARM_STATION_KEY, id.trim());
            String stationJson = prefs.getString(key, null);
            if (stationJson == null) {
                continue;
            }
            try {
                JSONObject json = new JSONObject(stationJson);
                if (oldUuid.equals(json.optString("stationuuid", ""))) {
                    json.put("stationuuid", newUuid);
                    editor.putString(key, json.toString());
                    changed = true;
                }
            } catch (Exception e) {
                Log.e(TAG, "invalid alarm station json for alarm " + id, e);
            }
        }
        if (changed) {
            editor.apply();
        }
    }
}

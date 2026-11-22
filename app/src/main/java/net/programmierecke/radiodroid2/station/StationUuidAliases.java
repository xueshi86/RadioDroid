package net.programmierecke.radiodroid2.station;

import android.content.Context;
import androidx.preference.PreferenceManager;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 电台 UUID 别名表：旧 UUID -> 当前 UUID。
 *
 * <p>radio-browser 中的电台被重建后 stationuuid 会变化，而备注、收听统计、曲目历史、
 * 逐台音效、闹钟和快捷方式都以 UUID 为键。检测到变化时记录别名，
 * 既可把旧键数据迁移到新 UUID，也能让只拿到旧 UUID 的入口（桌面快捷方式、媒体会话、
 * 通知等无法再改写的 Intent）解析出当前 UUID。</p>
 *
 * <p>保存在默认 SharedPreferences 的 station_uuid_aliases 键下（JSON 对象），
 * 会随「导出/导入设置」一起备份恢复。</p>
 */
public final class StationUuidAliases {
    private static final String TAG = "StationUuidAliases";
    private static final String PREF_KEY = "station_uuid_aliases";
    private static final int MAX_HOPS = 8;

    private StationUuidAliases() {
    }

    /** 沿别名链解析出当前 UUID；无别名或入参为空时原样返回。 */
    public static String resolve(Context context, String uuid) {
        if (context == null || uuid == null || uuid.isEmpty()) {
            return uuid;
        }
        JSONObject aliases = load(context);
        String current = uuid;
        for (int i = 0; i < MAX_HOPS; i++) {
            String next = aliases.optString(current, "");
            if (next.isEmpty() || next.equals(current)) {
                break;
            }
            current = next;
        }
        return current;
    }

    /** 记录旧 UUID 到当前 UUID 的映射，并把指向旧 UUID 的已有别名一并收敛到当前 UUID。 */
    public static void record(Context context, String oldUuid, String newUuid) {
        if (context == null || oldUuid == null || newUuid == null
                || oldUuid.isEmpty() || newUuid.isEmpty() || oldUuid.equals(newUuid)) {
            return;
        }
        synchronized (StationUuidAliases.class) {
            JSONObject aliases = load(context);
            try {
                List<String> keys = new ArrayList<>();
                Iterator<String> iterator = aliases.keys();
                while (iterator.hasNext()) {
                    keys.add(iterator.next());
                }
                for (String key : keys) {
                    if (oldUuid.equals(aliases.optString(key, ""))) {
                        aliases.put(key, newUuid);
                    }
                }
                aliases.put(oldUuid, newUuid);
            } catch (Exception e) {
                Log.e(TAG, "record alias failed", e);
                return;
            }
            PreferenceManager.getDefaultSharedPreferences(context)
                    .edit()
                    .putString(PREF_KEY, aliases.toString())
                    .apply();
        }
    }

    private static JSONObject load(Context context) {
        String raw = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_KEY, "");
        if (raw == null || raw.isEmpty()) {
            return new JSONObject();
        }
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            Log.w(TAG, "ignore corrupted alias table");
            return new JSONObject();
        }
    }
}

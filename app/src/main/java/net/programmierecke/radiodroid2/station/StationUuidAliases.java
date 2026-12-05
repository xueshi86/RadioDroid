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

    /**
     * 别名表内存缓存：resolve() 在列表绑定等热路径上会被高频调用
     * （收藏查询、收藏/历史索引重建），此前每次都从 SharedPreferences 取出字符串并
     * 重新 JSON 解析一次。别名表只在 record() 时变化，缓存后 resolve 变为纯内存查表。
     */
    private static volatile JSONObject cachedAliases;

    private StationUuidAliases() {
    }

    /** 设置备份恢复等直接改写偏好的场景调用，丢弃缓存以便下次重新读取。 */
    public static void invalidate() {
        synchronized (StationUuidAliases.class) {
            cachedAliases = null;
        }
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
            try {
                // 写时复制：resolve() 在热路径上无锁读取缓存实例（JSONObject 非线程安全），
                // 不能在共享实例上原地修改；先拷贝快照、在副本上修改，最后整体发布。
                // Android org.json 没有 JSONObject(JSONObject) 拷贝构造，逐键复制；
                // 快照一经发布只会被读取，遍历复制安全
                JSONObject snapshot = load(context);
                JSONObject aliases = new JSONObject();
                Iterator<String> snapshotKeys = snapshot.keys();
                while (snapshotKeys.hasNext()) {
                    String key = snapshotKeys.next();
                    aliases.put(key, snapshot.opt(key));
                }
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
                PreferenceManager.getDefaultSharedPreferences(context)
                        .edit()
                        .putString(PREF_KEY, aliases.toString())
                        .apply();
                cachedAliases = aliases;
            } catch (Exception e) {
                Log.e(TAG, "record alias failed", e);
            }
        }
    }

    private static JSONObject load(Context context) {
        JSONObject cached = cachedAliases;
        if (cached != null) {
            return cached;
        }
        synchronized (StationUuidAliases.class) {
            if (cachedAliases == null) {
                cachedAliases = readFromPreferences(context);
            }
            return cachedAliases;
        }
    }

    private static JSONObject readFromPreferences(Context context) {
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

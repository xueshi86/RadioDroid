package net.programmierecke.radiodroid2.backup;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.players.loudness.LoudnessProfileStore;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.webdav.WebDavSettingsStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 应用设置（默认 SharedPreferences）与 JSON 备份文件之间的序列化工具。
 *
 * <p>本机「导出/导入设置」与 WebDAV「设置」备份/恢复共用本类，保证两条路径生成与读取的文件
 * 格式完全一致。导出内容为除运行时/临时状态外的全部用户设置；每个键以
 * {@code {"type":..., "value":...}} 形式显式标注类型，避免 JSON 数字在 int/long/float 之间
 * 以及 String 与 StringSet 之间的歧义。WebDAV 配置以独立的 {@code webdav} 节点附带服务器
 * 地址、目录与账号，密码因由设备绑定的 Android Keystore 加密而不导出。</p>
 *
 * <p>大部分键按原样覆盖写回，只有三类特殊处理：播放历史合并追加、收听统计按来源桶取最大值、
 * 响度档案按电台取更新时间较新者（{@code LoudnessProfileStore#mergeImported}）。</p>
 */
public final class SettingsBackupHelper {

    public static final int FORMAT_VERSION = 1;

    /** JSON 备份文件的扩展名。 */
    public static final String FILE_EXTENSION = "json";

    private static final Charset UTF8 = Charset.forName("UTF-8");

    /**
     * 运行时/临时状态键：不参与导出，导入时也跳过，避免把过期状态带到新设备。
     *
     * <p>分为三组：本地数据库状态缓存（由数据库重新计算）、增量更新水位（与本地库状态绑定）、
     * 其它纯运行时状态（导航选中项、更新检查节流时间、录音序号计数器）。</p>
     */
    private static final Set<String> EXCLUDED_KEYS = new HashSet<>(Arrays.asList(
            // 本地数据库状态缓存
            "local_database_last_status",
            "local_database_last_error",
            "local_database_last_update",
            "local_database_station_count",
            "database_status_summary",
            // 增量更新水位（与本地数据库状态绑定，恢复设置时不应带入）
            "incremental_lastchange_time",
            // 纯运行时状态
            "last_selectedMenuItem",
            "auto_check_update_last_time",
            "record_num",
            // 上次播放电台及其来源列表（Issue #57）：服务重启恢复切台队列用的运行时状态
            "last_played_station_uuid",
            "last_played_queue_source",
            // 电台自定义备注（Issue #54）：独立于设置的单独数据，走 station_notes.json 专属导入导出，
            // 不允许混入设置备份文件
            "station_notes",
            // 收藏电台：走独立的收藏备份文件（M3U）导入导出，不再混入设置备份文件
            "favourites"
    ));

    private SettingsBackupHelper() {
    }

    /** 统计可导出的设置项数量（用于生成默认文件名）。 */
    public static int countExportableKeys(Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        int count = 0;
        boolean hasLoudnessProfiles = false;
        for (String key : preferences.getAll().keySet()) {
            if (EXCLUDED_KEYS.contains(key)) continue;
            // 每台一条的响度档案不按条计数，否则几百个电台会把文件名里的项数撑到失真
            if (isLoudnessProfileKey(key)) {
                hasLoudnessProfiles = true;
                continue;
            }
            count++;
        }
        return hasLoudnessProfiles ? count + 1 : count;
    }

    private static boolean isLoudnessProfileKey(String key) {
        return key.startsWith(LoudnessProfileStore.KEY_PREFIX)
                && key.length() > LoudnessProfileStore.KEY_PREFIX.length();
    }

    /**
     * 把全部应用设置导出为 JSON 写入 {@code out}。
     *
     * @return 实际导出的键数量
     */
    public static int export(Context context, OutputStream out) throws IOException {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        Map<String, ?> all = preferences.getAll();
        JSONObject settings = new JSONObject();
        int count = 0;
        boolean hasLoudnessProfiles = false;
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (EXCLUDED_KEYS.contains(key)) continue;
            final boolean loudnessProfile = isLoudnessProfileKey(key);
            Object value = entry.getValue();
            JSONObject item = new JSONObject();
            try {
                if (value instanceof Boolean) {
                    item.put("type", "boolean");
                    item.put("value", value);
                } else if (value instanceof Integer) {
                    item.put("type", "int");
                    item.put("value", value);
                } else if (value instanceof Long) {
                    item.put("type", "long");
                    item.put("value", value);
                } else if (value instanceof Float) {
                    item.put("type", "float");
                    item.put("value", value);
                } else if (value instanceof String) {
                    item.put("type", "string");
                    item.put("value", value);
                } else if (value instanceof Set) {
                    item.put("type", "stringset");
                    JSONArray array = new JSONArray();
                    for (Object element : (Set<?>) value) {
                        array.put(String.valueOf(element));
                    }
                    item.put("value", array);
                } else {
                    continue;
                }
                settings.put(key, item);
                // 响度档案按「一组」计数，避免几百条记录把项数撑大
                if (loudnessProfile) {
                    hasLoudnessProfiles = true;
                } else {
                    count++;
                }
            } catch (JSONException e) {
                // 单个键序列化失败不应中断整体导出
            }
        }
        if (hasLoudnessProfiles) {
            count++;
        }

        JSONObject root = new JSONObject();
        try {
            root.put("version", FORMAT_VERSION);
            root.put("exported_at", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()));
            root.put("settings", settings);
            // WebDAV 配置只携带服务器地址、目录与账号；密码由设备绑定的 Android Keystore 加密，
            // 换机后无法解密，因此不参与导出（导入时保留本机已有密码）。
            WebDavSettingsStore webDavStore = new WebDavSettingsStore(context.getApplicationContext());
            String webDavUrl = webDavStore.getSavedUrl();
            String webDavUsername = webDavStore.getSavedUsername();
            if (webDavUrl != null && webDavUsername != null) {
                JSONObject webDav = new JSONObject();
                webDav.put("url", webDavUrl);
                webDav.put("directory", webDavStore.getSavedDirectory());
                webDav.put("username", webDavUsername);
                root.put("webdav", webDav);
            }
        } catch (JSONException e) {
            throw new IOException("Unable to build settings JSON", e);
        }

        try {
            out.write(root.toString(2).getBytes(UTF8));
        } catch (JSONException e) {
            throw new IOException("Unable to serialize settings JSON", e);
        }
        out.flush();
        return count;
    }

    /**
     * 从 JSON 输入流导入设置并同步写回默认 SharedPreferences。
     *
     * @return 实际写回的键数量
     */
    public static int importFrom(Context context, InputStream in) throws IOException {
        JSONObject root;
        try {
            root = new JSONObject(readAll(in));
        } catch (JSONException e) {
            throw new IOException("Invalid settings file", e);
        }
        int version = root.optInt("version", -1);
        if (version != FORMAT_VERSION) {
            throw new IOException("Unsupported settings file version: " + version);
        }
        JSONObject settings = root.optJSONObject("settings");
        if (settings == null) {
            throw new IOException("Missing settings section");
        }

        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        SharedPreferences.Editor editor = preferences.edit();
        int count = 0;
        String historyJson = null;
        String statsJson = null;
        Map<String, String> loudnessProfiles = new LinkedHashMap<>();
        Iterator<String> keys = settings.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (EXCLUDED_KEYS.contains(key)) continue;
            JSONObject item = settings.optJSONObject(key);
            if (item == null) continue;
            // 播放历史不是普通设置项：导入时与本机历史合并，而不是整体替换
            if ("history".equals(key)) {
                if ("string".equals(item.optString("type", ""))) {
                    historyJson = item.optString("value", null);
                }
                continue;
            }
            // 收听统计也不是普通设置项：按来源桶合并（同一来源取较大值，幂等不累积），
            // 而不是整体替换。先校验后落盘：非法文件在此抛异常，任何设置都不会被写入
            if ("station_listen_stats".equals(key)) {
                if ("string".equals(item.optString("type", ""))) {
                    statsJson = item.optString("value", null);
                    if (statsJson != null && !statsJson.trim().isEmpty()) {
                        Context appContext = context.getApplicationContext();
                        if (appContext instanceof RadioDroidApp) {
                            try {
                                ((RadioDroidApp) appContext).getListenStatsManager().validateImported(statsJson);
                            } catch (IllegalArgumentException e) {
                                throw new IOException("Invalid listen stats data", e);
                            }
                        }
                    }
                }
                continue;
            }
            // 响度档案：不是普通设置项，校验后按更新时间合并（较新者胜），
            // 避免用旧备份把本机更新的测量值倒推回旧值
            if (isLoudnessProfileKey(key)) {
                if ("string".equals(item.optString("type", ""))) {
                    String value = item.optString("value", null);
                    if (value != null) {
                        loudnessProfiles.put(key, value);
                    }
                }
                continue;
            }
            String type = item.optString("type", "");
            try {
                switch (type) {
                    case "boolean":
                        editor.putBoolean(key, item.getBoolean("value"));
                        break;
                    case "int":
                        editor.putInt(key, item.getInt("value"));
                        break;
                    case "long":
                        editor.putLong(key, item.getLong("value"));
                        break;
                    case "float":
                        editor.putFloat(key, (float) item.getDouble("value"));
                        break;
                    case "string":
                        editor.putString(key, item.getString("value"));
                        break;
                    case "stringset": {
                        JSONArray array = item.optJSONArray("value");
                        Set<String> set = new HashSet<>();
                        if (array != null) {
                            for (int i = 0; i < array.length(); i++) {
                                set.add(array.getString(i));
                            }
                        }
                        editor.putStringSet(key, set);
                        break;
                    }
                    default:
                        continue;
                }
                count++;
            } catch (JSONException e) {
                // 跳过单个格式损坏的条目，尽量完成整体导入
            }
        }
        editor.commit();

        // 合并响度档案：同 uuid 取更新时间较新者，非法/过期记录直接丢弃；
        // mergeImported 内部用 commit 落盘，确保随后自动重启不会丢掉刚导入的数据
        if (!loudnessProfiles.isEmpty()
                && new LoudnessProfileStore(preferences).mergeImported(loudnessProfiles) > 0) {
            count++;
        }

        // 合并播放历史：本地记录优先保留，仅追加备份文件中本地没有的电台
        if (historyJson != null && !historyJson.trim().isEmpty()) {
            List<DataRadioStation> historyStations = DataRadioStation.DecodeJson(historyJson);
            if (historyStations != null && !historyStations.isEmpty()) {
                Context appContext = context.getApplicationContext();
                if (appContext instanceof RadioDroidApp
                        && ((RadioDroidApp) appContext).getHistoryManager().mergeMultiple(historyStations)) {
                    count++;
                }
            }
        }

        // 合并收听统计：按来源桶取较大值（validateImported 已在写盘前校验过，此处不会失败）
        if (statsJson != null && !statsJson.trim().isEmpty()) {
            Context appContext = context.getApplicationContext();
            if (appContext instanceof RadioDroidApp) {
                ((RadioDroidApp) appContext).getListenStatsManager().mergeImported(statsJson);
                count++;
            }
        }

        // 恢复 WebDAV 服务器地址、目录与账号；本机已有密码时保持不变，没有密码则需用户补填
        JSONObject webDav = root.optJSONObject("webdav");
        if (webDav != null) {
            String url = webDav.optString("url", "");
            String username = webDav.optString("username", "");
            if (!url.trim().isEmpty() && !username.trim().isEmpty()) {
                try {
                    new WebDavSettingsStore(context.getApplicationContext())
                            .saveConfigWithoutPassword(url, webDav.optString("directory", ""), username);
                } catch (IllegalArgumentException ignored) {
                    // 备份中的地址/目录无效时跳过，不影响其余设置导入
                }
            }
        }
        return count;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toString("UTF-8");
    }
}
package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import android.util.Log;

import net.programmierecke.radiodroid2.database.RadioStationRepository;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.regex.Pattern;

/**
 * 电台自定义备注的独立存储（Issue #54）。
 * 以 stationUuid -> 备注文本 的键值对保存在默认 SharedPreferences 的 station_notes 键下，
 * 不混入电台数据库（数据库恢复会整体替换）也不混入收藏 JSON，
 * 因此导入/导出与 WebDAV 备份都以独立文件 station_notes.json 进行。
 */
public class StationNoteManager {
    private static final String TAG = "StationNoteManager";
    private static final String PREF_KEY = "station_notes";
    /** 备注所属电台的身份信息（名称/流地址），用于 UUID 变化后按名称或流地址找回该电台。 */
    private static final String PREF_IDENTITIES_KEY = "station_note_identities";

    // 备注文件的格式版本：{"version":2,"notes":{"<uuid>":"<note>"},"identities":{"<uuid>":{"n":名称,"u":流地址}}}
    private static final int FORMAT_VERSION = 2;

    /** 防御性上限：单条备注最大字符数（编辑框实际限制 64，这里只防异常或恶意文件）。 */
    private static final int MAX_NOTE_LENGTH = 1000;
    /** 防御性上限：单次导入最大条目数。 */
    private static final int MAX_IMPORT_ENTRIES = 5000;
    /** 防御性上限：导入 JSON 最大字符数（约 2 MiB）。 */
    private static final int MAX_IMPORT_CHARS = 2 * 1024 * 1024;
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** 导入结果：分别记录实际写入与跳过的条数。 */
    public static final class ImportResult {
        public final int imported;
        public final int skipped;

        public ImportResult(int imported, int skipped) {
            this.imported = imported;
            this.skipped = skipped;
        }
    }

    private final Context context;
    private final JSONObject notes = new JSONObject();
    private final JSONObject identities = new JSONObject();

    public StationNoteManager(Context context) {
        this.context = context.getApplicationContext();
        load();
        loadIdentities();
    }

    /** 取指定电台的备注；无备注返回 null。 */
    public String getNote(String stationUuid) {
        if (stationUuid == null) return null;
        return notes.optString(stationUuid, null);
    }

    /** 保存备注；文本为空时视为删除该电台的备注。 */
    public void setNote(String stationUuid, String note) {
        if (stationUuid == null) return;
        try {
            if (note == null || note.trim().isEmpty()) {
                notes.remove(stationUuid);
            } else {
                notes.put(stationUuid, note.trim());
            }
        } catch (JSONException e) {
            Log.e(TAG, "setNote failed", e);
            return;
        }
        persist();
    }

    /**
     * 带电台对象的保存入口：同时记录该电台的名称与流地址。
     * UUID 变化后备注仍能凭这些信息找回对应电台，而不必依赖收藏/历史是否包含该台。
     */
    public void setNote(DataRadioStation station, String note) {
        if (station == null) return;
        setNote(station.StationUuid, note);
        if (note == null || note.trim().isEmpty()) {
            removeIdentity(station.StationUuid);
        } else {
            putIdentity(station.StationUuid, station.Name, station.StreamUrl);
        }
    }

    /** 为已有备注的电台补记身份信息（打开备注对话框、启动自愈时调用）。 */
    public void rememberStation(DataRadioStation station) {
        if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
            return;
        }
        // 只记录有备注的电台，避免无关电台占用存储
        if (!notes.has(station.StationUuid)) {
            return;
        }
        putIdentity(station.StationUuid, station.Name, station.StreamUrl);
    }

    /** 所有备注的电台 UUID（自愈时逐个检查是否有 UUID 变化）。 */
    public java.util.List<String> getNoteUuids() {
        java.util.List<String> result = new java.util.ArrayList<>();
        Iterator<String> keys = notes.keys();
        while (keys.hasNext()) {
            result.add(keys.next());
        }
        return result;
    }

    /** 取备注时记录的电台身份；没有记录返回 null。 */
    public DataRadioStation getIdentity(String stationUuid) {
        if (stationUuid == null) return null;
        JSONObject identity = identities.optJSONObject(stationUuid);
        if (identity == null) return null;
        String name = identity.optString("n", "");
        String url = identity.optString("u", "");
        if (name.isEmpty() && url.isEmpty()) return null;
        DataRadioStation station = new DataRadioStation();
        station.StationUuid = stationUuid;
        station.Name = name;
        station.StreamUrl = url;
        return station;
    }

    /** 是否没有任何备注。 */
    public boolean isEmpty() {
        return notes.length() == 0;
    }

    /**
     * 电台 UUID 变化（数据库重建）时把备注迁移到新 UUID。
     * 新 UUID 已有备注时保留新备注，避免覆盖用户最近编辑的内容。
     */
    public void migrateUuid(String oldUuid, String newUuid) {
        if (oldUuid == null || newUuid == null || oldUuid.equals(newUuid)) {
            return;
        }
        boolean changed = false;
        String note = notes.optString(oldUuid, null);
        if (note != null) {
            try {
                if (!notes.has(newUuid)) {
                    notes.put(newUuid, note);
                }
                notes.remove(oldUuid);
                changed = true;
            } catch (JSONException e) {
                Log.e(TAG, "migrateUuid failed", e);
                return;
            }
        }
        // 身份信息同步迁移，保证新 UUID 下的备注仍能在下次变化时被识别
        if (moveIdentity(oldUuid, newUuid)) {
            changed = true;
        }
        if (changed) {
            persist();
        }
    }

    /** 把身份记录从旧 UUID 移到新 UUID；新 UUID 已有记录时保留新记录。 */
    private boolean moveIdentity(String oldUuid, String newUuid) {
        JSONObject identity = identities.optJSONObject(oldUuid);
        if (identity == null) {
            return false;
        }
        try {
            if (!identities.has(newUuid)) {
                identities.put(newUuid, identity);
            }
            identities.remove(oldUuid);
            return true;
        } catch (JSONException e) {
            Log.e(TAG, "moveIdentity failed", e);
            return false;
        }
    }

    private void putIdentity(String uuid, String name, String url) {
        if (uuid == null || uuid.isEmpty()) return;
        String safeName = name != null ? name : "";
        String safeUrl = url != null ? url : "";
        if (safeName.isEmpty() && safeUrl.isEmpty()) return;
        try {
            JSONObject identity = new JSONObject();
            identity.put("n", safeName);
            identity.put("u", safeUrl);
            if (identity.toString().equals(identities.optString(uuid, ""))) {
                return;
            }
            identities.put(uuid, identity);
        } catch (JSONException e) {
            Log.e(TAG, "putIdentity failed", e);
            return;
        }
        persist();
    }

    private void removeIdentity(String uuid) {
        if (uuid == null || !identities.has(uuid)) return;
        identities.remove(uuid);
        persist();
    }

    /**
     * 返回备注文本包含 query（不区分大小写）的电台 uuid 列表（Issue #54 搜索联动）。
     * 仅遍历内存中的备注映射，供搜索流程在后台线程进一步查库补全结果。
     */
    public java.util.List<String> findUuidsByNoteQuery(String query) {
        java.util.List<String> result = new java.util.ArrayList<>();
        if (query == null || query.trim().isEmpty()) return result;
        String q = query.toLowerCase();
        Iterator<String> keys = notes.keys();
        while (keys.hasNext()) {
            String uuid = keys.next();
            String note = notes.optString(uuid, null);
            if (note != null && note.toLowerCase().contains(q)) {
                result.add(uuid);
            }
        }
        return result;
    }

    /** 备注条数。 */
    public int count() {
        return notes.length();
    }

    /**
     * 导出为独立文件的 JSON 内容：{"version":2,"notes":{uuid:note},"identities":{uuid:{n,u}}}。
     * identities 记录备注所属电台的名称与流地址，换机或 UUID 变化后仍能找回对应电台；
     * 旧版本导入端会忽略该字段。无备注时导出空对象（格式仍完整，导入端可识别）。
     */
    public String exportToJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", FORMAT_VERSION);
            root.put("notes", new JSONObject(notes.toString()));
            root.put("identities", new JSONObject(identities.toString()));
            return root.toString();
        } catch (JSONException e) {
            Log.e(TAG, "exportToJson failed", e);
            return "{\"version\":" + FORMAT_VERSION + ",\"notes\":{},\"identities\":{}}";
        }
    }

    /**
     * 从导出格式的 JSON 导入备注，覆盖合并：文件中已有的 uuid 覆盖本地，本地其余备注保留。
     *
     * <p>边界保护：只接受标准 UUID，跳过空备注与超长备注；文件过大或结构无效时整体拒绝，
     * 本地备注不受影响。</p>
     *
     * <p>UUID 变化处理：有身份信息时按名称/流地址解析到当前 UUID；有别名时按别名解析。
     * 仍无法匹配的条目保留原 UUID、照常写入，不再丢弃——待后续启动自愈（收藏/历史、
     * 收听统计、闹钟或备注身份信息找到对应电台）时再迁移，保证备份数据不丢失。</p>
     *
     * @return 实际写入与跳过的条数
     * @throws JSONException 文件格式无效或超出防御性上限
     */
    public ImportResult importFromJson(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("Empty notes file");
        }
        if (json.length() > MAX_IMPORT_CHARS) {
            throw new JSONException("Notes file too large");
        }
        JSONObject root = new JSONObject(json);
        JSONObject imported;
        if (root.has("notes")) {
            imported = root.optJSONObject("notes");
            if (imported == null) {
                throw new JSONException("Invalid notes section");
            }
        } else {
            // 兼容直接传 {uuid:note} 的裸对象；非 UUID 的元数据键会被 UUID 校验跳过
            imported = root;
        }
        if (imported.length() > MAX_IMPORT_ENTRIES) {
            throw new JSONException("Too many notes");
        }
        // 新格式附带的电台身份信息；旧格式没有该字段，按 null 处理
        JSONObject importedIdentities = root.optJSONObject("identities");

        // 本地数据库已有电台时才尝试解析到当前 UUID；库为空说明尚未同步，保留原键
        RadioStationRepository repository = null;
        boolean filterByDatabase = false;
        try {
            repository = RadioStationRepository.getInstance(context);
            filterByDatabase = repository.getStationCountSync() > 0;
        } catch (Exception e) {
            Log.w(TAG, "Station database unavailable, skip uuid resolving", e);
        }

        int importedCount = 0;
        int skippedCount = 0;
        Iterator<String> keys = imported.keys();
        while (keys.hasNext()) {
            String uuid = keys.next();
            String note = imported.optString(uuid, null);
            if (!isValidUuid(uuid) || note == null || note.trim().isEmpty()) {
                skippedCount++;
                continue;
            }
            note = note.trim();
            if (note.length() > MAX_NOTE_LENGTH) {
                skippedCount++;
                continue;
            }

            JSONObject identity = importedIdentities != null ? importedIdentities.optJSONObject(uuid) : null;
            String identityName = identity != null ? identity.optString("n", "") : "";
            String identityUrl = identity != null ? identity.optString("u", "") : "";

            String targetUuid = uuid;
            if (filterByDatabase && repository.getStationByUuid(uuid) == null) {
                targetUuid = resolveImportedUuid(repository, uuid, identityName, identityUrl);
            }
            try {
                if (!targetUuid.equals(uuid)) {
                    notes.remove(uuid);
                }
                notes.put(targetUuid, note);
                if (identity != null) {
                    if (!targetUuid.equals(uuid)) {
                        identities.remove(uuid);
                    }
                    putIdentity(targetUuid, identityName, identityUrl);
                }
                importedCount++;
            } catch (JSONException e) {
                Log.w(TAG, "importFromJson skip invalid entry", e);
                skippedCount++;
            }
        }
        if (importedCount > 0) persist();
        return new ImportResult(importedCount, skippedCount);
    }

    /**
     * 导入时把旧 UUID 解析到当前 UUID：别名表 → 备注携带的名称/流地址。
     * 都无法匹配时返回原 UUID，保留条目等待后续自愈，避免备份数据被丢弃。
     */
    private String resolveImportedUuid(RadioStationRepository repository, String uuid,
                                      String identityName, String identityUrl) {
        String resolvedUuid = StationUuidAliases.resolve(context, uuid);
        if (!resolvedUuid.equals(uuid) && repository.getStationByUuid(resolvedUuid) != null) {
            return resolvedUuid;
        }
        if (!identityName.isEmpty() || !identityUrl.isEmpty()) {
            DataRadioStation hint = new DataRadioStation();
            hint.StationUuid = uuid;
            hint.Name = identityName;
            hint.StreamUrl = identityUrl;
            DataRadioStation details = StationIdentityResolver.resolve(context, repository, hint);
            if (details != null && details.StationUuid != null && !details.StationUuid.isEmpty()) {
                return details.StationUuid;
            }
        }
        return uuid;
    }

    private static boolean isValidUuid(String uuid) {
        return uuid != null && UUID_PATTERN.matcher(uuid).matches();
    }

    private void load() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String str = prefs.getString(PREF_KEY, null);
        if (str == null) return;
        try {
            JSONObject stored = new JSONObject(str);
            // 兼容自身导出格式与裸对象两种存储形态
            JSONObject loaded = stored.optJSONObject("notes");
            if (loaded == null) loaded = stored;
            Iterator<String> keys = loaded.keys();
            while (keys.hasNext()) {
                String uuid = keys.next();
                String note = loaded.optString(uuid, null);
                if (uuid == null || uuid.isEmpty() || note == null || note.trim().isEmpty()) continue;
                notes.put(uuid, note.trim());
            }
        } catch (JSONException e) {
            Log.e(TAG, "load failed, notes reset", e);
        }
    }

    private void loadIdentities() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String str = prefs.getString(PREF_IDENTITIES_KEY, null);
        if (str == null) return;
        try {
            JSONObject stored = new JSONObject(str);
            Iterator<String> keys = stored.keys();
            while (keys.hasNext()) {
                String uuid = keys.next();
                JSONObject identity = stored.optJSONObject(uuid);
                if (identity == null) continue;
                identities.put(uuid, identity);
            }
        } catch (JSONException e) {
            Log.e(TAG, "loadIdentities failed, ignoring", e);
        }
    }

    private void persist() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit()
                .putString(PREF_KEY, notes.toString())
                .putString(PREF_IDENTITIES_KEY, identities.toString())
                .apply();
    }
}

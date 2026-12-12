package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.os.Build;
import android.util.Log;

import com.google.gson.Gson;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 电台累计收听时长管理器（Issue #58 用户反馈的第 3 点）。
 *
 * <p>数据按「来源桶」组织（v2 结构）：每台设备安装实例对应一个桶（随机 installId，
 * 只标识一次安装、不识别硬件），旧版本数据与旧格式备份文件统一归入固定 {@code legacy} 桶。
 * 本机播放只写本机桶；导入的数据只写各自的桶，永不并入本机桶。</p>
 *
 * <p>三条不可变式（保证重复导入 / 同秒导入 / 旧备份导入均幂等、不重复计时）：</p>
 * <ol>
 * <li>导入只按来源桶合并：同一来源桶内按电台取较大值，绝不把导入数据相加或并入本机桶；</li>
 * <li>桶不可变：不改写来源 ID、不物理合并、不做电台存在性过滤（展示层自行处理）；</li>
 * <li>合并判断不依赖时间戳、文件名或导入顺序，仅依赖同桶取 max 的幂等规则。</li>
 * </ol>
 *
 * <p>持久化在默认 SharedPreferences（键 station_listen_stats）中，随设置导出；
 * 导入经 {@link #mergeImported(String)} 统一入口（本地导入与 WebDAV 恢复共用），
 * 在锁内解析-合并-落盘，避免与播放结算并发写丢失数据。导入采用宽容解析：
 * 越界/超长条目单独跳过或截断，不会因为个别异常记录拒绝整个设置备份。</p>
 */
public class ListenStatsManager {

    private static final String TAG = "ListenStatsManager";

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

    /** Gson 序列化条目结构：uuid -&gt; {n:名称, i:图标地址, s:累计秒数}。 */
    private static class EntryData {
        String n;
        String i;
        long s;
    }

    /** Gson 序列化来源桶结构：{t:最后更新时间戳（仅展示用，不参与合并）, e:条目}。 */
    private static class BucketData {
        long t;
        HashMap<String, EntryData> e;
    }

    /** 内存中的来源桶。 */
    private static class Bucket {
        long updatedAt;
        final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    }

    private static final String PREF_KEY = "station_listen_stats";

    /**
     * 统计文件无法解析时的原始串备份键。主键会在下一次落盘时被覆盖，
     * 单独留一份才能让用户通过导出设置把损坏数据救出去。
     */
    private static final String PREF_KEY_CORRUPT_BACKUP = "station_listen_stats_corrupt";

    /** v2 结构版本号；解析到更高版本整体拒绝（文件来自更新版本的应用）。 */
    private static final int FORMAT_VERSION = 2;

    /** 固定 legacy 桶：v1 旧数据与旧格式备份统一归此桶，跨文件合并按 max 幂等。 */
    private static final String LEGACY_BUCKET_ID = "legacy";

    /** installId 文件 IO 失败时的兜底本机桶 ID（极端情形，正常不会用到）。 */
    private static final String FALLBACK_LOCAL_BUCKET_ID = "local";

    /**
     * 本机桶记录条数上限。统计数据自安装起累计且没有天然上限，UUID 变化或失效电台会让条目
     * 只增不减，进而放大每分钟全量序列化写盘、内存占用与设置备份体积。
     * 超过上限时淘汰累计收听最少的条目（正在播放的电台始终保留）。
     * 导入文件中超出上限的条目与桶按宽容策略忽略，不影响其余数据。
     */
    private static final int MAX_ENTRIES = 500;

    /** 导入 JSON 大小上限（约 4 MiB；20 桶 × 500 条约 1.2 MB，留余量）。 */
    private static final int MAX_IMPORT_CHARS = 4 * 1024 * 1024;

    /** 来源桶数量上限：导入时超出上限的桶忽略，避免异常文件撑大内存与备份。 */
    private static final int MAX_BUCKETS = 50;

    /** 单条记录名称/图标地址长度上限：超长内嵌 data URI 图标会撑大备份文件，统一截断。 */
    private static final int MAX_ENTRY_NAME_LENGTH = 500;
    private static final int MAX_ENTRY_ICON_LENGTH = 2000;

    /** 单条秒数合理上限（约 10 年连续收听），防御手改/恶意文件。 */
    private static final long MAX_ENTRY_SECONDS = 10L * 365 * 24 * 3600;

    /** 变更后延迟落盘时间：合并高频结算/暂停抖动产生的连续写入，减少磁盘 IO。 */
    private static final long PERSIST_DEBOUNCE_MS = 2000;

    /** 同步落盘的最长等待时间（服务销毁路径）；超时后写入仍在后台继续，不阻塞销毁。 */
    private static final long FLUSH_TIMEOUT_SECONDS = 2;

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final SharedPreferences prefs;
    private final Gson gson = new Gson();

    /** 本机桶 ID（随机 installId，存于 noBackupFilesDir，不随系统自动备份漂移）。 */
    private final String localBucketId;

    /** 互斥锁：播放结算、导入合并、UUID 迁移全部串行化，避免并发写丢数据。 */
    private final Object lock = new Object();

    /** 来源桶集合（保持插入顺序，展示时再按时长排序）。 */
    private final LinkedHashMap<String, Bucket> buckets = new LinkedHashMap<>();
    /** 亚秒余数缓存（仅本机桶）：累计毫秒不足 1 秒的部分，待下次结算凑满再落盘。 */
    private final HashMap<String, Long> pendingMillis = new HashMap<>();

    /**
     * 单线程落盘队列：所有写入都经由它串行执行，既保证后写的一定是更新的状态，
     * 也把 JSON 序列化从主线程/播放回调线程移到后台。
     */
    private final ScheduledThreadPoolExecutor persistExecutor = createPersistExecutor();

    /** 创建落盘线程：守护线程，且被取消的防抖任务立即出队，不在延迟队列里滞留到超时。 */
    private static ScheduledThreadPoolExecutor createPersistExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "listen-stats-persist");
            t.setDaemon(true);
            return t;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /** 尚未执行的防抖落盘任务（受 lock 保护）。 */
    private ScheduledFuture<?> pendingPersist;

    /** 每桶序列化缓存：只重写发生变化的桶，导入桶未变时不再重复序列化（受 lock 保护）。 */
    private final HashMap<String, String> bucketJsonCache = new HashMap<>();

    /** 是否已完成首次加载（懒加载，避免 Application 启动时在主线程解析统计文件；受 lock 保护）。 */
    private boolean loaded;

    /** 最近一次本管理器写入的 JSON；监听器据此忽略自身写入，避免无谓 reload 清掉亚秒余数。 */
    private volatile String lastWrittenJson;

    /**
     * @param context 用于读取/创建 installId 文件（Application 上下文）
     * @param prefs 默认 SharedPreferences（统计随设置导出）
     */
    public ListenStatsManager(Context context, SharedPreferences prefs) {
        this.prefs = prefs;
        this.localBucketId = loadOrCreateInstallId(context);
        prefs.registerOnSharedPreferenceChangeListener(new OnSharedPreferenceChangeListener() {
            @Override
            public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                // 兜底：若键被外部直接覆写（正常导入路径已走 mergeImported），重建内存缓存。
                // 自身写入通过 lastWrittenJson 识别并跳过，避免清掉亚秒余数。
                if (PREF_KEY.equals(key)) {
                    String written = lastWrittenJson;
                    String current = sharedPreferences.getString(PREF_KEY, null);
                    if (written == null || !written.equals(current)) {
                        reload();
                    }
                }
            }
        });
    }

    /** 本机桶 ID（供展示层判断）。 */
    public String getLocalBucketId() {
        return localBucketId;
    }

    /** 当前来源桶数量（本机桶恒为 1，其余来自导入；展示层据此决定是否显示范围切换）。 */
    public int getBucketCount() {
        synchronized (lock) {
            ensureLoadedLocked();
            return buckets.size();
        }
    }

    /** 累加收听毫秒数（播放服务在状态结算与周期落盘时调用）。只写本机桶。 */
    public void addMillis(String stationUuid, String stationName, String stationIconUrl, long millis) {
        if (stationUuid == null || stationUuid.isEmpty() || millis <= 0) {
            return;
        }
        synchronized (lock) {
            ensureLoadedLocked();
            boolean changed = false;
            Bucket local = getOrCreateBucket(localBucketId);
            Entry entry = local.entries.get(stationUuid);
            if (entry == null) {
                entry = new Entry(stationUuid,
                        clampText(stationName, MAX_ENTRY_NAME_LENGTH),
                        clampText(stationIconUrl, MAX_ENTRY_ICON_LENGTH),
                        0);
                local.entries.put(stationUuid, entry);
                changed = true;
            } else {
                // 名称/图标以最近一次播放为准，电台改名后统计列表同步更新
                String safeName = clampText(stationName, MAX_ENTRY_NAME_LENGTH);
                if (!safeName.isEmpty() && !safeName.equals(entry.stationName)) {
                    entry.stationName = safeName;
                    changed = true;
                }
                String safeIcon = clampText(stationIconUrl, MAX_ENTRY_ICON_LENGTH);
                if (!safeIcon.isEmpty() && !safeIcon.equals(entry.stationIconUrl)) {
                    entry.stationIconUrl = safeIcon;
                    changed = true;
                }
            }

            long pending = pendingMillis.containsKey(stationUuid) ? pendingMillis.get(stationUuid) : 0L;
            pending += millis;
            long seconds = pending / 1000;
            pendingMillis.put(stationUuid, pending % 1000);
            if (seconds > 0) {
                entry.seconds += seconds;
                local.updatedAt = System.currentTimeMillis();
                trimBucket(local, stationUuid);
                changed = true;
            }
            // 只有元数据变化（不足 1 秒）也要落盘，否则改名/换图标要等下次计时才生效
            if (changed) {
                invalidateBucketLocked(localBucketId);
                persistLocked();
            }
        }
    }

    /**
     * 指定电台的累计收听秒数（从未听过返回 0）。
     * 合计全部来源桶（含导入来源），与统计页默认口径一致。
     */
    public long getSeconds(String stationUuid) {
        if (stationUuid == null) {
            return 0;
        }
        synchronized (lock) {
            ensureLoadedLocked();
            long total = 0;
            for (Bucket bucket : buckets.values()) {
                Entry entry = bucket.entries.get(stationUuid);
                if (entry != null) {
                    total += entry.seconds;
                }
            }
            return total;
        }
    }

    /**
     * 电台 UUID 变化（数据库重建）时把累计时长迁移到新 UUID。
     * 只迁移本机桶：导入桶保持原始 UUID 不改写（改写会破坏幂等——旧文件重导会把旧 UUID 加回来）。
     */
    public void migrateUuid(String oldUuid, String newUuid) {
        if (oldUuid == null || newUuid == null || oldUuid.equals(newUuid)) {
            return;
        }
        synchronized (lock) {
            ensureLoadedLocked();
            Bucket local = buckets.get(localBucketId);
            if (local == null) {
                return;
            }
            Entry oldEntry = local.entries.get(oldUuid);
            if (oldEntry == null) {
                return;
            }
            Entry newEntry = local.entries.get(newUuid);
            if (newEntry == null) {
                local.entries.put(newUuid, new Entry(newUuid, oldEntry.stationName, oldEntry.stationIconUrl, oldEntry.seconds));
            } else {
                newEntry.seconds += oldEntry.seconds;
                if (newEntry.stationName == null || newEntry.stationName.isEmpty()) {
                    newEntry.stationName = oldEntry.stationName;
                }
                if (newEntry.stationIconUrl == null || newEntry.stationIconUrl.isEmpty()) {
                    newEntry.stationIconUrl = oldEntry.stationIconUrl;
                }
            }
            local.entries.remove(oldUuid);

            Long pending = pendingMillis.remove(oldUuid);
            if (pending != null) {
                Long newPending = pendingMillis.get(newUuid);
                pendingMillis.put(newUuid, (newPending != null ? newPending : 0L) + pending);
            }
            local.updatedAt = System.currentTimeMillis();
            invalidateBucketLocked(localBucketId);
            persistNowLocked(); // UUID 迁移属于不可逆变更，尽快落盘
        }
    }

    /** 听过的电台列表（未听过的电台不列入），按累计时长从多到少排序。合计全部来源桶。 */
    public List<Entry> getEntriesSortedByTime() {
        return buildMergedView(false);
    }

    /** 仅本机桶的列表（统计页「仅本机」筛选）。 */
    public List<Entry> getLocalEntriesSortedByTime() {
        return buildMergedView(true);
    }

    /**
     * 构建展示视图。localOnly=false 时同一电台跨桶秒数求和，
     * 名称/图标取秒数最大的条目（确定性规则，不随导入顺序抖动）。
     */
    private List<Entry> buildMergedView(boolean localOnly) {
        LinkedHashMap<String, Entry> merged = new LinkedHashMap<>();
        HashMap<String, Long> maxSeconds = new HashMap<>();
        synchronized (lock) {
            ensureLoadedLocked();
            for (Map.Entry<String, Bucket> bucketIt : buckets.entrySet()) {
                if (localOnly && !localBucketId.equals(bucketIt.getKey())) {
                    continue;
                }
                for (Entry entry : bucketIt.getValue().entries.values()) {
                    if (entry.seconds <= 0) {
                        continue;
                    }
                    Entry m = merged.get(entry.stationUuid);
                    if (m == null) {
                        merged.put(entry.stationUuid,
                                new Entry(entry.stationUuid, entry.stationName, entry.stationIconUrl, entry.seconds));
                        maxSeconds.put(entry.stationUuid, entry.seconds);
                    } else {
                        m.seconds += entry.seconds;
                        Long max = maxSeconds.get(entry.stationUuid);
                        if (entry.seconds > max) {
                            maxSeconds.put(entry.stationUuid, entry.seconds);
                            if (!entry.stationName.isEmpty()) {
                                m.stationName = entry.stationName;
                            }
                            if (!entry.stationIconUrl.isEmpty()) {
                                m.stationIconUrl = entry.stationIconUrl;
                            }
                        }
                    }
                }
            }
        }
        List<Entry> list = new ArrayList<>(merged.values());
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.seconds, a.seconds);
            }
        });
        return list;
    }

    /**
     * 设置导入 / WebDAV 恢复的统一合并入口。
     *
     * <p>支持 v2 分桶结构（{@code {"v":2,"devices":{...}}}）与 v1 旧格式（flat uuid -&gt; 条目，
     * 整体归入固定 {@code legacy} 桶）。合并规则：同一来源桶内按电台取较大值（幂等：
     * 同一文件重复导入、旧备份导入、同一秒重复导入均不累积、不回退）；不同来源桶各自保留。</p>
     *
     * <p>宽容解析：单条统计异常（秒数越界、文本超长、桶结构损坏）只跳过或截断该条，
     * 结构完全无法解析时忽略统计部分并记录日志——统计问题不再阻断其余设置导入。</p>
     */
    public void mergeImported(String json) {
        if (json == null || json.trim().isEmpty()) {
            return;
        }
        if (json.length() > MAX_IMPORT_CHARS) {
            Log.w(TAG, "Imported stats too large, ignored");
            return;
        }
        HashMap<String, Bucket> imported;
        try {
            imported = parseBuckets(json);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "Imported stats unreadable, ignored", e);
            return;
        }
        synchronized (lock) {
            ensureLoadedLocked();
            for (Map.Entry<String, Bucket> it : imported.entrySet()) {
                Bucket target = buckets.get(it.getKey());
                if (target == null) {
                    buckets.put(it.getKey(), it.getValue());
                    continue;
                }
                for (Entry e : it.getValue().entries.values()) {
                    Entry existing = target.entries.get(e.stationUuid);
                    if (existing == null) {
                        target.entries.put(e.stationUuid, e);
                    } else if (e.seconds > existing.seconds) {
                        existing.seconds = e.seconds;
                        if (!e.stationName.isEmpty()) {
                            existing.stationName = e.stationName;
                        }
                        if (!e.stationIconUrl.isEmpty()) {
                            existing.stationIconUrl = e.stationIconUrl;
                        }
                    } else if (e.seconds == existing.seconds) {
                        // 秒数相等：取导入值刷新名称/图标元数据
                        if (!e.stationName.isEmpty()) {
                            existing.stationName = e.stationName;
                        }
                        if (!e.stationIconUrl.isEmpty()) {
                            existing.stationIconUrl = e.stationIconUrl;
                        }
                    }
                }
                invalidateBucketLocked(it.getKey());
            }
            // 合并后所有桶都要回到条数上限内：同一来源桶多次导入不同文件时，
            // 单文件校验拦不住累计超过 MAX_ENTRIES 的情况。
            for (Map.Entry<String, Bucket> it : buckets.entrySet()) {
                int sizeBefore = it.getValue().entries.size();
                trimBucket(it.getValue(), null);
                if (it.getValue().entries.size() != sizeBefore) {
                    invalidateBucketLocked(it.getKey());
                }
            }
            persistNowLocked(); // 导入属于用户显式操作，尽快落盘
        }
    }

    /**
     * 解析统计 JSON 为来源桶集合（启动加载与导入共用）。
     *
     * <p>宽容解析：结构可读的前提下逐桶/逐条跳过异常数据，绝不因单条坏数据拒绝整份文件；
     * 超长名称与图标地址截断到防御上限。</p>
     *
     * @throws IllegalArgumentException JSON 完全无法解析时抛出
     */
    private HashMap<String, Bucket> parseBuckets(String json) throws IllegalArgumentException {
        HashMap<String, Bucket> result = new LinkedHashMap<>();
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid stats JSON", e);
        }
        if (root.has("devices")) {
            int v = root.optInt("v", 0);
            if (v != FORMAT_VERSION) {
                Log.w(TAG, "Unsupported stats version: " + v + ", ignored");
                return result;
            }
            JSONObject devices = root.optJSONObject("devices");
            if (devices != null) {
                parseBucketMap(devices, result);
            }
        } else if (looksLikeBucketMap(root)) {
            // 兼容「无外壳分桶」：v1.15 写侧漏了 v/devices 包装，直接序列化了桶映射。
            // 这类数据仍在用户设备与旧备份文件里，必须按桶而非按条目解读才能救回。
            parseBucketMap(root, result);
        } else {
            // v1 旧格式：root 本身即 uuid -> 条目的扁平映射，统一归入 legacy 桶。
            // 固定桶 ID 保证同一旧文件（或其变体）重复导入按 max 幂等，跨旧文件不重复计数。
            Bucket legacy = new Bucket();
            Iterator<String> uuids = root.keys();
            while (uuids.hasNext()) {
                String uuid = uuids.next();
                JSONObject d = root.optJSONObject(uuid);
                if (d == null) continue;
                Entry entry = parseEntry(uuid, d);
                if (entry != null) {
                    legacy.entries.put(uuid, entry);
                }
            }
            if (!legacy.entries.isEmpty()) {
                result.put(LEGACY_BUCKET_ID, legacy);
            }
        }
        return result;
    }

    /** 解析 {@code {bucketId: {t,e}}} 结构；异常桶/条目逐条跳过，桶数与单桶条数受防御上限约束。 */
    private void parseBucketMap(JSONObject devices, HashMap<String, Bucket> result) {
        Iterator<String> ids = devices.keys();
        while (ids.hasNext()) {
            if (result.size() >= MAX_BUCKETS) {
                Log.w(TAG, "Too many source buckets, rest ignored");
                break;
            }
            String id = ids.next();
            if (!isValidBucketId(id)) {
                continue;
            }
            JSONObject bucketJson = devices.optJSONObject(id);
            if (bucketJson == null) {
                continue;
            }
            JSONObject entriesJson = bucketJson.optJSONObject("e");
            if (entriesJson == null) {
                continue;
            }
            Bucket bucket = new Bucket();
            bucket.updatedAt = bucketJson.optLong("t", 0);
            Iterator<String> uuids = entriesJson.keys();
            while (uuids.hasNext() && bucket.entries.size() < MAX_ENTRIES) {
                String uuid = uuids.next();
                JSONObject d = entriesJson.optJSONObject(uuid);
                if (d == null) {
                    continue;
                }
                Entry entry = parseEntry(uuid, d);
                if (entry != null) {
                    bucket.entries.put(uuid, entry);
                }
            }
            if (!bucket.entries.isEmpty()) {
                result.put(id, bucket);
            }
        }
    }

    /**
     * 解析单条统计：秒数缺失、为 0 或越界时返回 null（逐条跳过）；
     * 名称与图标地址超长时截断到防御上限。
     */
    private static Entry parseEntry(String uuid, JSONObject d) {
        long s = d.optLong("s", -1);
        if (s <= 0 || s > MAX_ENTRY_SECONDS) {
            return null;
        }
        String n = clampText(d.optString("n", ""), MAX_ENTRY_NAME_LENGTH);
        String i = clampText(d.optString("i", ""), MAX_ENTRY_ICON_LENGTH);
        return new Entry(uuid, n, i, s);
    }

    /** 按防御上限截断文本，避免超长内嵌图标等异常数据撑大备份文件。 */
    private static String clampText(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }

    /**
     * 判断无 {@code devices} 外壳的 JSON 是否其实是分桶结构。
     * 分桶的桶值形如 {@code {t,e}}（e 为对象），v1 旧格式的条目形如 {@code {n,i,s}}，据此区分。
     */
    private static boolean looksLikeBucketMap(JSONObject root) {
        Iterator<String> keys = root.keys();
        if (!keys.hasNext()) {
            return false;
        }
        JSONObject first = root.optJSONObject(keys.next());
        return first != null && first.optJSONObject("e") != null;
    }

    /** 来源桶 ID 合法性：标准 UUID，或固定的 legacy / 兜底 local 桶。 */
    private static boolean isValidBucketId(String id) {
        if (id == null || id.isEmpty() || id.length() > 64) {
            return false;
        }
        return LEGACY_BUCKET_ID.equals(id)
                || FALLBACK_LOCAL_BUCKET_ID.equals(id)
                || UUID_PATTERN.matcher(id).matches();
    }

    private Bucket getOrCreateBucket(String id) {
        Bucket bucket = buckets.get(id);
        if (bucket == null) {
            bucket = new Bucket();
            buckets.put(id, bucket);
        }
        return bucket;
    }

    /** 单桶条数裁剪：超过上限时淘汰累计收听最少的条目（keepUuid 始终保留，可为 null）。 */
    private void trimBucket(Bucket bucket, String keepUuid) {
        while (bucket.entries.size() > MAX_ENTRIES) {
            String victimUuid = null;
            long victimSeconds = Long.MAX_VALUE;
            for (Entry entry : bucket.entries.values()) {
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
            bucket.entries.remove(victimUuid);
            pendingMillis.remove(victimUuid);
        }
    }

    /**
     * 标记有变更并安排防抖落盘（调用方必须已持有 lock）。
     * 高频结算/暂停抖动产生的连续写入会被合并成一次，减少磁盘 IO。
     */
    private void persistLocked() {
        schedulePersistLocked(PERSIST_DEBOUNCE_MS);
    }

    /** 立即安排落盘（导入、UUID 迁移等需要尽快持久化的变更；调用方必须已持有 lock）。 */
    private void persistNowLocked() {
        schedulePersistLocked(0);
    }

    private void schedulePersistLocked(long delayMs) {
        if (pendingPersist != null) {
            if (delayMs > 0) {
                return; // 已有待写任务，合并到同一次
            }
            pendingPersist.cancel(false);
        }
        pendingPersist = persistExecutor.schedule(this::writePending, delayMs, TimeUnit.MILLISECONDS);
    }

    /** 落盘任务：在单线程 executor 上序列化并写入 SharedPreferences。 */
    private void writePending() {
        synchronized (lock) {
            pendingPersist = null;
            String json = serializeLocked();
            lastWrittenJson = json;
            // apply 放在锁内：避免与 reload（外部覆写后的重建）交错，
            // 保证落盘内容总是「当前内存状态」，不会用旧快照覆盖新数据。
            prefs.edit().putString(PREF_KEY, json).apply();
        }
    }

    /**
     * 同步落盘（服务销毁等最终结算路径使用）。
     * apply() 只把写入排入磁盘队列，进程紧接着被回收时可能丢失最后一次结算；
     * 这里用 commit() 确保当前内存状态已经写到磁盘。
     */
    public void flushToDisk() {
        synchronized (lock) {
            ensureLoadedLocked();
            if (pendingPersist != null) {
                pendingPersist.cancel(false);
                pendingPersist = null;
            }
        }
        try {
            // 经由同一单线程队列执行，排在所有在途写入之后，保证最后一次写入是最新状态
            persistExecutor.submit(() -> {
                synchronized (lock) {
                    String json = serializeLocked();
                    lastWrittenJson = json;
                    prefs.edit().putString(PREF_KEY, json).commit();
                }
            }).get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "Synchronous stats flush failed", e);
        }
    }

    /** 桶内容变化后丢弃其序列化缓存，下次落盘只重写该桶（调用方必须已持有 lock）。 */
    private void invalidateBucketLocked(String bucketId) {
        bucketJsonCache.remove(bucketId);
    }

    /**
     * 序列化当前内存状态为 v2 文件内容（调用方必须已持有 lock）。
     * 必须带 {@code {"v":2,"devices":{...}}} 外壳：读侧按此识别版本与结构；
     * 未变化的桶直接复用缓存串，避免每次落盘都重新 Gson 序列化所有来源桶。
     */
    private String serializeLocked() {
        StringBuilder sb = new StringBuilder(64 + buckets.size() * 64);
        sb.append("{\"v\":").append(FORMAT_VERSION).append(",\"devices\":{");
        boolean first = true;
        for (Map.Entry<String, Bucket> it : buckets.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(gson.toJson(it.getKey())).append(':').append(bucketJsonLocked(it.getKey(), it.getValue()));
        }
        sb.append("}}");
        return sb.toString();
    }

    /** 单个桶的序列化串（命中缓存直接复用；调用方必须已持有 lock）。 */
    private String bucketJsonLocked(String bucketId, Bucket bucket) {
        String cached = bucketJsonCache.get(bucketId);
        if (cached != null) {
            return cached;
        }
        BucketData bd = new BucketData();
        bd.t = bucket.updatedAt;
        bd.e = new HashMap<>();
        for (Entry entry : bucket.entries.values()) {
            EntryData d = new EntryData();
            d.n = entry.stationName;
            d.i = entry.stationIconUrl;
            d.s = entry.seconds;
            bd.e.put(entry.stationUuid, d);
        }
        String json = gson.toJson(bd);
        bucketJsonCache.put(bucketId, json);
        return json;
    }

    /** 懒加载：首次访问时才解析统计文件，避免 Application 启动时在主线程做 IO/解析。 */
    private void ensureLoadedLocked() {
        if (!loaded) {
            reloadLocked();
        }
    }

    private void reload() {
        synchronized (lock) {
            reloadLocked();
        }
    }

    /**
     * 加载统计文件：v2 直接载入；无外壳分桶与 v1 旧格式归入/迁移后落盘。
     * <p>加载与导入共用宽容解析：单条数据异常只跳过该条并重写干净文件，绝不因一条坏数据清空整库。</p>
     */
    private void reloadLocked() {
        loaded = true;
        // 外部覆写触发的重建：丢弃尚未执行的旧快照写入，避免覆盖新数据
        if (pendingPersist != null) {
            pendingPersist.cancel(false);
            pendingPersist = null;
        }
        bucketJsonCache.clear();
        boolean needsRewrite = false;
        buckets.clear();
        pendingMillis.clear();
        String json = prefs.getString(PREF_KEY, null);
        if (json != null && !json.isEmpty()) {
            // 无外壳分桶与 v1 旧格式都需要重写成标准 v2
            needsRewrite = !json.contains("\"devices\"");
            try {
                HashMap<String, Bucket> loadedBuckets = parseBuckets(json);
                buckets.putAll(loadedBuckets);
            } catch (Exception ex) {
                // 连 JSON 结构都读不出（截断/非法字符）：主键保持原值不删除，
                // 并把原始串另存一份——后续任意一次落盘都会覆盖主键，
                // 只有独立备份才能让用户通过「导出设置」把这串原始数据救出去。
                Log.w(TAG, "Unreadable stats data, backing up raw value", ex);
                prefs.edit().putString(PREF_KEY_CORRUPT_BACKUP, json).apply();
            }
        }
        // 本机桶超限裁剪（旧版本数据可能已超限）
        Bucket local = buckets.get(localBucketId);
        int sizeBefore = local != null ? local.entries.size() : 0;
        if (local != null) {
            trimBucket(local, null);
        }
        if ((needsRewrite && !buckets.isEmpty())
                || (local != null && local.entries.size() != sizeBefore)) {
            persistNowLocked();
        }
    }

    /**
     * 读取或创建 installId：随机 UUID，仅标识一次安装实例（升级保留、卸载重装重新生成）。
     * API 21+ 存于 noBackupFilesDir，避免系统自动备份把同一 ID 恢复到另一台设备造成同桶双写。
     */
    private static String loadOrCreateInstallId(Context context) {
        File dir;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            dir = context.getNoBackupFilesDir();
        } else {
            dir = context.getFilesDir();
        }
        if (dir == null) {
            dir = context.getFilesDir();
        }
        File file = new File(dir, "listen_stats_install_id");
        try {
            if (file.isFile() && file.length() > 0 && file.length() < 256) {
                String existing = readText(file).trim();
                if (UUID_PATTERN.matcher(existing).matches()) {
                    return existing;
                }
            }
            String id = UUID.randomUUID().toString();
            writeText(file, id);
            return id;
        } catch (Exception e) {
            // 文件 IO 异常的极端兜底：退回固定本机桶（同桶内加法累计仍正确，
            // 仅与导入桶 max 合并时可能低估，不会崩溃或重复计数）
            Log.w(TAG, "installId unavailable, using fallback bucket", e);
            return FALLBACK_LOCAL_BUCKET_ID;
        }
    }

    private static String readText(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), UTF8);
        } finally {
            in.close();
        }
    }

    private static void writeText(File file, String text) throws IOException {
        // 先写临时文件再原子重命名，避免中途被杀留下半截 ID
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(text.getBytes(UTF8));
            out.flush();
        } finally {
            out.close();
        }
        if (!tmp.renameTo(file)) {
            FileOutputStream direct = new FileOutputStream(file);
            try {
                direct.write(text.getBytes(UTF8));
            } finally {
                direct.close();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}

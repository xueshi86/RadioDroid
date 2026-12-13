package net.programmierecke.radiodroid2.database;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.StatFs;
import android.util.Log;
import java.io.File;

import androidx.lifecycle.LiveData;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.room.Room;
import androidx.sqlite.db.SupportSQLiteDatabase;

import androidx.preference.PreferenceManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioBrowserServerManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.utils.CompatUtils;
import net.programmierecke.radiodroid2.service.DatabaseUpdateWorker;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;

public class RadioStationRepository {
    private static final String TAG = "RadioStationRepository";
    
    private RadioStationDao radioStationDao;
    private RadioStationDao tempRadioStationDao; // 临时数据库的DAO
    private RadioDroidDatabase tempDatabase;
    private UpdateTimestampDao updateTimestampDao;
    private Context context;
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    
    /**
     * 搜索结果 LRU 缓存（容量 32，按访问序淘汰）。
     * 同一查询重复请求时复用同一个 LiveData：Room 生成的 LiveData 自带结果缓存，
     * 仅在对应数据表失效（数据更新）时才重查数据库，从而避免逐键输入或重复请求时反复全表扫描。
     */
    private final Map<String, LiveData<List<DataRadioStation>>> searchResultCache = Collections.synchronizedMap(
            new LinkedHashMap<String, LiveData<List<DataRadioStation>>>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, LiveData<List<DataRadioStation>>> eldest) {
                    return size() > 32;
                }
            });
    
    // 静态锁对象，确保同步方法不会被多个线程同时调用
    private static final Object sSyncLock = new Object();
    
    // 单例模式
    private static volatile RadioStationRepository INSTANCE;
    
    public static RadioStationRepository getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (RadioStationRepository.class) {
                if (INSTANCE == null) {
                    RadioDroidDatabase db = RadioDroidDatabase.getDatabase(context);
                    INSTANCE = new RadioStationRepository(db.radioStationDao(), context);
                }
            }
        }
        return INSTANCE;
    }
    
    private RadioStationRepository(RadioStationDao radioStationDao, Context context) {
        this.radioStationDao = radioStationDao;
        // 创建临时数据库的实例
        tempDatabase = Room.databaseBuilder(context.getApplicationContext(),
                RadioDroidDatabase.class, "radio_droid_database_temp")
                .addMigrations(RadioDroidDatabase.MIGRATION_3_4, RadioDroidDatabase.MIGRATION_4_5, RadioDroidDatabase.MIGRATION_5_6, RadioDroidDatabase.MIGRATION_5_14, RadioDroidDatabase.MIGRATION_6_14)
                .fallbackToDestructiveMigration()
                .build();
        this.tempRadioStationDao = tempDatabase.radioStationDao();
        // 获取UpdateTimestampDao
        RadioDroidDatabase db = RadioDroidDatabase.getDatabase(context);
        this.updateTimestampDao = db.updateTimestampDao();
        this.context = context;
    }
    
    // 从网络获取并存储所有电台数据
    public void syncAllStationsFromNetwork(Context context, SyncCallback callback) {
        executor.execute(() -> {
            syncAllStationsFromNetworkInternal(context, callback);
        });
    }

    /**
     * 播放点击上报成功后本地 clickcount+1（单线程 executor，不阻塞 UI）。
     */
    public void incrementStationClickCount(final String uuid) {
        if (uuid == null || uuid.isEmpty()) {
            return;
        }
        final java.text.SimpleDateFormat sdf =
                new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
        sdf.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        final String now = sdf.format(new java.util.Date());
        executor.execute(() -> {
            try {
                radioStationDao.incrementClickCount(uuid, now);
            } catch (Exception e) {
                Log.e(TAG, "incrementClickCount failed for " + uuid + ": " + e.getMessage());
            }
        });
    }

    // ==================== 增量数据库更新（lastchange 端点） ====================

    private static final String PREF_INC_LASTCHANGE_TIME = "incremental_lastchange_time";
    private static final int INCREMENTAL_PAGE_SIZE = 1000;
    /**
     * 兜底看门狗：单次增量同步总时限。注意水位只能在整轮成功后推进（降序变更日志中
     * 中途推进会让未处理的更旧分页被 `<=` 水位判断跳过，造成数据丢失），
     * 因此中断/超时后下一轮必须从头重放，总时限必须足够宽裕让一轮完整放完。
     * 正常终止由「空页 / 短页 / 命中水位」保证，此看门狗仅防御网络极端恶化等异常。
     */
    private static final long INCREMENTAL_TIMEOUT_MS = 10 * 60_000L;
    /** 分页数上限：防御服务端忽略 offset 参数导致同一页被无限重复拉取的死循环 */
    private static final int INCREMENTAL_MAX_PAGES = 600;

    /**
     * 重置增量水位：全量更新、数据库导入、WebDAV 数据库恢复等"整库替换"完成后必须调用。
     * 替换后的本地库已是某个时刻的完整快照，旧水位（上次增量同步到的变更时间）不再代表
     * 本地数据状态——若继续沿用，增量会把水位以来的全部变更重放一遍（表现为把整个库
     * 几乎重更一遍）；若替换用的快照比水位旧，还会静默漏掉水位与快照之间的变更。
     * 清除后下一次增量以本地库最大 lastchangetime 重新锚定。
     */
    public void resetIncrementalWatermark(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .edit().remove(PREF_INC_LASTCHANGE_TIME).apply();
        Log.d(TAG, "Incremental watermark reset (database wholesale replaced)");
    }

    /**
     * 增量同步：官方服务器实测（v0.7.45）忽略 lastchangeuuid 游标参数，
     * lastchange 端点行为等价于 order=changetimestamp&reverse=true 的降序变更日志。
     * 因此实现为「时间水位 + offset 分页」：
     *   - 每次从 offset=0 起分页拉取最近变更（降序，最新在前），
     *   - 遇到 lastchangetime <= 本地水位（上次同步到的最新变更时间）即停止，
     *   - 新数据主库直写 REPLACE（uuid 主键幂等覆盖），全部落库后重建 FTS 索引。
     * 断点续传：水位为时间字符串持久化，中断重跑自动跳过已处理数据。
     */
    public void syncIncrementalStations(Context context, SyncCallback callback) {
        executor.execute(() -> syncIncrementalStationsInternal(context, callback));
    }

    /**
     * 增量同步（阻塞版）：供 Worker 在后台线程直接调用，
     * 使 doWork 能等待真实结果并正确返回 success/failure。
     * 注意：不得在主线程调用。
     */
    public void syncIncrementalStationsBlocking(Context context, SyncCallback callback) {
        syncIncrementalStationsInternal(context, callback);
    }

    private void syncIncrementalStationsInternal(Context context, SyncCallback callback) {
        synchronized (sSyncLock) {
            try {
                Log.d(TAG, "Incremental sync: acquired sync lock");
                if (!isNetworkAvailable(context)) {
                    callback.onError(context.getString(R.string.error_network_unavailable));
                    throw new RuntimeException(context.getString(R.string.error_network_unavailable));
                }

                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                String watermarkTime = prefs.getString(PREF_INC_LASTCHANGE_TIME, null);

                // 防御：本地库为空但水位残留（如数据库被重置/破坏性迁移后 prefs 未清）。
                // 若继续增量，只会写回"自水位以来的变更"，用户得到一个几乎为空却显示
                // "已更新"的假数据库 —— 必须清除水位并要求先全量更新
                if (watermarkTime != null && !watermarkTime.isEmpty()
                        && radioStationDao.getCount() == 0) {
                    Log.w(TAG, "Incremental: local DB is empty but watermark exists, requiring full update");
                    prefs.edit().remove(PREF_INC_LASTCHANGE_TIME).apply();
                    callback.onError(context.getString(R.string.error_inc_update_need_full));
                    throw new RuntimeException(context.getString(R.string.error_inc_update_need_full));
                }

                // 冷启动：无水位时以本地库最大 lastchangetime 为锚点
                //（本地库反映上次全量同步时的服务器状态，格式 YYYY-MM-DD HH:mm:ss 定宽可直接比较）
                if (watermarkTime == null || watermarkTime.isEmpty()) {
                    watermarkTime = radioStationDao.getMaxLastChangeTime();
                    if (watermarkTime == null || watermarkTime.isEmpty()) {
                        callback.onError(context.getString(R.string.error_inc_update_need_full));
                        throw new RuntimeException(context.getString(R.string.error_inc_update_need_full));
                    }
                    Log.d(TAG, "Incremental cold start, watermark = " + watermarkTime);
                }

                int total = 0;
                int offset = 0;
                int pageCount = 0;
                boolean done = false;
                long startedAt = System.currentTimeMillis();
                String prevPageFirstTime = null; // 上一页首条时间，用于检测 offset 未前进
                String newWatermark = null; // 本轮处理到的最大变更时间（降序下即首条新数据的时间）
                while (!done && !Thread.currentThread().isInterrupted()) {
                    // 兜底看门狗 + 分页上限：防止服务端异常（如忽略 offset）导致死循环挂死 UI
                    if (System.currentTimeMillis() - startedAt > INCREMENTAL_TIMEOUT_MS) {
                        callback.onError(context.getString(R.string.error_sync_timeout));
                        throw new RuntimeException(context.getString(R.string.error_sync_timeout));
                    }
                    if (pageCount >= INCREMENTAL_MAX_PAGES) {
                        String err = context.getString(R.string.error_inc_update_too_large);
                        callback.onError(err);
                        throw new RuntimeException(err);
                    }
                    pageCount++;
                    // 官方服务器忽略 lastchangeuuid，仅 offset/limit 生效；
                    // 显式按变更时间降序（lastchange 端点的固定行为）
                    String path = "json/stations/lastchange?offset=" + offset
                            + "&limit=" + INCREMENTAL_PAGE_SIZE;
                    Log.d(TAG, "Incremental sync: fetching offset=" + offset);
                    String result = RadioBrowserServerManager.downloadWithFailover(context, path, true);
                    if (result == null) {
                        callback.onError(context.getString(R.string.error_sync_failed));
                        throw new RuntimeException(context.getString(R.string.error_sync_failed));
                    }

                    List<DataRadioStation> stations = DataRadioStation.DecodeJson(result);
                    if (stations == null || stations.isEmpty()) {
                        done = true;
                        break;
                    }

                    // 防死循环：降序日志下本页首条时间不得晚于上一页首条时间，
                    // 否则说明服务端未按 offset 前进（同一页被重复返回）
                    String pageFirstTime = stations.get(0).LastChangeTime;
                    if (pageFirstTime != null && !pageFirstTime.isEmpty()
                            && prevPageFirstTime != null
                            && pageFirstTime.compareTo(prevPageFirstTime) > 0) {
                        Log.e(TAG, "Incremental sync: server did not advance offset (first="
                                + pageFirstTime + " prev=" + prevPageFirstTime + "), aborting");
                        String err = context.getString(R.string.error_inc_update_aborted);
                        callback.onError(err);
                        throw new RuntimeException(err);
                    }
                    if (pageFirstTime != null && !pageFirstTime.isEmpty()) {
                        prevPageFirstTime = pageFirstTime;
                    }

                    // 过滤出水位之后的变更；遇 <= 水位即已到达已处理区（降序），停止
                    List<DataRadioStation> fresh = new ArrayList<>(stations.size());
                    for (DataRadioStation s : stations) {
                        if (s == null || s.StationUuid == null || s.StationUuid.isEmpty()) {
                            continue;
                        }
                        String t = s.LastChangeTime;
                        if (t == null || t.isEmpty()) {
                            continue; // 无变更时间记录，保守跳过
                        }
                        if (watermarkTime != null && t.compareTo(watermarkTime) <= 0) {
                            done = true;
                            break;
                        }
                        fresh.add(s);
                        if (newWatermark == null || t.compareTo(newWatermark) > 0) {
                            newWatermark = t;
                        }
                    }
                    if (fresh.isEmpty()) {
                        done = true;
                        break;
                    }

                    // 主库直写 REPLACE（uuid 主键，天然去重/覆盖）
                    final List<DataRadioStation> entities = fresh;
                    final int batchSize = 1000;
                    for (int i = 0; i < entities.size(); i += batchSize) {
                        int end = Math.min(i + batchSize, entities.size());
                        radioStationDao.insertAll(new ArrayList<>(entities.subList(i, end)));
                    }

                    total += entities.size();
                    callback.onProgress(context.getString(R.string.progress_incremental_update) + " (" + total + ")", total, total);

                    offset += stations.size();
                    if (stations.size() < INCREMENTAL_PAGE_SIZE) {
                        done = true; // 已到变更日志尾部
                    }
                }

                // 推进时间水位（仅在有新数据处理时）
                if (total > 0 && newWatermark != null
                        && (watermarkTime == null || newWatermark.compareTo(watermarkTime) > 0)) {
                    prefs.edit().putString(PREF_INC_LASTCHANGE_TIME, newWatermark).apply();
                }

                // F-1：增量写入后重建 FTS 索引，保证新台可被 FTS 搜索。
                // 无新数据时跳过：FTS rebuild 在大库上开销可观，无变更时纯属浪费
                if (total > 0) {
                    radioStationDao.rebuildFtsIndex();
                    Log.d(TAG, "FTS index rebuilt after incremental sync");
                }

                // 刷新远程电台总数（轻量 stats 请求，供状态页与本地/远程数量比对）。
                // 放在同步末尾：此时分页下载已验证网络可用，刷新成功率最高；
                // 失败静默保留旧值，绝不影响本次增量同步的结果
                refreshRemoteStationCountQuietly(context);

                updateDatabaseTimestamp(context);
                Log.d(TAG, "Incremental sync completed, total updated = " + total);

                Intent databaseUpdatedIntent = new Intent("net.programmierecke.radiodroid2.DATABASE_UPDATED");
                LocalBroadcastManager.getInstance(context).sendBroadcast(databaseUpdatedIntent);

                String message = context.getString(R.string.update_completed_incremental) + " (" + total + ")";
                callback.onSuccess(message);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                Log.e(TAG, "增量同步出错", e);
                callback.onError(context.getString(R.string.error_sync_failed));
                throw new RuntimeException(context.getString(R.string.error_sync_failed), e);
            }
        }
    }

    /**
     * 增量水位是否已建立（决定是否可执行增量同步）。
     * 水位 = 持久化的最新变更时间，或本地库存在 lastchangetime 可作冷启动锚点。
     */
    public boolean hasIncrementalWatermark(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String t = prefs.getString(PREF_INC_LASTCHANGE_TIME, null);
        if (t != null && !t.isEmpty()) {
            // 水位存在但本地库为空（数据库被重置）时不具备增量条件，与同步内部防御保持一致
            try {
                return radioStationDao.getCount() > 0;
            } catch (Exception e) {
                Log.w(TAG, "hasIncrementalWatermark: count query failed", e);
                return false;
            }
        }
        return radioStationDao.getMaxLastChangeTime() != null;
    }

    // ==================== 远程电台总数（状态页显示 + 本地/远程数量比对） ====================

    /**
     * ServerStatistics 里的远程总数是否在 10 分钟内刷新过（启动刷新节流用：
     * Activity 旋转/重建会重复走 onCreate，避免请求风暴）。
     */
    public boolean isRemoteStationCountFresh() {
        SharedPreferences sp = context.getSharedPreferences("ServerStatistics", Context.MODE_PRIVATE);
        long last = sp.getLong("last_updated", 0);
        return last > 0 && (System.currentTimeMillis() - last) < 10 * 60_000L;
    }

    /**
     * 拉取 /json/stats 并把远程电台总数写入 ServerStatistics（键与全量更新保持一致）。
     * 供启动时与增量更新流程调用；任何失败——网络不可用、超时、全部镜像失败、
     * JSON 畸形——一律静默保留旧值，绝不抛出。须在后台线程调用。
     */
    public void refreshRemoteStationCountQuietly(Context context) {
        try {
            String result = RadioBrowserServerManager.downloadWithFailover(context, "json/stats", true);
            if (result == null) {
                Log.w(TAG, "Remote station count refresh: all servers failed, keeping old value");
                return;
            }
            org.json.JSONObject stats = new org.json.JSONObject(result);
            int total = stats.getInt("stations");
            SharedPreferences sp = context.getSharedPreferences("ServerStatistics", Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = sp.edit();
            editor.putInt("stations_total", total);
            // 与全量更新相同的存储语义：working/broken 仅在两者都存在时写入
            if (stats.has("stations_working") && stats.has("stations_broken")) {
                editor.putInt("stations_working", stats.getInt("stations_working"));
                editor.putInt("stations_broken", stats.getInt("stations_broken"));
            }
            // 单次 apply() 原子落盘：中途被杀则旧值原样保留，无半截状态
            editor.putLong("last_updated", System.currentTimeMillis());
            editor.apply();
            Log.d(TAG, "Remote station count refreshed: " + total);
        } catch (Exception e) {
            Log.w(TAG, "Remote station count refresh failed, keeping old value: " + e.getMessage());
        }
    }
    
    /**
     * 清空临时数据库
     * 用于取消更新时清除临时数据，防止恢复时从上次进度继续
     */
    public void clearTempDatabase() {
        synchronized (sSyncLock) {
            try {
                if (tempRadioStationDao != null) {
                    tempRadioStationDao.deleteAll();
                    Log.d(TAG, "Successfully cleared temporary database");
                } else {
                    Log.w(TAG, "tempRadioStationDao is null, cannot clear temporary database");
                }
            } catch (Exception e) {
                Log.e(TAG, "Error clearing temporary database", e);
            }
        }
    }

    /**
     * 立即中止所有在途的数据库更新下载请求。
     * 取消更新时调用：在途 HTTP 请求被 OkHttp Call.cancel() 毫秒级中止，
     * 旧任务迅速退出并释放更新锁，用户"取消后立即再更新"无需长时间等待。
     */
    public void cancelInFlightUpdateRequests() {
        Utils.cancelDatabaseUpdateCalls();
    }
    
    /**
     * 获取临时数据库中的电台数量
     */
    public int getTempDatabaseCount() {
        synchronized (sSyncLock) {
            try {
                if (tempRadioStationDao != null) {
                    return tempRadioStationDao.getCount();
                } else {
                    Log.w(TAG, "tempRadioStationDao is null, returning 0");
                    return 0;
                }
            } catch (Exception e) {
                Log.e(TAG, "Error getting temp database count", e);
                return 0;
            }
        }
    }
    
    // 内部同步方法，不使用Executor，直接在当前线程执行
    public void syncAllStationsFromNetworkInternal(Context context, SyncCallback callback) {
        syncAllStationsFromNetworkInternal(context, callback, false);
    }
    
    // 内部同步方法，支持恢复模式
    public void syncAllStationsFromNetworkInternal(Context context, SyncCallback callback, boolean resumeMode) {
        // 添加线程信息日志
        Log.d(TAG, "Starting syncAllStationsFromNetworkInternal on thread: " + CompatUtils.threadId(Thread.currentThread()) + ", name: " + Thread.currentThread().getName());
        
        // 使用同步块确保只有一个同步操作在运行
        synchronized (sSyncLock) {
            Log.d(TAG, "Acquired sync lock, starting station synchronization");
            try {
                Log.d(TAG, "开始同步电台数据");
            callback.onProgress(context.getString(R.string.progress_checking_network), 0, 100);
        
        // 检查网络检查结果
        RadioBrowserServerManager.ServerInfo fastestServer = checkNetworkAndGetFastestServer(context, callback);
        if (fastestServer == null) {
            Log.e(TAG, "网络检查失败，无法获取服务器信息");
            callback.onError(context.getString(R.string.error_list_update));
            // 异常消息会经 DatabaseUpdateWorker 透出到进度提示，必须用本地化字符串，
            // 不能硬编码中文，否则外语用户会看到"本地化文案 + 中文异常"的混杂提示（Issue #53）
            throw new RuntimeException(context.getString(R.string.error_list_update));
        }
        
        RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        OkHttpClient httpClient = radioDroidApp.getHttpClient();
        
        // 设置当前使用的服务器（持久化，供下次启动复用）
        RadioBrowserServerManager.setCurrentServer(fastestServer.server, context);
        
        callback.onProgress(context.getString(R.string.progress_getting_station_count), 0, 100);
    // 首先获取电台总数
    Log.d(TAG, "Attempting to download stats from: " + fastestServer.server + "/json/stats");
    String statsResult = Utils.downloadFeedFromServer(httpClient, radioDroidApp, fastestServer.server, "json/stats", fastestServer.useHttps, true, null, Utils.sDatabaseUpdateCalls);
    Log.d(TAG, "Download completed, result is " + (statsResult == null ? "null" : "non-null"));
    if (statsResult == null) {
        Log.e(TAG, "获取服务器统计信息失败，服务器返回空结果");
        callback.onError(context.getString(R.string.error_server_stats_failed));
        // 不重置更新状态，让错误处理流程自然进行
        throw new RuntimeException(context.getString(R.string.error_server_stats_failed));
    }
        
        // 解析统计信息获取电台总数、工作站点数和损坏站点数
        final int totalStations;
        Integer workingStations = null;
        Integer brokenStations = null;
        try {
            Log.d(TAG, "服务器返回的原始统计信息: " + statsResult);
            org.json.JSONObject stats = new org.json.JSONObject(statsResult);
            totalStations = stats.getInt("stations");
            
            // 尝试获取工作站点数和损坏站点数
            if (stats.has("stations_working")) {
                workingStations = stats.getInt("stations_working");
                Log.d(TAG, "解析得到的工作站点数: " + workingStations);
            }
            if (stats.has("stations_broken")) {
                brokenStations = stats.getInt("stations_broken");
                Log.d(TAG, "解析得到的损坏站点数: " + brokenStations);
            }
            
            Log.d(TAG, "解析得到的电台总数: " + totalStations);
            callback.onProgress(String.format(context.getString(R.string.progress_found_stations), totalStations), 0, totalStations);
        } catch (Exception e) {
            Log.e(TAG, "解析统计信息失败", e);
            callback.onError(context.getString(R.string.error_stats_parse_failed));
            // 不重置更新状态，让错误处理流程自然进行
            throw new RuntimeException(context.getString(R.string.error_stats_parse_failed));
        }
        
        // 保存服务器统计信息到SharedPreferences。
        // 注意：stations_total 必须无条件写入——线上 /json/stats 实测只返回 stations 与
        // stations_broken，没有 stations_working 字段，若沿用旧的
        // "working/broken 都存在才写入" 条件，全量更新后远程电台数量将永远不刷新
        {
            SharedPreferences sharedPref = context.getSharedPreferences("ServerStatistics", Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = sharedPref.edit();
            editor.putInt("stations_total", totalStations);
            if (workingStations != null && brokenStations != null) {
                editor.putInt("stations_working", workingStations);
                editor.putInt("stations_broken", brokenStations);
            }
            editor.putLong("last_updated", System.currentTimeMillis());
            editor.apply();
            Log.d(TAG, "已保存服务器统计信息到SharedPreferences: stations_total=" + totalStations);
        }

        // 获取国家代码列表。目录快照 json/stations 的默认排序会把中文及非拉丁命名
        // 电台（中国、日本、韩国、俄罗斯、希腊等）排挤出前 totalStations 行，导致本地
        // 数据库结构性缺失这些电台。改用按国家代码遍历 json/stations/search，可完整
        // 拉取每个国家的全部电台（实测 search?countrycode=CN 返回 2,325 个含"山西"）。
        final List<String> countryCodes = new ArrayList<>();
        {
            String countriesResult = Utils.downloadFeedFromServer(httpClient, radioDroidApp, fastestServer.server,
                    "json/countries", fastestServer.useHttps, true, null);
            if (countriesResult != null) {
                try {
                    org.json.JSONArray countries = new org.json.JSONArray(countriesResult);
                    // json/countries 中同一国家可能出现大小写不同的条目（如 "US" 与 "us"），
                    // toUpperCase 后会导致同一国家被重复下载、下载计数虚高，需去重
                    java.util.Set<String> seen = new java.util.HashSet<>();
                    for (int i = 0; i < countries.length(); i++) {
                        org.json.JSONObject c = countries.getJSONObject(i);
                        if (c.has("iso_3166_1")) {
                            String code = c.getString("iso_3166_1");
                            if (code != null && !code.isEmpty() && !"null".equalsIgnoreCase(code)) {
                                code = code.toUpperCase();
                                if (seen.add(code)) {
                                    countryCodes.add(code);
                                }
                            }
                        }
                    }
                    Log.d(TAG, "从 json/countries 解析得到 " + countryCodes.size() + " 个国家代码");
                } catch (Exception e) {
                    Log.e(TAG, "解析国家列表失败", e);
                }
            }
            if (countryCodes.isEmpty()) {
                Log.w(TAG, "未能获取国家列表，回退到默认可用的国家代码");
                Collections.addAll(countryCodes,
                        "CN", "TW", "HK", "MO", "JP", "KR", "US", "GB", "DE", "FR", "RU",
                        "GR", "AE", "SA", "IN", "BR", "CA", "AU", "IT", "ES", "NL", "PL",
                        "TR", "UA", "TH", "VN", "MY", "SG", "PH", "ID", "MX", "AR", "CL",
                        "NZ", "ZA", "EG", "IL", "SE", "NO", "FI", "DK", "BE", "AT", "CH",
                        "IE", "PT", "CZ", "HU", "RO", "BG", "HR", "RS", "SK", "SI", "LT",
                        "LV", "EE", "BY", "KZ", "UZ", "BD", "PK", "IR", "IQ", "JO", "LB",
                        "OM", "QA", "KW", "BH", "MN", "NP", "LK", "MM", "KH", "LA", "BN",
                        "GE", "AM", "AZ", "TM", "KG", "TJ", "AF", "YE", "SO", "ET", "KE",
                        "NG", "GH", "CI", "SN", "MA", "DZ", "TN", "LY", "SD", "AO", "MZ",
                        "ZM", "ZW", "MW", "UG", "TZ", "RW", "CD", "CM", "GT", "HN", "SV",
                        "PA", "CR", "NI", "PY", "UY", "EC", "PE", "VE", "CO", "CY",
                        "MT", "IS", "LU", "MC", "LI", "AD", "SM", "VA", "GI", "BB", "JM",
                        "TT", "BS", "GY", "SR", "AW", "CW", "GL", "FO", "AX", "IM",
                        "JE", "GG", "FK", "KY", "BM", "TC", "VG", "AI", "MS", "SH", "PN",
                        "NR", "WS", "FJ", "PG", "SB", "VU", "NC", "PF", "CK", "TV",
                        "KI", "MH", "FM", "PW", "TO", "NU", "WF", "AS", "GU", "MP", "UM"
                );
                Collections.sort(countryCodes);
            }
            // 补充无国家代码的电台（实测 countrycode= 空值返回 1,267 个电台，
            // 如不下载会永久丢失）
            if (!countryCodes.contains("")) {
                countryCodes.add("");
            }
        }

        // 获取主数据库中的电台数量
        int mainDatabaseCount = radioStationDao.getCount();
        Log.d(TAG, "主数据库中的电台数量: " + mainDatabaseCount);
        
        callback.onProgress(context.getString(R.string.progress_starting_temp_db_update), 0, totalStations);
        
        // 清空临时数据库（按国家全量下载无法断点续传，统一从空库开始，保证最终数据完整无重复）
        tempRadioStationDao.deleteAll();
        Log.d(TAG, "已清空临时数据库");
        if (resumeMode) {
            callback.onProgress(context.getString(R.string.progress_resuming_download), 0, totalStations);
        }
            
            // 按国家代码下载所有电台数据。每个国家用 search 端点 limit=100000 一次拉全，
            // 覆盖目录快照遗漏的中文及非拉丁命名电台（中国、日本、韩国、俄罗斯、希腊等）。
            final List<DataRadioStation> commonStations = java.util.Collections.synchronizedList(new ArrayList<>());
            int totalDownloaded = 0;
            
            // 获取SharedPreferences，用于获取服务器响应时间
            SharedPreferences sharedPref = context.getSharedPreferences("NetworkCheckResults", Context.MODE_PRIVATE);
            
            // 获取所有可用服务器列表并根据响应时间排序
            String[] allServers = RadioBrowserServerManager.getServerList(true);
            List<String[]> serverProtocolList = new ArrayList<>();
            Map<String, Long> serverResponseTimes = new HashMap<>();
            
            // 为每个服务器添加 HTTP 和 HTTPS 协议选项
            for (String server : allServers) {
                // 为每个服务器添加 HTTP 和 HTTPS 协议选项
                String httpKey = server + "_HTTP";
                String httpsKey = server + "_HTTPS";
                
                // 从之前的网络检查结果中获取响应时间
                long httpTime = sharedPref.getLong(httpKey, Long.MAX_VALUE);
                long httpsTime = sharedPref.getLong(httpsKey, Long.MAX_VALUE);
                
                if (httpTime < Long.MAX_VALUE) {
                    serverProtocolList.add(new String[]{server, "http"});
                    serverResponseTimes.put(server + "_http", httpTime);
                }
                
                if (httpsTime < Long.MAX_VALUE) {
                    serverProtocolList.add(new String[]{server, "https"});
                    serverResponseTimes.put(server + "_https", httpsTime);
                }
            }
            
            // 根据响应时间排序服务器列表，响应时间短的优先
            Collections.sort(serverProtocolList, (a, b) -> {
                String keyA = a[0] + "_" + a[1];
                String keyB = b[0] + "_" + b[1];
                long timeA = serverResponseTimes.getOrDefault(keyA, Long.MAX_VALUE);
                long timeB = serverResponseTimes.getOrDefault(keyB, Long.MAX_VALUE);
                return Long.compare(timeA, timeB);
            });
            
            Log.d(TAG, "服务器列表已按响应时间排序，共 " + serverProtocolList.size() + " 个服务器协议组合");
            
            // 计算最佳线程数量
            // 考虑设备CPU核心数量、网络状况、API限制和任务数量
            int availableProcessors = Runtime.getRuntime().availableProcessors();
            
            // 根据最快服务器的响应时间调整线程数
            // 响应时间越快，可使用的线程数越多
            long fastestServerResponseTime = mFastestServerResponseTime;
            int networkFactor = 1;
            if (fastestServerResponseTime < 100) {
                // 响应时间 < 100ms，网络很快，可使用更多线程
                networkFactor = 3;
            } else if (fastestServerResponseTime < 500) {
                // 响应时间 100-500ms，网络较快
                networkFactor = 2;
            } else if (fastestServerResponseTime < 1000) {
                // 响应时间 500-1000ms，网络一般
                networkFactor = 1;
            } else {
                // 响应时间 > 1000ms，网络较慢，减少线程数
                networkFactor = 1;
            }
            
            // 计算基础线程数
            int baseThreadCount = availableProcessors * networkFactor;
            
            // 根据总国家数调整线程数，避免创建过多不必要的线程
            int countryCount = countryCodes.size();
            int pageFactor = Math.min(countryCount, 8); // 最多不超过8个线程用于下载
            
            // 设置合理的上下限（2-10），考虑API限制
            // API限制：避免对服务器造成过大压力，最多使用10个线程
            int optimalThreadCount = Math.max(2, Math.min(10, Math.min(baseThreadCount, pageFactor)));
            
            Log.d(TAG, "设备CPU核心数: " + availableProcessors + ", 最快服务器响应时间: " + fastestServerResponseTime + "ms, 国家数: " + countryCount + ", 最优线程数: " + optimalThreadCount);
            
            // 创建线程池，自动调整线程数量
            ExecutorService downloadExecutor = Executors.newFixedThreadPool(optimalThreadCount);
            
            // 用于线程安全的进度更新
            final AtomicInteger processedCountries = new AtomicInteger(0);
            final AtomicInteger totalDownloadedAtomic = new AtomicInteger(totalDownloaded);
            // 下载失败标记：补充重试后仍失败的国家即中止整个更新，禁止用残缺数据替换主库
            final AtomicBoolean downloadFailed = new AtomicBoolean(false);
            // 首次下载失败的国家代码，后续统一补充重试
            final List<String> failedCountries = java.util.Collections.synchronizedList(new ArrayList<>());
            
            // 创建下载任务列表（每个国家一个任务）
            List<Callable<Void>> downloadTasks = new ArrayList<>();
            
            for (final String countryCode : countryCodes) {
                downloadTasks.add(() -> {
                    if (callback.isCancelled()) {
                        Log.d(TAG, "更新已取消，跳过国家 " + countryCode);
                        return null;
                    }

                    String urlWithParams = "json/stations/search?hidebroken=false&countrycode=" + countryCode + "&limit=100000&offset=0";

                    
                    String resultString = null;
                    int retryCount = 0;
                    final int maxRetries = 3;
                    final int maxServerSwitches = serverProtocolList.size();
                    int serverSwitchCount = 0;
                    
                    // 当前使用的服务器索引，每个线程独立
                    int threadServerIndex = new Random().nextInt(serverProtocolList.size());
                    String threadCurrentServer = fastestServer.server;
                    boolean threadCurrentUseHttps = fastestServer.useHttps;
                    
                    while (retryCount < maxRetries && resultString == null && serverSwitchCount < maxServerSwitches) {
                        if (callback.isCancelled()) {
                            Log.d(TAG, "更新已取消，中止下载国家 " + countryCode);
                            return null;
                        }
                        if (retryCount > 0) {
                        Log.w(TAG, "国家 " + countryCode + " 第 " + retryCount + " 次重试");
                        try {
                            // 动态调整重试间隔，根据服务器响应时间
                            // 响应时间越长，重试间隔越大，反之亦然
                            long baseDelay = 500; // 基础延迟500ms
                            long dynamicDelay;
                            
                            // 获取当前服务器的响应时间
                            long serverResponseTime = Long.MAX_VALUE;
                            if (serverResponseTimes.containsKey(threadCurrentServer + "_" + (threadCurrentUseHttps ? "https" : "http"))) {
                                serverResponseTime = serverResponseTimes.get(threadCurrentServer + "_" + (threadCurrentUseHttps ? "https" : "http"));
                            }
                            
                            if (serverResponseTime < 100) {
                                // 响应时间 < 100ms，网络很快，重试间隔短
                                dynamicDelay = baseDelay * retryCount;
                            } else if (serverResponseTime < 500) {
                                // 响应时间 100-500ms，网络较快
                                dynamicDelay = baseDelay * 2 * retryCount;
                            } else if (serverResponseTime < 1000) {
                                // 响应时间 500-1000ms，网络一般
                                dynamicDelay = baseDelay * 3 * retryCount;
                            } else {
                                // 响应时间 > 1000ms，网络较慢，重试间隔长
                                dynamicDelay = baseDelay * 4 * retryCount;
                            }
                            
                            // 设置最大重试间隔，避免等待时间过长
                            long maxDelay = 5000; // 最大5秒
                            dynamicDelay = Math.min(dynamicDelay, maxDelay);
                            
                            Log.d(TAG, "线程 " + CompatUtils.threadId(Thread.currentThread()) + " 重试间隔: " + dynamicDelay + "ms (基于服务器响应时间: " + serverResponseTime + "ms)");
                            Thread.sleep(dynamicDelay);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            Log.w(TAG, "重试等待被中断");
                            break;
                        }
                    }
                        
                        resultString = Utils.downloadFeedFromServer(httpClient, radioDroidApp, threadCurrentServer, urlWithParams, threadCurrentUseHttps, true, null, Utils.sDatabaseUpdateCalls);
                        
                        if (resultString == null) {
                            // 如果当前服务器请求失败，切换到下一个服务器
                            serverSwitchCount++;
                            if (serverSwitchCount < maxServerSwitches) {
                                String[] nextServer = serverProtocolList.get(threadServerIndex);
                                threadCurrentServer = nextServer[0];
                                threadCurrentUseHttps = "https".equals(nextServer[1]);
                                threadServerIndex = (threadServerIndex + 1) % serverProtocolList.size();
                                Log.w(TAG, "线程 " + CompatUtils.threadId(Thread.currentThread()) + " 切换到备用服务器: " + (threadCurrentUseHttps ? "HTTPS" : "HTTP") + "://" + threadCurrentServer);
                            }
                        }
                        
                        retryCount++;
                    }
                    
                    if (resultString != null) {
                        if (callback.isCancelled()) {
                            // 响应已下载完成但更新已取消：跳过 JSON 解析（大国有上万条记录，
                            // 解析可达十几秒），让 invokeAll 尽快返回并释放更新锁
                            Log.d(TAG, "更新已取消，放弃解析国家 " + countryCode);
                            return null;
                        }
                        List<DataRadioStation> dataStations = DataRadioStation.DecodeJson(resultString, callback::isCancelled);
                        
                        if (dataStations != null && !dataStations.isEmpty()) {
                            commonStations.addAll(dataStations);
                            int pageDownloadedCount = dataStations.size();
                            int currentTotal = totalDownloadedAtomic.addAndGet(pageDownloadedCount);
                            
                            Log.d(TAG, "线程 " + CompatUtils.threadId(Thread.currentThread()) + " 已下载国家 " + countryCode + "，共 " + pageDownloadedCount + " 个电台，累计下载 " + currentTotal + "/" + totalStations + " 个电台");
                            
                            // 更新进度
                            int processed = processedCountries.incrementAndGet();
                            callback.onProgress(context.getString(R.string.progress_downloading_stations), currentTotal, totalStations);
                        } else {
                            Log.w(TAG, "线程 " + CompatUtils.threadId(Thread.currentThread()) + " 国家 " + countryCode + " 数据为空");
                            processedCountries.incrementAndGet();
                        }
                    } else {
                        Log.e(TAG, "线程 " + CompatUtils.threadId(Thread.currentThread()) + " 国家 " + countryCode + " 下载失败，已重试 " + maxRetries + " 次，加入补充重试队列");
                        failedCountries.add(countryCode);
                        processedCountries.incrementAndGet();
                    }
                    
                    return null;
                });
            }
            
            // 执行所有下载任务
            Log.d(TAG, "开始执行 " + downloadTasks.size() + " 个下载任务，使用 " + optimalThreadCount + " 个线程");
            try {
                // 执行所有任务并等待完成
                downloadExecutor.invokeAll(downloadTasks);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.w(TAG, "下载任务执行被中断", e);
                downloadExecutor.shutdownNow();
                throw e;
            }

            // 下载期间被取消：立即中止，不再进入补重试与主库替换阶段
            if (callback.isCancelled()) {
                downloadExecutor.shutdownNow();
                throw new RuntimeException(context.getString(R.string.update_cancelled));
            }

            // 关闭线程池
            downloadExecutor.shutdown();

            // 补充重试首次下载失败的国家（串行、使用最快服务器，避免再次高并发触发限流）。
            // 全部国家成功后才允许替换主库；仍有失败的国家则中止更新并保留现有数据库，
            // 绝不以残缺数据替换主库导致电台永久丢失。
            if (!failedCountries.isEmpty()) {
                Log.w(TAG, "存在 " + failedCountries.size() + " 个国家首次下载失败，开始补充重试");
                for (String failedCountry : failedCountries) {
                    if (callback.isCancelled()) {
                        throw new RuntimeException(context.getString(R.string.update_cancelled));
                    }
                    boolean countryOk = false;
                    for (int attempt = 0; attempt < 3 && !countryOk; attempt++) {
                        if (attempt > 0) {
                            try {
                                Thread.sleep(1500L * attempt);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                        String retryUrl = "json/stations/search?hidebroken=false&countrycode=" + failedCountry + "&limit=100000&offset=0";
                        String resultString = Utils.downloadFeedFromServer(httpClient, radioDroidApp,
                                fastestServer.server, retryUrl, fastestServer.useHttps, true, null);
                        if (resultString != null) {
                            List<DataRadioStation> dataStations = DataRadioStation.DecodeJson(resultString, callback::isCancelled);
                            if (dataStations != null && !dataStations.isEmpty()) {
                                commonStations.addAll(dataStations);
                                totalDownloadedAtomic.addAndGet(dataStations.size());
                                countryOk = true;
                            }
                        }
                    }
                    if (!countryOk) {
                        Log.e(TAG, "国家 " + failedCountry + " 补充重试仍失败，标记本次更新失败");
                        downloadFailed.set(true);
                    }
                }
            }

            // 任一国家下载失败：中止更新并保留现有数据库。
            // 绝不能以残缺数据替换主库，否则该国家电台永久丢失且增量更新无法补回。
            if (downloadFailed.get()) {
                Log.e(TAG, "存在国家下载失败，中止本次数据库更新，保留现有数据库");
                tempRadioStationDao.deleteAll();
                Log.d(TAG, "已清空临时数据库");
                throw new RuntimeException(context.getString(R.string.error_sync_failed));
            }

            // 收集所有下载的数据
            List<DataRadioStation> allDownloadedStations = new ArrayList<>(commonStations);
            
            // 更新总下载数
            totalDownloaded = totalDownloadedAtomic.get();
            Log.d(TAG, "所有下载任务完成，共下载 " + totalDownloaded + " 个电台");
            
            // 批量插入所有数据到临时数据库
            if (!allDownloadedStations.isEmpty()) {
                // 分批插入，减少内存占用
                final int insertBatchSize = 1000;
                for (int i = 0; i < allDownloadedStations.size(); i += insertBatchSize) {
                    if (callback.isCancelled()) {
                        // 插入阶段同样响应取消：否则旧任务要把几万条全部插完才释放更新锁
                        throw new RuntimeException(context.getString(R.string.update_cancelled));
                    }
                    int endIndex = Math.min(i + insertBatchSize, allDownloadedStations.size());
                    List<DataRadioStation> batchToInsert = allDownloadedStations.subList(i, endIndex);
                    tempRadioStationDao.insertAll(batchToInsert);
                    Log.d(TAG, "批量插入了 " + batchToInsert.size() + " 个电台到临时数据库，进度: " + endIndex + "/" + allDownloadedStations.size());
                }
            }
            
            if (totalDownloaded > 0) {
                Log.d(TAG, "数据下载完成，共同步 " + totalDownloaded + " 个电台");
                
                int tempDatabaseCount = tempRadioStationDao.getCount();
                Log.d(TAG, "临时数据库中的电台数量: " + tempDatabaseCount);
                
                if (tempDatabaseCount >= mainDatabaseCount) {
                    Log.d(TAG, "临时数据库的电台数量(" + tempDatabaseCount + ")大于或等于主数据库(" + mainDatabaseCount + ")，将使用临时数据库");
                    
                    callback.onProgress(context.getString(R.string.progress_processing_data), totalDownloaded, totalDownloaded);
                    
                    replaceMainFromTemp();
                    
                    tempRadioStationDao.deleteAll();
                    Log.d(TAG, "已清空临时数据库");

                    updateDatabaseTimestamp(context);
                    // 整库已替换为最新快照：旧增量水位失效，必须重置（否则下次增量重放水位以来全部变更）
                    resetIncrementalWatermark(context);
                    Log.d(TAG, "已更新数据库时间戳");

                    callback.onProgress(context.getString(R.string.progress_switching_db), totalDownloaded, totalDownloaded);
                    
                    Intent databaseUpdatedIntent = new Intent("net.programmierecke.radiodroid2.DATABASE_UPDATED");
                    LocalBroadcastManager.getInstance(context).sendBroadcast(databaseUpdatedIntent);
                    Log.d(TAG, "已发送数据库更新完成广播");
                    
                    String completionMessage = String.format(context.getString(R.string.update_completed), totalDownloaded);
                    callback.onSuccess(completionMessage);
                } else {
                    Log.d(TAG, "临时数据库的电台数量(" + tempDatabaseCount + ")小于主数据库(" + mainDatabaseCount + ")，将询问用户是否替换");
                    
                    boolean shouldReplace = callback.onConfirmReplace(
                        String.format(context.getString(R.string.update_confirm_replace_message), tempDatabaseCount, mainDatabaseCount), 
                        tempDatabaseCount, 
                        mainDatabaseCount
                    );
                    
                    if (shouldReplace) {
                        Log.d(TAG, "用户确认替换，将使用临时数据库");
                        
                        callback.onProgress(context.getString(R.string.progress_processing_data), totalDownloaded, totalDownloaded);
                        
                        replaceMainFromTemp();

                        updateDatabaseTimestamp(context);
                        // 整库已替换为最新快照：旧增量水位失效，必须重置（否则下次增量重放水位以来全部变更）
                        resetIncrementalWatermark(context);
                        Log.d(TAG, "已更新数据库时间戳");
                        
                        callback.onProgress(context.getString(R.string.progress_switching_db), totalDownloaded, totalDownloaded);
                        
                        Intent databaseUpdatedIntent = new Intent("net.programmierecke.radiodroid2.DATABASE_UPDATED");
                        LocalBroadcastManager.getInstance(context).sendBroadcast(databaseUpdatedIntent);
                        Log.d(TAG, "已发送数据库更新完成广播");
                        
                        String completionMessage = String.format(context.getString(R.string.update_completed), totalDownloaded);
                        callback.onSuccess(completionMessage);
                    } else {
                        Log.d(TAG, "用户取消替换，将继续使用主数据库");
                        
                        String completionMessage = context.getString(R.string.update_completed_keep_existing);
                        
                        Intent databaseUpdatedIntent = new Intent("net.programmierecke.radiodroid2.DATABASE_UPDATED");
                        LocalBroadcastManager.getInstance(context).sendBroadcast(databaseUpdatedIntent);
                        Log.d(TAG, "已发送数据库更新完成广播");
                        
                        callback.onSuccess(completionMessage);
                    }
                    
                    tempRadioStationDao.deleteAll();
                    Log.d(TAG, "已清空临时数据库");
                }
            } else {
                Log.e(TAG, "没有获取到任何电台数据");
                callback.onError(context.getString(R.string.error_no_stations_found));
                // 不重置更新状态，让错误处理流程自然进行
                throw new RuntimeException(context.getString(R.string.error_no_stations_found));
            }
        } catch (RuntimeException e) {
            // 重新抛出RuntimeException
            throw e;
        } catch (Exception e) {
                Log.e(TAG, "同步电台数据时出错", e);
                callback.onError(context.getString(R.string.error_sync_failed) + ": " + e.getMessage());
                // 不重置更新状态，让错误处理流程自然进行
                throw new RuntimeException(context.getString(R.string.error_sync_failed) + ": " + e.getMessage());
            }
        } // 结束synchronized块
    }
    
    // 保存最快服务器的响应时间
    private long mFastestServerResponseTime = Long.MAX_VALUE;
    
    private void replaceMainFromTemp() {
        synchronized (sSyncLock) {
            try {
                int tempCount = tempRadioStationDao.getCount();
                Log.d(TAG, "从临时数据库获取到 " + tempCount + " 个电台");

                if (tempCount <= 0) {
                    Log.w(TAG, "临时数据库为空，跳过替换");
                    return;
                }

                radioStationDao.deleteAll();

                // 分页搬运：此前一次性 getAllStations() 会把数万条电台全部读入内存，
                // 峰值可达数十 MB，低内存设备上容易 OOM，GC 压力也会拖慢整个替换过程
                final int pageSize = 2000;
                int copied = 0;
                for (int offset = 0; offset < tempCount; offset += pageSize) {
                    List<DataRadioStation> page = tempRadioStationDao.getStationsPage(pageSize, offset);
                    if (page.isEmpty()) {
                        break;
                    }
                    radioStationDao.insertAll(page);
                    copied += page.size();
                }
                Log.d(TAG, "主数据库写入完成，数量: " + copied);

                // F-1 修复：FTS4 外部内容表不会随主表自动同步，全量替换后重建索引，
                // 否则新入库电台在 FTS 搜索（searchStationsFast）中不可见。
                try {
                    radioStationDao.rebuildFtsIndex();
                    Log.d(TAG, "FTS index rebuilt after full replace");
                } catch (Exception e) {
                    Log.e(TAG, "FTS index rebuild failed", e);
                }
                
                int finalCount = radioStationDao.getCount();
                Log.d(TAG, "主数据库最终数量: " + finalCount);
            } catch (Exception e) {
                Log.e(TAG, "替换主数据库失败", e);
                throw e;
            }
        }
    }
    
    // 检查网络并获取最快的服务器
    private RadioBrowserServerManager.ServerInfo checkNetworkAndGetFastestServer(Context context, SyncCallback callback) {
        try {
            // 检查网络连接状态
            if (!isNetworkAvailable(context)) {
                Log.e(TAG, "网络连接不可用");
                callback.onError(context.getString(R.string.error_network_unavailable));
                throw new RuntimeException(context.getString(R.string.error_network_unavailable));
            }
            
            // 检查电量状态
            checkBatteryLevel(context, callback);
            
            // 检查存储空间
            checkStorageSpace(context, callback);
            
            // 不再使用缓存结果，每次都执行新的网络检查
            Log.d(TAG, "执行新的网络检查");
            callback.onProgress(context.getString(R.string.progress_checking_network_speed), 0, 100);
            
            // 测试所有连接速度
            Map<String, Long> results = RadioBrowserServerManager.testAllConnectionSpeeds(context);
            
            // 保存结果供参考
            SharedPreferences sharedPref = context.getSharedPreferences("NetworkCheckResults", Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = sharedPref.edit();
            for (Map.Entry<String, Long> entry : results.entrySet()) {
                editor.putLong(entry.getKey(), entry.getValue());
            }
            editor.putLong("timestamp", System.currentTimeMillis());
            editor.apply();
            
            // 查找最快的服务器并保存响应时间
            RadioBrowserServerManager.ServerInfo fastestServer = findFastestServerFromResults(results);
            if (fastestServer != null) {
                // 获取最快服务器的响应时间
                String key = fastestServer.server + "_" + (fastestServer.useHttps ? "HTTPS" : "HTTP");
                mFastestServerResponseTime = results.get(key);
                Log.d(TAG, "最快服务器: " + fastestServer.server + "，响应时间: " + mFastestServerResponseTime + "ms");
            }
            
            return fastestServer;
        } catch (Exception e) {
            Log.e(TAG, "检查网络连接时出错", e);
            callback.onError(context.getString(R.string.error_network_check_failed) + ": " + e.getMessage());
            // 不重置更新状态，让错误处理流程自然进行
            throw new RuntimeException(context.getString(R.string.error_network_check_failed) + ": " + e.getMessage());
        }
    }
    
    // 从测试结果中找到最快的服务器
    private RadioBrowserServerManager.ServerInfo findFastestServerFromResults(Map<String, Long> results) {
        long minTime = Long.MAX_VALUE;
        String fastestServer = null;
        boolean useHttps = false;
        
        for (Map.Entry<String, Long> entry : results.entrySet()) {
            if (entry.getValue() < minTime) {
                minTime = entry.getValue();
                String[] parts = entry.getKey().split("_");
                fastestServer = parts[0];
                useHttps = "HTTPS".equals(parts[1]);
            }
        }
        
        if (fastestServer != null) {
            Log.d(TAG, "找到最快的服务器: " + fastestServer + " (HTTPS: " + useHttps + ")");
            return new RadioBrowserServerManager.ServerInfo(fastestServer, useHttps);
        }
        
        Log.e(TAG, "没有找到可用的服务器");
        return null;
    }
    
    // 获取本地数据库中的电台数量
    public void getStationCount(StationCountCallback callback) {
        executor.execute(() -> {
            try {
                int count = radioStationDao.getCount();
                if (callback != null) {
                    callback.onStationCountReceived(count);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error getting station count", e);
                if (callback != null) {
                    callback.onError(e.getMessage());
                }
            }
        });
    }
    
    // 同步获取电台数量（仅在后台线程中使用）
    public int getStationCountSync() {
        return radioStationDao.getStationCount();
    }
    
    public int getWorkingStationCountSync() {
        return radioStationDao.getWorkingStationCount();
    }
    
    public int getBrokenStationCountSync() {
        return radioStationDao.getBrokenStationCount();
    }
    
    public interface StationCountCallback {
        void onStationCountReceived(int count);
        void onError(String error);
    }
    
    // 按名称获取所有电台
    public LiveData<List<DataRadioStation>> getAllStationsByName() {
        return radioStationDao.getAllStationsByName();
    }

    public LiveData<List<DataRadioStation>> getAllStationsByClickCount() {
        return radioStationDao.getAllStationsByClickCount();
    }

    // 随机获取一个电台
    public DataRadioStation getRandomStationSync() {
        return radioStationDao.getRandomStationSync();
    }

    // 按点击次数获取电台
    public LiveData<List<DataRadioStation>> getStationsByClickCount() {
        return radioStationDao.getStationsByClickCount();
    }
    
    // 获取点击排行前N个电台
    public LiveData<List<DataRadioStation>> getTopClickStations(int limit) {
        return radioStationDao.getTopClickStations(limit);
    }
    
    public LiveData<List<DataRadioStation>> getTopClickStationsAll() {
        return radioStationDao.getTopClickStationsAll();
    }
    
    // 按投票数获取电台
    public LiveData<List<DataRadioStation>> getStationsByVotes() {
        return radioStationDao.getStationsByVotes();
    }
    
    // 获取投票排行前N个电台
    public LiveData<List<DataRadioStation>> getTopVoteStations(int limit) {
        return radioStationDao.getTopVoteStations(limit);
    }
    
    public LiveData<List<DataRadioStation>> getTopVoteStationsAll() {
        return radioStationDao.getTopVoteStationsAll();
    }
    
    // 按最后更改时间获取电台
    public LiveData<List<DataRadioStation>> getStationsByLastChangeTime() {
        return radioStationDao.getStationsByLastChangeTime();
    }
    
    // 获取最近更新的电台（限制数量）
    public LiveData<List<DataRadioStation>> getRecentlyChangedStations(int limit) {
        return radioStationDao.getRecentlyChangedStations(limit);
    }

    public LiveData<List<DataRadioStation>> getRecentlyChangedWorkingStations(int limit) {
        return radioStationDao.getRecentlyChangedWorkingStations(limit);
    }
    
    public LiveData<List<DataRadioStation>> getRecentlyChangedStationsAll() {
        return radioStationDao.getRecentlyChangedStationsAll();
    }

    public LiveData<List<DataRadioStation>> getRecentlyChangedWorkingStationsAll() {
        return radioStationDao.getRecentlyChangedWorkingStationsAll();
    }
    
    // 获取最近点击的电台（限制数量）
    public LiveData<List<DataRadioStation>> getRecentlyPlayedStations(int limit) {
        return radioStationDao.getRecentlyPlayedStations(limit);
    }
    
    // 获取所有国家
    // 获取所有国家（LiveData）
    public LiveData<List<String>> getAllCountries() {
        return radioStationDao.getAllCountries();
    }
    
    // 获取所有国家（同步版本）
    public List<String> getAllCountriesSync() {
        return radioStationDao.getAllCountriesSync();
    }
    
    // 按国家获取电台
    public LiveData<List<DataRadioStation>> getStationsByCountry(String country) {
        return radioStationDao.getStationsByCountry(country);
    }
    
    // 获取所有语言
    public LiveData<List<String>> getAllLanguages() {
        return radioStationDao.getAllLanguages();
    }
    
    // 获取所有语言（同步版本）
    public List<String> getAllLanguagesSync() {
        return radioStationDao.getAllLanguagesSync();
    }
    
    // 按语言获取电台
    public LiveData<List<DataRadioStation>> getStationsByLanguage(String language) {
        return radioStationDao.getStationsByLanguage(language);
    }

    public LiveData<List<DataRadioStation>> getStationsByLanguageAll(String language) {
        return radioStationDao.getStationsByLanguageAll(language);
    }
    
    // 按语言获取电台（限制数量）
    public LiveData<List<DataRadioStation>> getStationsByLanguageWithLimit(String language, int limit) {
        return radioStationDao.getStationsByLanguageWithLimit(language, limit);
    }
    
    // 按语言和国家获取电台（限制数量）
    public LiveData<List<DataRadioStation>> getStationsByLanguageAndCountry(String language, String countryCode, int limit) {
        return radioStationDao.getStationsByLanguageAndCountry(language, countryCode, limit);
    }
    
    // 按语言和国家获取电台（不限制数量）
    public LiveData<List<DataRadioStation>> getStationsByLanguageAndCountry(String language, String countryCode) {
        return radioStationDao.getStationsByLanguageAndCountry(language, countryCode);
    }
    
    // 按国家获取电台（限制数量）
    public LiveData<List<DataRadioStation>> getStationsByCountryWithLimit(String countryCode, int limit) {
        return radioStationDao.getStationsByCountryWithLimit(countryCode, limit);
    }

    public LiveData<List<DataRadioStation>> getStationsByCountryCodeAll(String countryCode) {
        return radioStationDao.getStationsByCountryCodeAll(countryCode);
    }

    // 以下三个同步查询与"本地电台"列表页加载链路一致，供无播放历史时后台线程取第一个可播放电台
    public List<DataRadioStation> getStationsByCountryCodeAllSync(String countryCode) {
        return radioStationDao.getStationsByCountryCodeAllSync(countryCode);
    }

    public List<DataRadioStation> getStationsByLanguageAllSync(String language) {
        return radioStationDao.getStationsByLanguageAllSync(language);
    }

    public List<DataRadioStation> getAllStationsByClickCountSync() {
        return radioStationDao.getAllStationsByClickCountSync();
    }
    
    // 获取所有标签
    public LiveData<List<String>> getAllTags() {
        return radioStationDao.getAllTags();
    }
    
    // 按标签获取电台
    public LiveData<List<DataRadioStation>> getStationsByTag(String tag) {
        return radioStationDao.getStationsByTag(tag);
    }
    
    // 获取标签对应的电台数量
    public LiveData<Integer> getStationCountByTag(String tag) {
        return radioStationDao.getStationCountByTag(tag);
    }
    
    // 获取标签对应的电台数量（同步版本）
    public int getStationCountByTagSync(String tag) {
        return radioStationDao.getStationCountByTagSync(tag);
    }
    
    // 更精确的标签查询，处理特殊字符如#
    public int getStationCountByTagPreciseSync(String tag) {
        return radioStationDao.getStationCountByTagPreciseSync(tag);
    }
    
    // 获取国家对应的电台数量
    public LiveData<Integer> getStationCountByCountry(String country) {
        return radioStationDao.getStationCountByCountry(country);
    }
    
    // 获取国家对应的电台数量（同步版本）
    public int getStationCountByCountrySync(String country) {
        return radioStationDao.getStationCountByCountrySync(country);
    }
    
    // 优化的查询方法 - 一次性获取所有国家及其电台数量
    public List<CountryCount> getAllCountriesWithCountSync() {
        return radioStationDao.getAllCountriesWithCountSync();
    }

    /**
     * 按 ISO 国家代码分组统计（CountryCount.country 字段存代码）。
     * 供搜索筛选下拉：配合 CountryCodeDictionary.getCountryByCode 显示本地化国名，
     * 筛选值（代码）与显示值（本地化名称）解耦。
     */
    public List<CountryCount> getAllCountriesWithCountByCodeSync() {
        return radioStationDao.getAllCountriesWithCountByCodeSync();
    }
    
    // 优化的查询方法 - 一次性获取所有语言及其电台数量
    public List<LanguageCount> getAllLanguagesWithCountSync() {
        return radioStationDao.getAllLanguagesWithCountSync();
    }
    
    // 获取所有标签字符串（原始格式，包含逗号分隔的多个标签）
    public List<String> getAllTagStringsSync() {
        return radioStationDao.getAllTagStringsSync();
    }

    /**
     * 拆分全部标签为单标签并统计出现次数（Java 内存拆分，兼容低版本 SQLite，避免递归 CTE）。
     * 按出现次数降序、名称升序排序 —— 热门标签优先（F-2 修复：原 getAllTags 返回逗号组合串）。
     * 全库扫描约数万行，须在后台线程调用。
     */
    public List<SearchableListOption> getTagOptionsSortedByCount() {
        List<String> rawTags = radioStationDao.getAllTagStringsSync();
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        if (rawTags != null) {
            for (String s : rawTags) {
                if (s == null || s.isEmpty()) {
                    continue;
                }
                for (String t : s.split(",")) {
                    String tag = t.trim();
                    if (!tag.isEmpty()) {
                        Integer c = counts.get(tag);
                        counts.put(tag, c == null ? 1 : c + 1);
                    }
                }
            }
        }
        List<SearchableListOption> result = new java.util.ArrayList<>(counts.size());
        for (java.util.Map.Entry<String, Integer> e : counts.entrySet()) {
            result.add(new SearchableListOption(e.getKey(), e.getValue()));
        }
        java.util.Collections.sort(result, (a, b) -> {
            int c = Long.compare(b.count, a.count);
            return c != 0 ? c : a.name.compareToIgnoreCase(b.name);
        });
        return result;
    }

    /** 可搜索列表选项（名称 + 次数） */
    public static class SearchableListOption {
        public final String name;
        public final long count;

        public SearchableListOption(String name, long count) {
            this.name = name;
            this.count = count;
        }
    }
    
    // 获取语言对应的电台数量
    public LiveData<Integer> getStationCountByLanguage(String language) {
        return radioStationDao.getStationCountByLanguage(language);
    }
    
    // 获取语言对应的电台数量（同步版本）
    public int getStationCountByLanguageSync(String language) {
        return radioStationDao.getStationCountByLanguageSync(language);
    }
    
    /**
     * 转义 LIKE 通配符（%/_），配合 DAO 查询中的 ESCAPE '\' 使用，防止用户输入被当作通配符。
     */
    public static String escapeLike(String s) {
        if (s == null || s.isEmpty()) {
            return s == null ? "" : s;
        }
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * 净化 FTS4 MATCH 查询串：去除会破坏 MATCH 语法的特殊字符（引号等），
     * 为空时返回不可命中串，避免空查询导致 MATCH 抛异常。
     */
    public static String sanitizeFtsQuery(String query) {
        if (query == null) {
            return "__no_match__";
        }
        String cleaned = query.replace("\"", " ").replace("*", " ").trim();
        if (cleaned.isEmpty()) {
            return "__no_match__";
        }
        return cleaned;
    }

    static boolean canUseFts(String query) {
        if (query == null || query.trim().isEmpty()) {
            return false;
        }
        for (int i = 0; i < query.length(); i++) {
            char character = query.charAt(i);
            if (character > 0x7F || !(Character.isLetterOrDigit(character) || Character.isWhitespace(character))) {
                return false;
            }
        }
        return true;
    }
    /**
     * 取或建搜索结果缓存项：同一键（搜索方法 + 原始查询）返回同一个 LiveData 实例。
     */
    private LiveData<List<DataRadioStation>> cachedSearch(String key, Supplier<LiveData<List<DataRadioStation>>> loader) {
        LiveData<List<DataRadioStation>> cached = searchResultCache.get(key);
        if (cached == null) {
            cached = loader.get();
            searchResultCache.put(key, cached);
        }
        return cached;
    }

    // 搜索电台（关键词做 LIKE 通配符转义，配合 DAO 的 ESCAPE '\' 防止 %/_ 被当作通配符）
    public LiveData<List<DataRadioStation>> searchStations(String query) {
        String key = "searchStations|" + query;
        return cachedSearch(key, () -> radioStationDao.searchStations(escapeLike(query)));
    }

    // 使用FTS快速搜索电台（净化 FTS 特殊字符后传参）
    public LiveData<List<DataRadioStation>> searchStationsFast(String query) {
        String key = "searchStationsFast|" + query;
        return cachedSearch(key, () -> canUseFts(query) ? radioStationDao.searchStationsFast(sanitizeFtsQuery(query)) : radioStationDao.searchStations(escapeLike(query)));
    }
    
    // 使用FTS按名称快速搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByNameFast(String query) {
        String key = "searchStationsByNameFast|" + query;
        return cachedSearch(key, () -> canUseFts(query) ? radioStationDao.searchStationsByNameFast(sanitizeFtsQuery(query)) : radioStationDao.searchStationsByName(escapeLike(query)));
    }
    
    // 使用FTS按标签快速搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByTagsFast(String query) {
        String key = "searchStationsByTagsFast|" + query;
        return cachedSearch(key, () -> canUseFts(query) ? radioStationDao.searchStationsByTagsFast(sanitizeFtsQuery(query)) : radioStationDao.searchStationsByTags(escapeLike(query)));
    }
    
    // 使用FTS按国家快速搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByCountryFast(String query) {
        String key = "searchStationsByCountryFast|" + query;
        return cachedSearch(key, () -> canUseFts(query) ? radioStationDao.searchStationsByCountryFast(sanitizeFtsQuery(query)) : radioStationDao.searchStationsByCountry(escapeLike(query)));
    }
    
    // 使用FTS按语言快速搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByLanguageFast(String query) {
        String key = "searchStationsByLanguageFast|" + query;
        return cachedSearch(key, () -> canUseFts(query) ? radioStationDao.searchStationsByLanguageFast(sanitizeFtsQuery(query)) : radioStationDao.searchStationsByLanguage(escapeLike(query)));
    }
    
    // 按名称搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByName(String query) {
        String key = "searchStationsByName|" + query;
        return cachedSearch(key, () -> radioStationDao.searchStationsByName(escapeLike(query)));
    }
    
    // 按标签搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByTags(String query) {
        String key = "searchStationsByTags|" + query;
        return cachedSearch(key, () -> radioStationDao.searchStationsByTags(escapeLike(query)));
    }
    
    // 按国家搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByCountry(String query) {
        String key = "searchStationsByCountry|" + query;
        return cachedSearch(key, () -> radioStationDao.searchStationsByCountry(escapeLike(query)));
    }
    
    // 按语言搜索电台
    public LiveData<List<DataRadioStation>> searchStationsByLanguage(String query) {
        String key = "searchStationsByLanguage|" + query;
        return cachedSearch(key, () -> radioStationDao.searchStationsByLanguage(escapeLike(query)));
    }
    
    // 按国家代码获取电台
    public LiveData<List<DataRadioStation>> getStationsByCountryCode(String countryCode) {
        return radioStationDao.getStationsByCountryCode(countryCode);
    }
    
    // 按精确语言获取电台
    public LiveData<List<DataRadioStation>> getStationsByLanguageExact(String language) {
        return radioStationDao.getStationsByLanguageExact(language);
    }
    
    // 按精确标签获取电台
    public LiveData<List<DataRadioStation>> getStationsByTagExact(String tag) {
        return radioStationDao.getStationsByTagExact(tag);
    }

    // 根据UUID获取电台
    public DataRadioStation getStationByUuid(String uuid) {
        return radioStationDao.getStationById(uuid);
    }

    // 根据电台名获取电台（UUID 失效时兜底）
    public DataRadioStation getStationByName(String name) {
        return radioStationDao.getStationByName(name);
    }

    // 根据流地址获取候选电台（UUID、名称都匹配不上时兜底，调用方需再按名称筛选）
    public List<DataRadioStation> getStationsByUrl(String url) {
        return radioStationDao.getStationsByUrl(url);
    }
    
    /**
     * 多条件搜索电台
     * @param country 国家筛选条件，为空表示不筛选
     * @param language 语言筛选条件，为空表示不筛选
     * @param tag 标签筛选条件，为空表示不筛选
     * @param keyword 关键词搜索，为空表示不搜索
     * @return 符合条件的电台列表
     */
    public LiveData<List<DataRadioStation>> searchStationsByMultiCriteria(String country, String language, String tag, String keyword) {
        String key = "multiCriteria|" + country + "|" + language + "|" + tag + "|" + keyword;
        return cachedSearch(key, () -> radioStationDao.searchStationsByMultiCriteria(country, language, tag, escapeLike(keyword)));
    }
    
    // 获取数据库更新时间戳
    public long getDatabaseUpdateTime() {
        UpdateTimestamp timestamp = updateTimestampDao.getTimestamp();
        if (timestamp != null) {
            return timestamp.last_update_timestamp;
        }
        return 0;
    }
    
    // 更新数据库时间戳
    public void updateDatabaseTimestamp() {
        updateTimestampDao.updateTimestamp(System.currentTimeMillis());
    }
    
    // 更新数据库时间戳（使用指定时间戳）
    public void updateDatabaseTimestamp(long timestamp) {
        updateTimestampDao.updateTimestamp(timestamp);
    }
    

    
    // 获取搜索建议
    public LiveData<List<String>> getSearchSuggestions(String query) {
        if (query == null || query.trim().isEmpty()) {
            return null;
        }
        return radioStationDao.getSearchSuggestions(query);
    }
    
    // 获取标签建议
    public LiveData<List<String>> getTagSuggestions(String query) {
        if (query == null || query.trim().isEmpty()) {
            return null;
        }
        return radioStationDao.getTagSuggestions(query);
    }
    
    // 更新数据库时间戳并保存到SharedPreferences
    public void updateDatabaseTimestamp(Context context) {
        long currentTime = System.currentTimeMillis();
        updateTimestampDao.updateTimestamp(currentTime);
        
        // 获取电台数量
        int stationCount = radioStationDao.getCount();
        
        // 同时更新SharedPreferences中的本地数据库最后更新时间和电台数量
        java.text.SimpleDateFormat dateFormat = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
        String formattedTime = dateFormat.format(new java.util.Date(currentTime));
        
        SharedPreferences prefs = context.getSharedPreferences("net.programmierecke.radiodroid2_preferences", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putString("local_database_last_update", formattedTime);
        editor.putInt("local_database_station_count", stationCount);
        editor.apply();
        
        Log.d(TAG, "Updated database timestamp and station count to SharedPreferences: " + formattedTime + ", " + stationCount);
    }
    
    // 确保update_timestamp表存在并有有效数据
    public void ensureUpdateTimestampTable() {
        try {
            SupportSQLiteDatabase db = RadioDroidDatabase.getDatabase(context).getOpenHelper().getWritableDatabase();
            
            // 检查update_timestamp表是否存在
            boolean tableExists = false;
            android.database.Cursor cursor = null;
            try {
                cursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='update_timestamp'");
                tableExists = cursor != null && cursor.getCount() > 0;
            } catch (Exception e) {
                Log.w(TAG, "Error checking if update_timestamp table exists", e);
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
            
            if (!tableExists) {
                Log.d(TAG, "update_timestamp table does not exist, creating it");
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `update_timestamp` (`id` INTEGER NOT NULL, `last_update_timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                );
                db.execSQL(
                    "INSERT OR REPLACE INTO `update_timestamp` (`id`, `last_update_timestamp`) VALUES (1, 0)"
                );
                Log.d(TAG, "Created update_timestamp table with default timestamp 0");
            } else {
                Log.d(TAG, "update_timestamp table already exists");
                
                // 检查表中是否有数据
                UpdateTimestamp timestamp = updateTimestampDao.getTimestamp();
                if (timestamp == null) {
                    Log.d(TAG, "update_timestamp table is empty, inserting default row");
                    db.execSQL(
                        "INSERT OR REPLACE INTO `update_timestamp` (`id`, `last_update_timestamp`) VALUES (1, 0)"
                    );
                } else {
                    Log.d(TAG, "update_timestamp table has data, timestamp: " + timestamp.last_update_timestamp);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error ensuring update_timestamp table", e);
        }
    }
    
    // 同步回调接口
    public interface SyncCallback {
        void onProgress(String message);
        void onProgress(String message, int current, int total);
        void onSuccess(String message);
        void onError(String error);
        boolean onConfirmReplace(String message, int tempCount, int mainCount);

        /**
         * 用户已取消或 Worker 已被停止。全量同步在下载批次之间检查该标记，
         * 尽快释放更新锁，避免取消后仍继续下载数分钟。
         */
        default boolean isCancelled() {
            return false;
        }
    }
    
    // 进度回调接口
    public interface IProgressCallback {
        void onProgress(String message, int current, int total);
        void onSuccess(String message);
        void onFailure(String error);
    }
    
    // 关闭数据库连接
    public void closeDatabase() {
        try {
            Future<?> pending = executor.submit(() -> { });
            pending.get(30, TimeUnit.SECONDS);
            if (tempDatabase != null) {
                tempDatabase.close();
                tempDatabase = null;
            }
            cleanupTempDatabaseFiles(context);
            RadioDroidDatabase.closeInstance();
            INSTANCE = null;
            Log.d(TAG, "Database connection closed successfully");
        } catch (Exception e) {
            Log.e(TAG, "Error closing database connection", e);
            throw new IllegalStateException("Database connection could not be closed", e);
        }
    }
    
    /**
     * 清理临时数据库文件
     * Room数据库会创建多个文件（.db, -wal, -shm, -journal），需要全部清理
     */
    public static void cleanupTempDatabaseFiles(Context context) {
        String[] tempDbNames = {
            "radio_droid_database_temp",
            "radio_droid_database_temp-wal",
            "radio_droid_database_temp-shm",
            "radio_droid_database_temp-journal"
        };
        
        File databasesDir = context.getDatabasePath("radio_droid_database_temp").getParentFile();
        if (databasesDir != null && databasesDir.exists()) {
            for (String dbName : tempDbNames) {
                File dbFile = new File(databasesDir, dbName);
                if (dbFile.exists()) {
                    if (dbFile.delete()) {
                        Log.d(TAG, "Deleted temp database file: " + dbName);
                    } else {
                        Log.w(TAG, "Failed to delete temp database file: " + dbName);
                    }
                }
            }
        }
    }
    
    // 重新初始化数据库
    public void reinitializeDatabase(Context context) {
        try {
            SharedPreferences backupPrefs = context.getSharedPreferences("user_settings_backup", Context.MODE_PRIVATE);
            SharedPreferences defaultPrefs = PreferenceManager.getDefaultSharedPreferences(context);
            
            Map<String, ?> allSettings = defaultPrefs.getAll();
            SharedPreferences.Editor backupEditor = backupPrefs.edit();
            for (Map.Entry<String, ?> entry : allSettings.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (value instanceof String) {
                    backupEditor.putString(key, (String) value);
                } else if (value instanceof Integer) {
                    backupEditor.putInt(key, (Integer) value);
                } else if (value instanceof Boolean) {
                    backupEditor.putBoolean(key, (Boolean) value);
                } else if (value instanceof Long) {
                    backupEditor.putLong(key, (Long) value);
                } else if (value instanceof Float) {
                    backupEditor.putFloat(key, (Float) value);
                } else if (value instanceof Set) {
                    @SuppressWarnings("unchecked")
                    Set<String> stringSet = (Set<String>) value;
                    backupEditor.putStringSet(key, stringSet);
                }
            }
            backupEditor.commit();
            Log.d(TAG, "Backed up " + allSettings.size() + " user settings");
            
            closeDatabase();
            
            RadioDroidDatabase newDb = RadioDroidDatabase.forceRecreateDatabase(context);
            
            this.radioStationDao = newDb.radioStationDao();
            this.updateTimestampDao = newDb.updateTimestampDao();
            
            tempDatabase = Room.databaseBuilder(context.getApplicationContext(),
                    RadioDroidDatabase.class, "radio_droid_database_temp")
                    .addMigrations(RadioDroidDatabase.MIGRATION_3_4, RadioDroidDatabase.MIGRATION_4_5, RadioDroidDatabase.MIGRATION_5_6, RadioDroidDatabase.MIGRATION_5_14, RadioDroidDatabase.MIGRATION_6_14)
                    .fallbackToDestructiveMigration()
                    .build();
            this.tempRadioStationDao = tempDatabase.radioStationDao();
            
            SharedPreferences.Editor restoreEditor = defaultPrefs.edit();
            Map<String, ?> backupSettings = backupPrefs.getAll();
            for (Map.Entry<String, ?> entry : backupSettings.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (value instanceof String) {
                    restoreEditor.putString(key, (String) value);
                } else if (value instanceof Integer) {
                    restoreEditor.putInt(key, (Integer) value);
                } else if (value instanceof Boolean) {
                    restoreEditor.putBoolean(key, (Boolean) value);
                } else if (value instanceof Long) {
                    restoreEditor.putLong(key, (Long) value);
                } else if (value instanceof Float) {
                    restoreEditor.putFloat(key, (Float) value);
                } else if (value instanceof Set) {
                    @SuppressWarnings("unchecked")
                    Set<String> stringSet = (Set<String>) value;
                    restoreEditor.putStringSet(key, stringSet);
                }
            }
            restoreEditor.commit();
            Log.d(TAG, "Restored " + backupSettings.size() + " user settings");
            
            backupPrefs.edit().clear().commit();
            
            Log.d(TAG, "Database reinitialized successfully with user settings preserved");
        } catch (Exception e) {
            Log.e(TAG, "Error reinitializing database", e);
            throw new RuntimeException("Failed to reinitialize database: " + e.getMessage(), e);
        }
    }
    
    // 检查网络连接是否可用
    private boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager connectivityManager = 
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            
            if (connectivityManager == null) {
                Log.e(TAG, "ConnectivityManager is null");
                return false;
            }
            
            // getActiveNetworkInfo/isConnected 已过时；活动网络存在即视为已连接（对等语义）
            NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(connectivityManager.getActiveNetwork());
            boolean isConnected = caps != null;
            
            Log.d(TAG, "网络连接状态: " + (isConnected ? "已连接" : "未连接"));
            return isConnected;
        } catch (Exception e) {
            Log.e(TAG, "检查网络连接时出错", e);
            return false;
        }
    }
    
    // 检查电池电量
    private void checkBatteryLevel(Context context, SyncCallback callback) {
        try {
            BatteryManager batteryManager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            
            if (batteryManager == null) {
                Log.w(TAG, "BatteryManager is null, 无法检查电池电量");
                return;
            }
            
            int batteryLevel = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            
            if (batteryLevel == Integer.MIN_VALUE) {
                // 如果无法通过BatteryManager获取电量，尝试使用Intent方式
                Intent batteryStatus = context.registerReceiver(null, 
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                
                if (batteryStatus != null) {
                    int level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    
                    if (level > 0 && scale > 0) {
                        batteryLevel = (level * 100) / scale;
                    }
                }
            }
            
            Log.d(TAG, "当前电池电量: " + batteryLevel + "%");
            
            // 如果电量低于20%，显示警告
            if (batteryLevel < 20 && batteryLevel > 0) {
                String warning = context.getString(R.string.warning_low_battery, batteryLevel);
                Log.w(TAG, warning);
                callback.onProgress(warning);
            }
            
            // 如果电量低于5%，阻止更新
            if (batteryLevel < 5 && batteryLevel > 0) {
                String error = context.getString(R.string.error_low_battery, batteryLevel);
                Log.e(TAG, error);
                callback.onError(error);
                throw new RuntimeException(error);
            }
        } catch (Exception e) {
            Log.e(TAG, "检查电池电量时出错", e);
            // 电池检查失败不应该阻止更新，只记录错误
            callback.onProgress(context.getString(R.string.progress_cannot_check_battery));
        }
    }
    
    // 检查存储空间
    private void checkStorageSpace(Context context, SyncCallback callback) {
        try {
            // 检查内部存储空间
            File internalDir = context.getFilesDir();
            StatFs internalStat = new StatFs(internalDir.getPath());
            long internalAvailable = internalStat.getAvailableBytes();
            long internalRequired = 50 * 1024 * 1024; // 至少需要50MB内部存储空间
            
            Log.d(TAG, "内部存储可用空间: " + (internalAvailable / (1024 * 1024)) + "MB");
            
            if (internalAvailable < internalRequired) {
                String error = context.getString(R.string.error_insufficient_storage);
                Log.e(TAG, error);
                callback.onError(error);
                throw new RuntimeException(error);
            }
            
            // 检查外部存储空间（如果可用）
            if (Environment.getExternalStorageState().equals(Environment.MEDIA_MOUNTED)) {
                File externalDir = Environment.getExternalStorageDirectory();
                StatFs externalStat = new StatFs(externalDir.getPath());
                long externalAvailable = externalStat.getAvailableBytes();
                long externalRequired = 100 * 1024 * 1024; // 至少需要100MB外部存储空间
                
                Log.d(TAG, "外部存储可用空间: " + (externalAvailable / (1024 * 1024)) + "MB");
                
                if (externalAvailable < externalRequired) {
                    String warning = context.getString(R.string.warning_low_external_storage);
                Log.w(TAG, warning);
                callback.onProgress(warning);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "检查存储空间时出错", e);
            // 存储检查失败不应该阻止更新，只记录错误
            callback.onProgress(context.getString(R.string.progress_cannot_check_storage));
        }
    }
}
package net.programmierecke.radiodroid2;

import android.app.UiModeManager;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.multidex.MultiDexApplication;
import androidx.preference.PreferenceManager;

import com.squareup.picasso.OkHttp3Downloader;
import com.squareup.picasso.Picasso;

import net.programmierecke.radiodroid2.alarm.RadioAlarmManager;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.dlna.DlnaManager;
import net.programmierecke.radiodroid2.history.TrackHistoryRepository;
import net.programmierecke.radiodroid2.lyrics.LyricsRepository;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.service.ConnectivityChecker;
import net.programmierecke.radiodroid2.service.DatabaseUpdateManager;
import net.programmierecke.radiodroid2.service.DatabaseUpdateWorker;
import net.programmierecke.radiodroid2.service.StationIconCache;
import net.programmierecke.radiodroid2.station.live.metadata.TrackMetadataSearcher;
import net.programmierecke.radiodroid2.proxy.ProxySettings;
import net.programmierecke.radiodroid2.recording.RecordingsManager;
import net.programmierecke.radiodroid2.updater.UpdateChecker;
import net.programmierecke.radiodroid2.updater.UpdateDownloader;
import net.programmierecke.radiodroid2.updater.UpdateInfo;
import net.programmierecke.radiodroid2.utils.TvChannelManager;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Cache;
import okhttp3.ConnectionPool;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class RadioDroidApp extends MultiDexApplication {

    private HistoryManager historyManager;
    private FavouriteManager favouriteManager;
    private net.programmierecke.radiodroid2.station.StationNoteManager stationNoteManager;
    private RecordingsManager recordingsManager;
    private FallbackStationsManager fallbackStationsManager;
    private RadioAlarmManager alarmManager;
    private TvChannelManager tvChannelManager;
    private ListenStatsManager listenStatsManager;

    private TrackHistoryRepository trackHistoryRepository;

    private LyricsRepository lyricsRepository;

    private MPDClient mpdClient;

    private CastHandler castHandler;

    private DlnaManager dlnaManager;

    private TrackMetadataSearcher trackMetadataSearcher;

    private ConnectionPool connectionPool;
    private OkHttpClient httpClient;

    private Interceptor testsInterceptor;

    public class UserAgentInterceptor implements Interceptor {

        private final String userAgent;

        public UserAgentInterceptor(String userAgent) {
            this.userAgent = userAgent;
        }

        @Override
        public Response intercept(Chain chain) throws IOException {
            Request originalRequest = chain.request();
            Request requestWithUserAgent = originalRequest.newBuilder()
                    .header("User-Agent", userAgent)
                    .build();
            return chain.proceed(requestWithUserAgent);
        }
    }

    static {
        AppCompatDelegate.setCompatVectorFromResourcesEnabled(true);
    }

    @Override
    public void onCreate() {
        super.onCreate();

        GoogleProviderHelper.use(getBaseContext());

        connectionPool = new ConnectionPool();

        rebuildHttpClient();

        Picasso.Builder builder = new Picasso.Builder(this);
        builder.downloader(new OkHttp3Downloader(newHttpClientForPicasso()));
        Picasso picassoInstance = builder.build();
        Picasso.setSingletonInstance(picassoInstance);

        CountryCodeDictionary.getInstance().load(this);
        CountryFlagsLoader.getInstance();

        historyManager = new HistoryManager(this);
        favouriteManager = new FavouriteManager(this);
        stationNoteManager = new net.programmierecke.radiodroid2.station.StationNoteManager(this);
        fallbackStationsManager = new FallbackStationsManager(this);
        recordingsManager = new RecordingsManager(this);
        alarmManager = new RadioAlarmManager(this);
        // 强制停止会清除系统的 AlarmManager 注册（设备重启场景由 BootReceiver 恢复），
        // 应用启动时补注册所有已启用闹钟，否则强停后闹钟在界面显示开启却永不触发（Issue #65）。
        // reregisterAll 内部切主线程执行 load+resetAllAlarms，与 BootReceiver 并发时
        // 按 requestCode 覆盖注册，幂等无害
        RadioAlarmManager.reregisterAll(this);
        listenStatsManager = new ListenStatsManager(this,
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(this));

        // 启动自愈：收藏/历史之外，备注、收听统计、闹钟里也可能残留旧 UUID。
        // 后台执行，数据库尚未同步时自动跳过（与收藏/历史的补全逻辑互补）
        net.programmierecke.radiodroid2.station.StationSelfHealer.healAsync(this);

        // 一次性清理已移除的 3 档手动缓冲偏好：缓冲已改为会话级全自动、不再记忆
        cleanupLegacyBufferPreferences();

        UiModeManager uiModeManager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        if (uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            tvChannelManager = new TvChannelManager(this);
            favouriteManager.addStationUpdateListener(tvChannelManager);
        }

        trackHistoryRepository = new TrackHistoryRepository(this);

        lyricsRepository = new LyricsRepository(this);

        // 启动维护（图标缓存清理、录音迁移与列表扫描）均为磁盘 IO，放到后台避免冷启动卡顿
        new Thread(() -> {
            StationIconCache.getInstance(this).cleanExpiredSemiPermanentCache();
            recordingsManager.migrateLegacyRecordings();
            recordingsManager.updateRecordingsList();
        }, "startup-maintenance").start();

        mpdClient = new MPDClient(this);

        castHandler = new CastHandler();

        dlnaManager = new DlnaManager(this);

        trackMetadataSearcher = new TrackMetadataSearcher(httpClient);

        maybeAutoIncrementalUpdate();
        maybeAutoCheckUpdate();
    }

    /**
     * 一次性清理已废弃的按电台缓冲偏好。
     * 3 档手动缓冲已移除，缓冲改为会话级全自动且不写入任何偏好；
     * 旧键留着只会成为无主数据，因此标记迁移完成后批量删除。
     */
    private void cleanupLegacyBufferPreferences() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        if (prefs.getBoolean("adaptive_buffer_migration_done", false)) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("station_buffer_strategy_") || key.startsWith("station_buffer_ms_")) {
                editor.remove(key);
            }
        }
        editor.putBoolean("adaptive_buffer_migration_done", true).apply();
    }

    /**
     * 启动自动增量同步：距上次更新超过 24h 且满足网络条件时静默触发。
     * 无增量水位（从未全量更新）或已有更新任务时不触发。
     */
    private void maybeAutoIncrementalUpdate() {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
            if (!prefs.getBoolean("auto_incremental_update", false)) {
                return;
            }
            if (prefs.getBoolean("auto_incremental_wifi_only", false)) {
                if (ConnectivityChecker.getCurrentConnectionType(this) != ConnectivityChecker.ConnectionType.NOT_METERED) {
                    return;
                }
            }
            // DB 检查（getDatabaseUpdateTime/hasIncrementalWatermark 为同步 Room 查询）须在后台线程，
            // 主线程调用会被 Room 禁令抛异常，导致自动增量永远不触发
            new Thread(() -> {
                try {
                    RadioStationRepository repository = RadioStationRepository.getInstance(this);
                    long lastUpdate = repository.getDatabaseUpdateTime();
                    long elapsed = System.currentTimeMillis() - lastUpdate;
                    if (lastUpdate > 0 && elapsed < 24L * 60 * 60 * 1000) {
                        return; // 24h 内已同步
                    }
                    if (!repository.hasIncrementalWatermark(this)) {
                        return; // 无水位：需先全量更新
                    }
                    if (DatabaseUpdateWorker.isUpdating(this)) {
                        return;
                    }
                    DatabaseUpdateManager.startIncrementalUpdate(this);
                    Log.d("RadioDroidApp", "Auto incremental update scheduled");
                } catch (Exception e) {
                    Log.w("RadioDroidApp", "Auto incremental update skipped: " + e.getMessage());
                }
            }, "AutoIncrementalUpdate").start();
        } catch (Exception e) {
            Log.w("RadioDroidApp", "Auto incremental update skipped: " + e.getMessage());
        }
    }

    /**
     * 启动自动检查更新：距上次检查超过 24h 且满足网络条件时静默查询 GitHub Releases。
     * 发现新版本仅发通知提示，由用户点击后开始下载。
     */
    private void maybeAutoCheckUpdate() {
        try {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
            if (!prefs.getBoolean("auto_check_update", false)) {
                return;
            }
            if (prefs.getBoolean("auto_check_wifi_only", false)) {
                if (ConnectivityChecker.getCurrentConnectionType(this) != ConnectivityChecker.ConnectionType.NOT_METERED) {
                    return;
                }
            }
            long lastCheck = prefs.getLong("auto_check_update_last_time", 0);
            long elapsed = System.currentTimeMillis() - lastCheck;
            if (lastCheck > 0 && elapsed < 24L * 60 * 60 * 1000) {
                return; // 24h 内已检查
            }
            new Thread(() -> {
                try {
                    UpdateInfo info = UpdateChecker.check(this);
                    if (info != null && info.hasUpdate) {
                        UpdateDownloader.showUpdateAvailableNotification(this, info);
                        Log.d("RadioDroidApp", "Auto update check: new version " + info.latestVersion);
                    }
                    prefs.edit().putLong("auto_check_update_last_time", System.currentTimeMillis()).apply();
                } catch (Exception e) {
                    Log.w("RadioDroidApp", "Auto update check skipped: " + e.getMessage());
                }
            }, "AutoCheckUpdate").start();
        } catch (Exception e) {
            Log.w("RadioDroidApp", "Auto update check skipped: " + e.getMessage());
        }
    }

    public void setTestsInterceptor(Interceptor testsInterceptor) {
        this.testsInterceptor = testsInterceptor;
    }

    public void rebuildHttpClient() {
        OkHttpClient.Builder builder = newHttpClient()
                .connectTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .addInterceptor(new UserAgentInterceptor("RadioDroid2/" + BuildConfig.VERSION_NAME));

        httpClient = builder.build();
    }

    public FallbackStationsManager getFallbackStationsManager() {
        return fallbackStationsManager;
    }
   
    /**
     * 设置/备份导入写回默认 SharedPreferences 后，同步刷新常驻内存的用户数据。
     * 收藏与历史在 Application 构造时只加载一次且无偏好监听，不刷新会导致界面仍显示
     * 旧数据、且下一次保存会用旧内存覆盖刚导入的内容；收听统计自带偏好监听会自动重载。
     */
    public void reloadUserDataFromPreferences() {
        // 设置/备份恢复直接改写了偏好里的别名表，丢弃内存缓存后重新加载
        net.programmierecke.radiodroid2.station.StationUuidAliases.invalidate();
        favouriteManager.reloadFromPreferences();
        historyManager.reloadFromPreferences();
        favouriteManager.updateShortcuts();
    }

    public HistoryManager getHistoryManager() {
        return historyManager;
    }

    public FavouriteManager getFavouriteManager() {
        return favouriteManager;
    }

    public net.programmierecke.radiodroid2.station.StationNoteManager getStationNoteManager() {
        return stationNoteManager;
    }

    public RecordingsManager getRecordingsManager() {
        return recordingsManager;
    }

    public RadioAlarmManager getAlarmManager() {
        return alarmManager;
    }

    /** 电台累计收听统计（自安装起、按电台累计，随设置导出/备份）。 */
    public ListenStatsManager getListenStatsManager() {
        return listenStatsManager;
    }

    public TrackHistoryRepository getTrackHistoryRepository() {
        return trackHistoryRepository;
    }

    public LyricsRepository getLyricsRepository() {
        return lyricsRepository;
    }

    public MPDClient getMpdClient() {
        return mpdClient;
    }

    public CastHandler getCastHandler() {
        return castHandler;
    }

    public DlnaManager getDlnaManager() {
        return dlnaManager;
    }

    /**
     * Free 版不含 Google Cast SDK，即使 AndroidX MediaRouter 注入了设备列表也无法投屏。
     * 用 flavor 声明的 HAS_CAST_SUPPORT 决定整个 cast UI 是否露出。
     */
    public boolean hasCastSupport() {
        return BuildConfig.HAS_CAST_SUPPORT;
    }

    /**
     * 供「关于」页和「其他」设置页统一显示「版本号 + 变体」，例如 1.13 Free / 1.13 Play，
     * 便于用户反馈问题时注明安装的是哪个变体（Issue #56）。
     */
    public static String getVersionLabel() {
        String flavor = BuildConfig.FLAVOR;
        String flavorLabel = flavor.isEmpty()
                ? ""
                : Character.toUpperCase(flavor.charAt(0)) + flavor.substring(1);
        return BuildConfig.VERSION_NAME + " " + flavorLabel;
    }

    public TrackMetadataSearcher getTrackMetadataSearcher() {
        return trackMetadataSearcher;
    }

    public OkHttpClient getHttpClient() {
        return httpClient;
    }

    public OkHttpClient.Builder newHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder().connectionPool(connectionPool);

        if (testsInterceptor != null) {
            builder.addInterceptor(testsInterceptor);
        }

        if (!setCurrentOkHttpProxy(builder)) {
            Toast toast = Toast.makeText(this, getResources().getString(R.string.ignore_proxy_settings_invalid), Toast.LENGTH_SHORT);
            toast.show();
        }
        builder = Utils.enableTls12OnPreLollipop(builder);
        // 添加 ISRG Root X1 (Let's Encrypt 根证书)，解决 Android 5.1 等旧版本
        // 系统 TrustStore 不包含该证书导致 SSL 握手失败的问题
        builder = Utils.addIsrgRootX1(builder, this);
        return builder;
    }

    public OkHttpClient.Builder newHttpClientWithoutProxy() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder().connectionPool(connectionPool);

        if (testsInterceptor != null) {
            builder.addInterceptor(testsInterceptor);
        }

        builder = Utils.enableTls12OnPreLollipop(builder);
        builder = Utils.addIsrgRootX1(builder, this);
        return builder;
    }

    public boolean setCurrentOkHttpProxy(@NonNull OkHttpClient.Builder builder) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(this);
        ProxySettings proxySettings = ProxySettings.fromPreferences(sharedPref);
        if (proxySettings != null) {
            if (!Utils.setOkHttpProxy(builder, proxySettings)) {
                // proxy settings are not valid
                return false;
            }
        }
        return true;
    }

    private OkHttpClient newHttpClientForPicasso() {
        File cache = new File(getCacheDir(), "picasso-cache");
        if (!cache.exists()) {
            //noinspection ResultOfMethodCallIgnored
            cache.mkdirs();
        }

        int CACHE_MAX_SIZE = 250 * 1024 * 1024;

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .addInterceptor(new UserAgentInterceptor("RadioDroid2/" + BuildConfig.VERSION_NAME))
                .addNetworkInterceptor(new okhttp3.Interceptor() {
                    @NonNull
                    @Override
                    public okhttp3.Response intercept(@NonNull Chain chain) throws IOException {
                        okhttp3.Response response = chain.proceed(chain.request());
                        okhttp3.Headers.Builder headersBuilder = response.headers().newBuilder();
                        String cacheControl = response.header("Cache-Control");
                        if (cacheControl == null || cacheControl.contains("max-age=0") || cacheControl.contains("no-cache") || cacheControl.contains("no-store")) {
                            headersBuilder.set("Cache-Control", "public, max-age=604800");
                        }
                        return response.newBuilder().headers(headersBuilder.build()).build();
                    }
                })
                .cache(new Cache(cache, CACHE_MAX_SIZE));

        if (testsInterceptor != null) {
            builder.addInterceptor(testsInterceptor);
        }

        setCurrentOkHttpProxy(builder);

        return builder.build();
    }
}

package net.programmierecke.radiodroid2.lyrics;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.database.RadioDroidDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;

/**
 * 歌词获取编排器：Room 缓存 → LRCLIB（官方/自定义实例）→ LrcAPI（公共/自建实例）→ 网易云（默认开启）。
 *
 * <p>公开入口均须在主线程调用，回调统一切回主线程。内部对同一首歌的并发请求做单飞合并，
 * 自动查询与手动查询可共享同一次网络请求。</p>
 */
public class LyricsRepository {

    public interface Callback {
        void onLyricsFound(@NonNull LyricsResult result);

        void onLyricsNotFound();
    }

    /** 自动预取结果：只有 LYRICS_FOUND 代表"有可阅读歌词"，纯音乐按 NO_LYRICS 处理。 */
    public enum PrefetchState {
        LYRICS_FOUND,
        NO_LYRICS,
        ERROR,
        SKIPPED
    }

    public interface PrefetchCallback {
        void onResult(@NonNull PrefetchState state);
    }

    public interface PrefetchHandle {
        void cancel();
    }

    public static final String PREF_LYRICS_SOURCE_MODE = "lyrics_source_mode";
    public static final String LYRICS_SOURCE_MODE_INTERNAL = "internal";
    public static final String LYRICS_SOURCE_MODE_EXTERNAL = "external";
    public static final String PREF_LYRICS_LRCLIB_BASE_URL = "lyrics_lrclib_base_url";
    public static final String PREF_LYRICS_LRCPI_BASE_URL = "lyrics_lrcapi_base_url";
    public static final String PREF_LYRICS_NETEASE_ENABLED = "lyrics_netease_enabled";
    public static final String PREF_LYRICS_AUTO_QUERY_ENABLED = "lyrics_auto_query_enabled";

    /** 否定缓存的来源标记：表示"已查询且确认没有歌词"，避免自动查询反复联网。 */
    public static final String SOURCE_NONE = "__none__";

    private static final long CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000;
    private static final long NEGATIVE_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    /** 自动预取的总预算：超过即按临时失败处理，避免长时间占用查询通道。 */
    private static final long PREFETCH_DEADLINE_MS = 12_000L;
    private static final long PREFETCH_CALL_TIMEOUT_SECONDS = 8L;
    private static final int MAX_CACHE_ROWS = 500;
    private static final int PRUNE_EVERY_N_WRITES = 20;
    private static final int MAX_CACHED_LYRICS_CHARS = 256 * 1024;
    /** 缓存键版本：匹配策略收紧后，旧键下可能存有张冠李戴的歌词，通过版本前缀使其失效。 */
    private static final String CACHE_KEY_VERSION = "v2|";

    private static final PrefetchHandle NO_OP_HANDLE = () -> {
    };

    private final Context context;
    private final Executor executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "LyricsFetch");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** 以标准化后的"歌手|曲目"为键做单飞合并，避免自动/手动查询重复联网。 */
    private final Map<String, SharedRequest> sharedRequests = new ConcurrentHashMap<>();
    private final AtomicInteger cacheWrites = new AtomicInteger();

    public LyricsRepository(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 手动查询（歌词弹层使用）：不采用否定缓存，用户主动点击时总是重新确认。 */
    public void fetchLyrics(@Nullable String artist, @NonNull String track,
                            @Nullable Integer durationSeconds, @NonNull Callback callback) {
        final String[] resolved = resolveMetadata(artist, track);
        if (resolved == null) {
            // 电台未提供可用的"歌手 + 曲目"元信息：不做任何搜索，直接显示无歌词
            postNotFound(callback);
            return;
        }
        attach(resolved[0], resolved[1], durationSeconds, false, callback, null);
    }

    /**
     * 自动预取：命中正向缓存直接返回；命中 7 天内的否定缓存直接返回无歌词；
     * 否则在后台按来源降级链查询。结果不会阻塞调用线程。
     */
    @NonNull
    public PrefetchHandle prefetchLyrics(@Nullable String artist, @NonNull String track,
                                         @Nullable Integer durationSeconds,
                                         @NonNull PrefetchCallback callback) {
        final String[] resolved = resolveMetadata(artist, track);
        if (resolved == null) {
            postPrefetch(callback, PrefetchState.SKIPPED);
            return NO_OP_HANDLE;
        }
        return attach(resolved[0], resolved[1], durationSeconds, true, null, callback);
    }

    /**
     * 生成与查询链路完全一致的缓存键；元信息不足（缺歌手或缺歌名）时返回 null。
     * 供播放器在发起预取前快速判断"这首歌是否值得查询"。
     */
    @Nullable
    public String createLookupKey(@Nullable String artist, @NonNull String track) {
        final String[] resolved = resolveMetadata(artist, track);
        if (resolved == null) {
            return null;
        }
        return cacheKey(resolved[0], resolved[1]);
    }

    @NonNull
    private PrefetchHandle attach(@NonNull String artist, @NonNull String track,
                                  @Nullable Integer durationSeconds, boolean prefetch,
                                  @Nullable Callback manualCallback,
                                  @Nullable PrefetchCallback prefetchCallback) {
        final String key = cacheKey(artist, track);
        synchronized (sharedRequests) {
            SharedRequest request = sharedRequests.get(key);
            if (request == null || request.completed) {
                request = new SharedRequest(key, artist, track, durationSeconds);
                sharedRequests.put(key, request);
            }
            if (prefetch) {
                request.prefetchCallbacks.add(prefetchCallback);
            } else {
                // 手动查询绕过否定缓存，用户主动点击时允许重新联网确认
                request.bypassNegativeCache = true;
                request.manualCallbacks.add(manualCallback);
            }
            if (request.started.compareAndSet(false, true)) {
                final SharedRequest toStart = request;
                executor.execute(() -> runShared(toStart));
            }
            return new Handle(request, prefetch ? prefetchCallback : null);
        }
    }

    private void runShared(@NonNull SharedRequest request) {
        if (request.cancelled) {
            return;
        }
        try {
            CacheLookup cached = getFromCache(request.artist, request.track);
            LyricsResult result = null;

            if (cached.status == CacheStatus.POSITIVE) {
                result = cached.result;
            } else if (cached.status == CacheStatus.NEGATIVE && !request.bypassNegativeCache) {
                finish(request, null, PrefetchState.NO_LYRICS);
                return;
            } else {
                FetchOutcome outcome = fetchFromProviders(request);
                if (request.cancelled) {
                    return;
                }
                result = outcome.result;
                if (result != null && result.hasContent()) {
                    putToCache(result, request.artist, request.track);
                } else if (outcome.transientError) {
                    // 临时故障不能写成否定缓存，否则会把"网络问题"永久记成"没有歌词"
                    finish(request, null, PrefetchState.ERROR);
                    return;
                } else {
                    putNegativeToCache(request.artist, request.track);
                }
            }

            PrefetchState state;
            if (result != null && result.hasContent()) {
                state = result.hasReadableLyrics() ? PrefetchState.LYRICS_FOUND : PrefetchState.NO_LYRICS;
            } else {
                state = PrefetchState.NO_LYRICS;
            }
            finish(request, result, state);
        } catch (Exception e) {
            finish(request, null, PrefetchState.ERROR);
        }
    }

    @NonNull
    private FetchOutcome fetchFromProviders(@NonNull SharedRequest request) {
        List<String[]> queries = buildQueries(request.artist, request.track);
        if (queries.isEmpty()) {
            return new FetchOutcome(null, false);
        }

        // 每次预取使用独立的 Dispatcher + 更短的 callTimeout：
        // 切歌时可通过 dispatcher().cancelAll() 真正中断在途请求，且不影响其他网络请求。
        OkHttpClient client = ((RadioDroidApp) context).getHttpClient().newBuilder()
                .dispatcher(new Dispatcher())
                .callTimeout(PREFETCH_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build();
        request.activeClient = client;

        final long deadline = System.currentTimeMillis() + PREFETCH_DEADLINE_MS;
        boolean transientError = false;

        for (LyricsProvider provider : buildProviders(client)) {
            if (request.cancelled) {
                return new FetchOutcome(null, true);
            }
            if (System.currentTimeMillis() > deadline) {
                transientError = true;
                break;
            }
            // 各来源内部均已按"精确匹配"校验（歌手与曲目必须一致），
            // 非精准结果会被来源自身丢弃，因此此处不再做模糊兜底。
            for (String[] query : queries) {
                if (request.cancelled) {
                    return new FetchOutcome(null, true);
                }
                if (System.currentTimeMillis() > deadline) {
                    transientError = true;
                    break;
                }
                try {
                    LyricsResult result = provider.fetch(query[0], query[1], request.duration);
                    if (result != null && result.hasContent()) {
                        return new FetchOutcome(result, false);
                    }
                } catch (Exception e) {
                    // 该来源本次不可用，继续尝试；记录为临时失败，避免误写否定缓存
                    transientError = true;
                }
            }
        }
        return new FetchOutcome(null, transientError);
    }

    private void finish(@NonNull SharedRequest request, @Nullable final LyricsResult result,
                        @NonNull final PrefetchState state) {
        final List<Callback> manualCallbacks;
        final List<PrefetchCallback> prefetchCallbacks;
        synchronized (sharedRequests) {
            request.completed = true;
            sharedRequests.remove(request.key, request);
            if (request.cancelled) {
                return;
            }
            // 回调统一在锁外分发，避免监听方在回调里再次操作仓库时产生死锁
            manualCallbacks = new ArrayList<>(request.manualCallbacks);
            prefetchCallbacks = new ArrayList<>(request.prefetchCallbacks);
        }
        final boolean manualFound = result != null && result.hasContent();
        for (final Callback callback : manualCallbacks) {
            mainHandler.post(() -> {
                if (manualFound) {
                    callback.onLyricsFound(result);
                } else {
                    callback.onLyricsNotFound();
                }
            });
        }
        for (final PrefetchCallback callback : prefetchCallbacks) {
            mainHandler.post(() -> callback.onResult(state));
        }
    }

    /**
     * 解析并校验元信息：占位值（Unknown Artist / 未知 / - 等）视为缺失；
     * 若歌手缺失而曲目形如 "Artist - Title"，则尝试从中拆分补全。
     * 无法得到"歌手 + 曲目"这一对可用元信息时返回 null，调用方据此直接显示无歌词、不做任何搜索。
     */
    @Nullable
    private String[] resolveMetadata(@Nullable String artist, @NonNull String track) {
        String resolvedArtist = isPlaceholder(artist) ? "" : artist.trim();
        String resolvedTrack = track.trim();
        if (isPlaceholder(resolvedTrack)) {
            return null;
        }
        if (resolvedArtist.isEmpty()) {
            int idx = resolvedTrack.indexOf(" - ");
            if (idx > 0) {
                String left = resolvedTrack.substring(0, idx).trim();
                String right = resolvedTrack.substring(idx + 3).trim();
                if (!isPlaceholder(left) && !isPlaceholder(right)) {
                    resolvedArtist = left;
                    resolvedTrack = right;
                }
            }
        }
        if (isPlaceholder(resolvedArtist) || isPlaceholder(resolvedTrack)) {
            return null;
        }
        return new String[]{resolvedArtist, resolvedTrack};
    }

    /** 元信息是否为缺失/未知占位值（同时比对本地化的 Unknown 文案）。 */
    private boolean isPlaceholder(@Nullable String value) {
        if (LyricsMatcher.isUnknown(value)) {
            return true;
        }
        String trimmed = value.trim();
        return trimmed.equalsIgnoreCase(context.getString(R.string.unknown))
                || trimmed.equalsIgnoreCase(context.getString(R.string.unknown_artist))
                || trimmed.equalsIgnoreCase(context.getString(R.string.unknown_track));
    }

    /**
     * 电台元数据常有 "Track [Station]" "(Live)" 等污染，或 artist 与 track 同值，
     * 依次生成多个归一化查询组合提升命中率。
     */
    @NonNull
    private List<String[]> buildQueries(@NonNull String artist, @NonNull String track) {
        List<String[]> queries = new ArrayList<>();
        String cleanedTrack = removeBrackets(track);
        String cleanedArtist = removeBrackets(artist);

        if (!isPlaceholder(cleanedArtist) && !isPlaceholder(cleanedTrack)
                && !cleanedArtist.equalsIgnoreCase(cleanedTrack)) {
            queries.add(new String[]{cleanedArtist, cleanedTrack});
        }

        // track 常为 "Artist - Title" 形式，尝试拆分
        String splitArtist = cleanedArtist;
        String splitTrack = cleanedTrack;
        if (cleanedArtist.isEmpty() || cleanedArtist.equalsIgnoreCase(cleanedTrack)) {
            int idx = cleanedTrack.indexOf(" - ");
            if (idx > 0) {
                splitArtist = cleanedTrack.substring(0, idx).trim();
                splitTrack = cleanedTrack.substring(idx + 3).trim();
            }
        }
        String[] splitQuery = new String[]{splitArtist, splitTrack};
        if (!isPlaceholder(splitArtist) && !isPlaceholder(splitTrack)) {
            for (String[] q : queries) {
                if (q[0].equalsIgnoreCase(splitQuery[0]) && q[1].equalsIgnoreCase(splitQuery[1])) {
                    return queries;
                }
            }
            queries.add(splitQuery);
        }
        return queries;
    }

    @NonNull
    private String removeBrackets(@NonNull String input) {
        return input
                .replaceAll("\\(.*?\\)", "")
                .replaceAll("\\[.*?\\]", "")
                .replaceAll("\\{.*?\\}", "")
                .trim();
    }

    @NonNull
    private List<LyricsProvider> buildProviders(@NonNull OkHttpClient client) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        List<LyricsProvider> providers = new ArrayList<>();
        providers.add(new LrclibProvider(client, prefs.getString(PREF_LYRICS_LRCLIB_BASE_URL, "")));
        providers.add(new LrcApiProvider(client, prefs.getString(PREF_LYRICS_LRCPI_BASE_URL, "")));
        if (prefs.getBoolean(PREF_LYRICS_NETEASE_ENABLED, true)) {
            providers.add(new NetEaseProvider(client));
        }
        return providers;
    }

    @NonNull
    private CacheLookup getFromCache(@NonNull String artist, @NonNull String track) {
        try {
            RadioDroidDatabase db = RadioDroidDatabase.getDatabase(context);
            LyricsCacheEntry entry = db.lyricsCacheDao().getByKey(cacheKey(artist, track));
            if (entry == null) {
                return CacheLookup.MISS;
            }
            boolean negative = SOURCE_NONE.equals(entry.sourceId);
            long ttl = negative ? NEGATIVE_CACHE_TTL_MS : CACHE_TTL_MS;
            if (System.currentTimeMillis() - entry.fetchedAt > ttl) {
                return CacheLookup.MISS;
            }
            if (negative) {
                return CacheLookup.NEGATIVE;
            }
            return new CacheLookup(CacheStatus.POSITIVE, new LyricsResult(entry.artist, entry.track,
                    entry.albumName, entry.plainLyrics, entry.syncedLyrics, entry.instrumental, entry.sourceId));
        } catch (Exception e) {
            return CacheLookup.MISS;
        }
    }

    private void putToCache(@NonNull LyricsResult result, @NonNull String artist, @NonNull String track) {
        try {
            // 超长歌词只返回不落库，避免异常大行拖慢数据库
            if (isTooLarge(result.plainLyrics) || isTooLarge(result.syncedLyrics)) {
                return;
            }
            RadioDroidDatabase db = RadioDroidDatabase.getDatabase(context);
            db.lyricsCacheDao().insert(new LyricsCacheEntry(
                    cacheKey(artist, track),
                    result.artist, result.track, result.albumName,
                    result.plainLyrics, result.syncedLyrics,
                    result.instrumental, result.sourceId,
                    System.currentTimeMillis()));
            maybePruneCache(db);
        } catch (Exception e) {
            // 缓存失败不影响结果返回
        }
    }

    private void putNegativeToCache(@NonNull String artist, @NonNull String track) {
        try {
            RadioDroidDatabase db = RadioDroidDatabase.getDatabase(context);
            db.lyricsCacheDao().insert(new LyricsCacheEntry(
                    cacheKey(artist, track),
                    artist, track, null, null, null,
                    false, SOURCE_NONE,
                    System.currentTimeMillis()));
            maybePruneCache(db);
        } catch (Exception e) {
            // 缓存失败不影响结果返回
        }
    }

    /** 每写入若干条清理一次：删过期正向缓存，并把总行数收敛到上限，防止表无限增长。 */
    private void maybePruneCache(@NonNull RadioDroidDatabase db) {
        if (cacheWrites.incrementAndGet() % PRUNE_EVERY_N_WRITES != 0) {
            return;
        }
        try {
            db.lyricsCacheDao().deleteOlderThan(System.currentTimeMillis() - CACHE_TTL_MS);
            db.lyricsCacheDao().deleteOldestBeyond(MAX_CACHE_ROWS);
        } catch (Exception e) {
            // 清理失败不影响主流程
        }
    }

    private boolean isTooLarge(@Nullable String lyrics) {
        return lyrics != null && lyrics.length() > MAX_CACHED_LYRICS_CHARS;
    }

    @NonNull
    private String cacheKey(@NonNull String artist, @NonNull String track) {
        return CACHE_KEY_VERSION + artist.trim().toLowerCase(Locale.ROOT)
                + "|" + track.trim().toLowerCase(Locale.ROOT);
    }

    private void postFound(@NonNull Callback callback, @NonNull LyricsResult result) {
        mainHandler.post(() -> callback.onLyricsFound(result));
    }

    private void postNotFound(@NonNull Callback callback) {
        mainHandler.post(callback::onLyricsNotFound);
    }

    private void postPrefetch(@NonNull PrefetchCallback callback, @NonNull PrefetchState state) {
        mainHandler.post(() -> callback.onResult(state));
    }

    private enum CacheStatus {
        MISS,
        POSITIVE,
        NEGATIVE
    }

    private static final class CacheLookup {
        static final CacheLookup MISS = new CacheLookup(CacheStatus.MISS, null);
        static final CacheLookup NEGATIVE = new CacheLookup(CacheStatus.NEGATIVE, null);

        final CacheStatus status;
        @Nullable
        final LyricsResult result;

        CacheLookup(@NonNull CacheStatus status, @Nullable LyricsResult result) {
            this.status = status;
            this.result = result;
        }
    }

    private static final class FetchOutcome {
        @Nullable
        final LyricsResult result;
        final boolean transientError;

        FetchOutcome(@Nullable LyricsResult result, boolean transientError) {
            this.result = result;
            this.transientError = transientError;
        }
    }

    private static final class SharedRequest {
        final String key;
        final String artist;
        final String track;
        @Nullable
        final Integer duration;
        final List<Callback> manualCallbacks = new CopyOnWriteArrayList<>();
        final List<PrefetchCallback> prefetchCallbacks = new CopyOnWriteArrayList<>();
        final AtomicBoolean started = new AtomicBoolean(false);
        volatile boolean completed;
        volatile boolean cancelled;
        volatile boolean bypassNegativeCache;
        @Nullable
        volatile OkHttpClient activeClient;

        SharedRequest(@NonNull String key, @NonNull String artist, @NonNull String track,
                      @Nullable Integer duration) {
            this.key = key;
            this.artist = artist;
            this.track = track;
            this.duration = duration;
        }
    }

    private final class Handle implements PrefetchHandle {
        private final SharedRequest request;
        @Nullable
        private final PrefetchCallback prefetchCallback;

        Handle(@NonNull SharedRequest request, @Nullable PrefetchCallback prefetchCallback) {
            this.request = request;
            this.prefetchCallback = prefetchCallback;
        }

        @Override
        public void cancel() {
            synchronized (sharedRequests) {
                if (request.completed) {
                    return;
                }
                request.prefetchCallbacks.remove(prefetchCallback);
                if (request.prefetchCallbacks.isEmpty() && request.manualCallbacks.isEmpty()) {
                    request.cancelled = true;
                    sharedRequests.remove(request.key, request);
                }
            }
            if (request.cancelled) {
                OkHttpClient client = request.activeClient;
                if (client != null) {
                    client.dispatcher().cancelAll();
                }
            }
        }
    }
}

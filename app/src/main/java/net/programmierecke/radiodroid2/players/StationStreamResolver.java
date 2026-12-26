package net.programmierecke.radiodroid2.players;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.playlist.PlaylistParser;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationUuidAliases;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 静态保存的电台流地址在源站迁移/失效后的通用解析（不针对任何具体电台厂商）。
 *
 * <p>只在两种兜底时机调用，不影响正常电台起播性能：</p>
 * <ul>
 *   <li>播放失败（403/404/410、内容类型不合法、容器解析失败等）；</li>
 *   <li>源站持续亏速（到达码率长期低于名义码率）时的本地备用流切换。</li>
 * </ul>
 *
 * <p>解析顺序：本地已保存电台（UUID/别名）→ 本地同名 HLS/备用变体 → 远端数据库按 UUID 刷新
 * → 失败地址探测（重定向 / Content-Type / m3u / pls / HLS 识别）。全程不抓取 HTML 页面猜地址。</p>
 */
public final class StationStreamResolver {

    private static final String TAG = "StationStreamResolver";
    private static final int PROBE_MAX_BYTES = 8192;
    private static final int REMOTE_TIMEOUT_SECONDS = 6;
    private static final Pattern SUFFIX_PATTERN =
            Pattern.compile("\\s*[(（\\[【][^)）\\]】]{0,24}[)）\\]】]\\s*$");
    private static final Pattern URL_KBPS_PATTERN =
            Pattern.compile("(?i)/(\\d{1,3})k(?=[./_?]|$)");

    private StationStreamResolver() {
    }

    public static final class ResolvedStream {
        public final String url;
        public final boolean hls;

        public ResolvedStream(@NonNull String url, boolean hls) {
            this.url = url;
            this.hls = hls;
        }

        @Override
        public String toString() {
            return "ResolvedStream{url='" + url + "', hls=" + hls + "}";
        }
    }

    /**
     * 播放失败后的远端/探测解析。先查本地库（快且零网络），再查远端数据库与失败地址本身。
     *
     * @param failedHttpCode 失败时的 HTTP 状态码，0 表示非 HTTP 错误
     */
    @Nullable
    public static ResolvedStream resolveOnFailure(@NonNull Context context,
                                                  @NonNull OkHttpClient httpClient,
                                                  @NonNull String failedUrl,
                                                  @Nullable String stationUuid,
                                                  int failedHttpCode) {
        Context appContext = context.getApplicationContext();

        ResolvedStream local = resolveLocalDatabase(appContext, failedUrl, stationUuid);
        if (local != null) {
            Log.i(TAG, "Failure fallback resolved from local database: " + local);
            return local;
        }

        // 404/410 说明旧地址本身已不存在，继续探测同一地址没有意义
        if (failedHttpCode != 404 && failedHttpCode != 410 && failedHttpCode != 403) {
            ResolvedStream probed = probeUrl(httpClient, failedUrl);
            if (probed != null) {
                Log.i(TAG, "Failure fallback resolved by probing failed URL: " + probed);
                return probed;
            }
        }

        ResolvedStream remote = resolveRemoteByUuid(appContext, httpClient, failedUrl, stationUuid);
        if (remote != null) {
            Log.i(TAG, "Failure fallback resolved from remote database: " + remote);
            return remote;
        }
        return null;
    }

    /**
     * 源站持续亏速时只查本地数据库（不发起任何网络请求），尝试切换到同名带后缀的 HLS/AAC 备用变体。
     */
    @Nullable
    public static ResolvedStream resolveLocalFallback(@NonNull Context context,
                                                      @NonNull String currentUrl,
                                                      @Nullable String stationUuid) {
        return resolveLocalDatabase(context.getApplicationContext(), currentUrl, stationUuid);
    }

    @Nullable
    private static ResolvedStream resolveLocalDatabase(@NonNull Context appContext,
                                                       @NonNull String currentUrl,
                                                       @Nullable String stationUuid) {
        if (TextUtils.isEmpty(stationUuid)) {
            return null;
        }
        try {
            RadioStationRepository repository = RadioStationRepository.getInstance(appContext);
            String uuid = StationUuidAliases.resolve(appContext, stationUuid);
            DataRadioStation localStation = TextUtils.isEmpty(uuid) ? null : repository.getStationByUuid(uuid);
            if (localStation == null) {
                return null;
            }

            // 1) 同一 UUID 在本地数据库里已有更新地址
            if (!TextUtils.isEmpty(localStation.StreamUrl) && !sameUrl(localStation.StreamUrl, currentUrl)) {
                return new ResolvedStream(localStation.StreamUrl,
                        localStation.Hls || Utils.urlIndicatesHlsStream(localStation.StreamUrl));
            }

            // 2) 本地数据库里存在同名备用变体，例如 “XX台(AAC)” / “XX台（HLS）”
            DataRadioStation alternative = findLocalAlternative(repository, localStation, currentUrl);
            if (alternative != null) {
                return new ResolvedStream(alternative.StreamUrl,
                        alternative.Hls || Utils.urlIndicatesHlsStream(alternative.StreamUrl));
            }
        } catch (Exception e) {
            Log.w(TAG, "Local alternative resolution failed: " + e.getMessage());
        }
        return null;
    }

    @Nullable
    private static DataRadioStation findLocalAlternative(@NonNull RadioStationRepository repository,
                                                         @NonNull DataRadioStation station,
                                                         @NonNull String currentUrl) {
        if (TextUtils.isEmpty(station.Name)) {
            return null;
        }
        String baseName = stripSuffix(station.Name);
        if (TextUtils.isEmpty(baseName)) {
            return null;
        }
        List<DataRadioStation> candidates;
        try {
            candidates = repository.getStationsByRawNamePrefix(baseName);
        } catch (Exception e) {
            return null;
        }
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        String normalizedBase = normalizeBaseName(baseName);
        DataRadioStation best = null;
        long bestScore = Long.MIN_VALUE;
        for (DataRadioStation candidate : candidates) {
            if (candidate == null || TextUtils.isEmpty(candidate.StreamUrl)) {
                continue;
            }
            if (sameUrl(candidate.StreamUrl, currentUrl)) {
                continue;
            }
            if (!normalizedBase.equals(normalizeBaseName(candidate.Name))) {
                continue;
            }
            boolean hls = candidate.Hls || Utils.urlIndicatesHlsStream(candidate.StreamUrl);
            // 亏速/解析兜底优先切到 HLS 备用流，其次比较 URL 里可识别的码率（64k 优于 24k）
            long score = (hls ? 1_000_000_000L : 0L)
                    + (long) extractUrlKbps(candidate.StreamUrl) * 10_000L
                    + (candidate.Working ? 1_000L : 0L)
                    + Math.min(Math.max(candidate.Bitrate, 0), 999);
            if (best == null || score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    @Nullable
    private static ResolvedStream resolveRemoteByUuid(@NonNull Context appContext,
                                                      @NonNull OkHttpClient httpClient,
                                                      @NonNull String failedUrl,
                                                      @Nullable String stationUuid) {
        if (TextUtils.isEmpty(stationUuid)) {
            return null;
        }
        try {
            OkHttpClient client = httpClient.newBuilder()
                    .connectTimeout(REMOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .readTimeout(REMOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build();
            DataRadioStation remote = Utils.getStationByUuid(client, appContext, stationUuid);
            if (remote != null && !TextUtils.isEmpty(remote.StreamUrl)
                    && !sameUrl(remote.StreamUrl, failedUrl)) {
                return new ResolvedStream(remote.StreamUrl,
                        remote.Hls || Utils.urlIndicatesHlsStream(remote.StreamUrl));
            }
        } catch (Exception e) {
            Log.w(TAG, "Remote station refresh failed: " + e.getMessage());
        }
        return null;
    }

    /**
     * 探测一个仍能返回内容的地址：跟随重定向拿到最终地址，按响应头/内容识别 HLS 或 PLS/M3U 播放列表。
     * 返回 null 表示无可用的新地址（或本来就不是播放列表，例如普通音频流）。
     */
    @Nullable
    private static ResolvedStream probeUrl(@NonNull OkHttpClient httpClient, @NonNull String url) {
        OkHttpClient client = httpClient.newBuilder()
                .connectTimeout(REMOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(REMOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build();
        Request request;
        try {
            request = new Request.Builder()
                    .url(url)
                    .header("Range", "bytes=0-" + (PROBE_MAX_BYTES - 1))
                    .build();
        } catch (Exception e) {
            return null;
        }
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                return null;
            }
            String finalUrl = response.request().url().toString();
            boolean hlsByFinalUrl = Utils.urlIndicatesHlsStream(finalUrl);
            ResponseBody body = response.body();
            if (body == null) {
                return sameUrl(finalUrl, url) ? null : new ResolvedStream(finalUrl, hlsByFinalUrl);
            }
            String contentType = body.contentType() != null ? body.contentType().toString().toLowerCase(Locale.ROOT) : "";
            // HTML（错误页/门户页）不猜测地址，避免误把网页当流地址
            if (contentType.contains("text/html")) {
                return null;
            }
            boolean mpegUrlType = contentType.contains("mpegurl") || contentType.contains("m3u");
            if (!sameUrl(finalUrl, url)) {
                // 重定向到了新地址：直接交给播放器重试（内容类型是否 HLS 由响应头/后缀判断）
                return new ResolvedStream(finalUrl, hlsByFinalUrl || mpegUrlType);
            }
            if (contentType.startsWith("audio/") && !mpegUrlType) {
                // 返回的仍是普通音频流（地址未变），无需读取正文探测
                return null;
            }
            okio.BufferedSource source = body.source();
            source.request(PROBE_MAX_BYTES);
            okio.Buffer buffer = source.buffer().clone();
            String text = buffer.readString(Math.min(buffer.size(), PROBE_MAX_BYTES),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            boolean bodyIsM3u = text.startsWith("#EXTM3U");
            boolean bodyIsPls = text.toLowerCase(Locale.ROOT).startsWith("[playlist]");
            if (mpegUrlType || bodyIsM3u) {
                if (text.contains("#EXT-X-") || hlsByFinalUrl || mpegUrlType) {
                    return new ResolvedStream(finalUrl, true);
                }
                String entry = firstPlaylistEntry(parseM3uEntries(text), finalUrl);
                if (entry != null && !sameUrl(entry, url)) {
                    return new ResolvedStream(entry, Utils.urlIndicatesHlsStream(entry));
                }
            } else if (bodyIsPls) {
                String entry = firstPlaylistEntry(PlaylistParser.parsePls(text), finalUrl);
                if (entry != null && !sameUrl(entry, url)) {
                    return new ResolvedStream(entry, Utils.urlIndicatesHlsStream(entry));
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Probe failed for " + url + ": " + e.getMessage());
        }
        return null;
    }

    /** 解析 M3U 条目（保留相对地址，交给调用方按 baseUrl 补全） */
    @NonNull
    private static List<String> parseM3uEntries(@NonNull String content) {
        List<String> result = new java.util.ArrayList<>();
        for (String rawLine : content.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            result.add(line);
        }
        return result;
    }

    @Nullable
    private static String firstPlaylistEntry(@NonNull List<String> entries, @NonNull String baseUrl) {
        for (String entry : entries) {
            if (TextUtils.isEmpty(entry)) {
                continue;
            }
            if (entry.startsWith("http://") || entry.startsWith("https://")) {
                return entry;
            }
            HttpUrl base = HttpUrl.parse(baseUrl);
            if (base != null) {
                HttpUrl resolved = base.resolve(entry);
                if (resolved != null) {
                    return resolved.toString();
                }
            }
        }
        return null;
    }

    /** 去掉电台名末尾的括号后缀，用于匹配同名备用变体；保留原始大小写与空格。 */
    @NonNull
    static String stripSuffix(@Nullable String name) {
        if (name == null) {
            return "";
        }
        String result = name.trim();
        while (true) {
            Matcher matcher = SUFFIX_PATTERN.matcher(result);
            if (!matcher.find()) {
                break;
            }
            String next = result.substring(0, matcher.start()).trim();
            if (next.isEmpty()) {
                break;
            }
            result = next;
        }
        return result;
    }

    @NonNull
    static String normalizeBaseName(@Nullable String name) {
        String stripped = stripSuffix(name);
        return stripped.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    public static int extractUrlKbps(@Nullable String url) {
        if (url == null) {
            return 0;
        }
        Matcher matcher = URL_KBPS_PATTERN.matcher(url);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    public static boolean sameUrl(@Nullable String a, @Nullable String b) {
        return a != null && b != null && a.trim().equals(b.trim());
    }
}

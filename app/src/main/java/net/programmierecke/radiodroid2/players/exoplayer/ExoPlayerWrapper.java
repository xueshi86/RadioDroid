package net.programmierecke.radiodroid2.players.exoplayer;


import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.OptIn;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.C;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Metadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.extractor.metadata.icy.IcyHeaders;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import androidx.media3.extractor.metadata.id3.Id3Frame;
import androidx.media3.extractor.metadata.vorbis.VorbisComment;

import java.io.ByteArrayOutputStream;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.PlayerWrapper;
import net.programmierecke.radiodroid2.players.StationStreamResolver;
import net.programmierecke.radiodroid2.players.adaptive.AdaptiveBufferController;
import net.programmierecke.radiodroid2.players.adaptive.AdaptiveParams;
import net.programmierecke.radiodroid2.recording.RecordableListener;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.utils.BackgroundTask;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import okhttp3.OkHttpClient;

// 本类使用 Media3 标记 @UnstableApi 的底层 API（数据源/编解码器选择/事件线程等），
// 媒体3 官方对 unstable API 的语义在 patch 版本间相对稳定；以 @OptIn 显式声明依赖
@OptIn(markerClass = UnstableApi.class)
public class ExoPlayerWrapper implements PlayerWrapper, IcyDataSource.IcyDataSourceListener, Player.Listener {

    final private String TAG = "ExoPlayerWrapper";

    private ExoPlayer player;
    private PlayListener stateListener;

    private int playSessionId;

    private String streamUrl;
    /** Vorbis 元数据同值去重标记（换台时重置） */
    private String lastVorbisTitle;

    private DefaultBandwidthMeter bandwidthMeter;

    /** 上一会话观测到的音频码率，作为新会话的码率先验；不落盘 */
    private int lastKnownBitrateBps = 0;

    /** 重建播放器时需要复用的会话参数 */
    private OkHttpClient lastHttpClient;
    private String lastStationUuid = "";
    /** 用于日志输出的上次自适应缓冲目标，避免每 2 秒重复刷日志 */
    private int lastLoggedCushionTargetMs;

    /** 本次会话是否已尝试过静态地址的通用兜底解析（失败/亏速触发，每会话最多一次，防循环） */
    private boolean fallbackResolutionAttempted;

    private volatile RecordableListener recordableListener;

    private long totalTransferredBytes;
    /** 播放线程累加、主线程周期读取用于到达码率估算，需保证可见性 */
    private volatile long currentPlaybackTransferredBytes;

    private boolean isHls;
    private boolean isPlayingFlag;
    private String streamContentType;

    /** 最近一次 HLS 媒体分片（非播放列表）请求的地址与响应类型，用于推断录音文件扩展名 */
    private String hlsSegmentUri;
    private String hlsSegmentContentType;

    /** 当前请求的首个字节是否尚未到达，用于识别 HLS 分片边界 */
    private boolean requestFirstBytesPending;

    /** HLS 录音是否正在等待分片边界（丢弃当前分片的残余部分，从下一分片起点开始录） */
    private boolean recordingAwaitingSegmentStart;

    private Handler playerThreadHandler;

    private Context context;
    private MediaSource audioSource;

    /** 会话级自适应缓冲控制器：不落盘、不记忆，换台即重置 */
    private final AdaptiveBufferController adaptiveController = new AdaptiveBufferController();

    /**
     * 解码器看门狗：硬件解码器偶发「只吃缓冲不吐 PCM」（如部分骁龙设备上的
     * c2.qti.aac.hw.decoder），表现为缓冲持续增长、位置始终不动、完全无声。
     * 这类故障不能靠选择阶段预判，只能在播放阶段识别后，**仅对本次会话**改用软件解码器
     * 重建一次播放器；识别不出来就继续用硬件解码（省电、延迟低）。
     */
    /** 缓冲充足（≥2.5 秒）却位置不动，说明数据没问题、卡在解码/输出 */
    private static final long DECODER_WATCHDOG_MIN_BUFFER_MS = 2_500L;
    /** 位置冻结持续该时长才判定为解码器卡死（起播正常解码会在 1~2 秒内出 PCM） */
    private static final long DECODER_WATCHDOG_FROZEN_MS = 4_000L;
    /**
     * 判定「本机该编码硬解不可用」所需的最低缓冲量：比触发回退的门槛更高，
     * 只有在数据非常充足、位置依然冻结时才把这台设备的该编码记进黑名单，
     * 避免把一次慢起播误判成硬解不可用。
     */
    private static final long DECODER_WATCHDOG_BLACKLIST_MIN_BUFFER_MS = 5_000L;
    /** 本会话已因解码器卡死切到软件解码（避免反复重建） */
    private boolean audioSoftwareFallbackActive;
    /** 本次会话因「本机该编码硬解不可用」的记忆而直接走软件解码的编码集合 */
    @NonNull
    private Set<String> sessionSoftwareOnlyAudioMimeTypes = Collections.emptySet();
    private boolean decoderWatchdogFired;
    private long watchdogLastPositionMs = -1L;
    private long watchdogFrozenSince;

    private Runnable fullStopTask;
    // 兜底轮询：STATE_READY 回调可能延迟/丢失（旧 Android 或特殊流），
    // 轮询检查播放器实际状态，READY 时补发 Playing 通知，避免"缓冲完成却一直静音"
    private Runnable readyPollRunnable;
    private int readyPollTries;

    // 音量渐入由 PlayerService 统一控制，ExoPlayerWrapper 只负责静音启动

    /**
     * 网络恢复监听：播放中断（fullStopTask 挂起）后网络重新可用时恢复播放。
     * CONNECTIVITY_ACTION 广播自 API 24 起仅对已过时的注册方式投递且不可靠，
     * 统一改用 NetworkCallback（API 21+），回调固定在主线程执行。
     */
    private ConnectivityManager.NetworkCallback networkMonitorCallback;

    private void registerNetworkMonitor(Context context) {
        if (networkMonitorCallback != null) {
            return;
        }
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return;
        }
        networkMonitorCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                adaptiveController.onConnectivityChanged(true);
                if (playerThreadHandler == null) {
                    playerThreadHandler = new Handler(Looper.getMainLooper());
                }
                // 网络回调运行在 ConnectivityThread，播放器只能在应用主线程访问，
                // 必须切回主线程，否则会抛 "Player is accessed on the wrong thread" 崩溃
                playerThreadHandler.post(() -> {
                    if (player == null || audioSource == null) {
                        return;
                    }
                    // registerNetworkCallback 注册后会立即回报一次当前网络，起播/正常播放
                    // 期间也会走到这里。此时绝不能重新 setMediaSource/prepare：起播阶段重复
                    // prepare 会重新配置解码器，硬件解码器（如 c2.qti.aac.hw.decoder）会在
                    // 收到几帧后停住不再吐 PCM——正是「有缓冲、无声音、位置不动」的来源。
                    if (fullStopTask == null) {
                        return;
                    }
                    Log.i(TAG, "Regained connection, resume without dropping buffer if possible.");
                    cancelStopTask();
                    // 优先从现有缓冲续播：直接重连会把已蓄的缓冲全部丢弃，
                    // 造成“网络刚恢复又断一次”的体验倒退。
                    player.setPlayWhenReady(true);
                    if (player.getPlaybackState() == Player.STATE_IDLE
                            || getBufferedMs() < 1000L) {
                        player.setMediaSource(audioSource);
                        player.prepare();
                        player.setPlayWhenReady(true);
                    }
                    startReadyPolling(playSessionId);
                });
            }

            @Override
            public void onLost(@NonNull Network network) {
                adaptiveController.onConnectivityChanged(false);
            }
        };
        // 两参版本 API 21+ 即可用（三参 Handler 重载为 API 26+），回调默认经主线程 Handler 派发
        cm.registerNetworkCallback(
                new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build(),
                networkMonitorCallback);
    }

    private void unregisterNetworkMonitor(Context context) {
        if (networkMonitorCallback != null) {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                cm.unregisterNetworkCallback(networkMonitorCallback);
            }
            networkMonitorCallback = null;
        }
    }

    @Override
    public void playRemote(@NonNull OkHttpClient httpClient, @NonNull String streamUrl, @NonNull Context context, boolean isAlarm) {
        playRemote(httpClient, streamUrl, context, isAlarm, "");
    }

    @Override
    public void playRemote(@NonNull OkHttpClient httpClient, @NonNull String streamUrl, @NonNull Context context, boolean isAlarm, @NonNull String stationUuid) {
        playRemoteInternal(httpClient, streamUrl, context, isAlarm, stationUuid, false, false);
    }

    /**
     * @param isFallbackRetry true 表示本次是通用地址解析后的重试，不再重置「已兜底」标记，避免无限重试
     * @param forceHls        解析结果明确为 HLS 时强制按 HLS 加载（兼容无 .m3u8 后缀的动态地址）
     */
    private void playRemoteInternal(@NonNull OkHttpClient httpClient, @NonNull String streamUrl,
                                    @NonNull Context context, boolean isAlarm, @NonNull String stationUuid,
                                    boolean isFallbackRetry, boolean forceHls) {
        if (!isFallbackRetry) {
            fallbackResolutionAttempted = false;
        }
        // I don't know why, but it is still possible that streamUrl is null,
        // I still get exceptions from this from google
        if (!streamUrl.equals(this.streamUrl)) {
            currentPlaybackTransferredBytes = 0;
            // 新电台不复用上一台的码率先验，避免源站速度判定拿错名义码率
            lastKnownBitrateBps = 0;
        }

        this.context = context;
        this.streamUrl = streamUrl;
        // 换台时重置 Vorbis 去重标记，避免新台首条同值曲目被吞
        lastVorbisTitle = null;

        cancelStopTask();
        cancelPlaybackDelay();

        if (playerThreadHandler == null) {
            playerThreadHandler = new Handler(Looper.getMainLooper());
        }

        final int sessionId = ++playSessionId;

        stateListener.onStateChanged(PlayState.PrePlaying);

        // 优雅释放旧播放器：先静音并停止渲染，延迟释放避免 AudioTrack 硬件撕裂爆音
        if (player != null) {
            player.setVolume(0f);
            player.setPlayWhenReady(false);
            final ExoPlayer oldPlayer = player;
            player = null;
            playerThreadHandler.postDelayed(() -> {
                oldPlayer.stop();
                oldPlayer.release();
            }, 100);
        }

        // 会话级自适应缓冲：不读偏好、不记忆；先验只取当前设备/网络条件
        isHls = forceHls || Utils.urlIndicatesHlsStream(streamUrl);
        boolean lowRam = isLowRamDevice();
        boolean metered = isMeteredNetwork();
        boolean bluetooth = isBluetoothOutput();
        // 名义码率先验：优先用上一会话实测到的格式码率，否则从地址中的 64k/128k 标记推断
        int bitrateHintBps = lastKnownBitrateBps > 0
                ? lastKnownBitrateBps
                : StationStreamResolver.extractUrlKbps(streamUrl) * 1000;
        adaptiveController.onSessionStart(lowRam, metered, bluetooth, isHls, bitrateHintBps);
        // 解码器看门狗按会话重置：换台后重新信任硬件解码器
        audioSoftwareFallbackActive = false;
        decoderWatchdogFired = false;
        watchdogLastPositionMs = -1L;
        watchdogFrozenSince = 0L;
        Log.i(TAG, "playRemote: adaptive session start, hls=" + isHls + ", lowRam=" + lowRam
                + ", metered=" + metered + ", bluetooth=" + bluetooth
                + ", params=" + adaptiveController.buildParams());

        this.lastHttpClient = httpClient;
        this.lastStationUuid = stationUuid;
        this.lastLoggedCushionTargetMs = 0;

        createAndPreparePlayer(httpClient, stationUuid, sessionId, adaptiveController.buildParams());

        registerNetworkMonitor(context);
        startAdaptiveTicking();

        // State changed will be called when audio session id is available.
    }

    /**
     * 构建并准备播放器。LoadControl 支持运行期动态调整缓冲阈值，
     * 因此自适应蓄缓冲不需要通过重建播放器实现。
     */
    private void createAndPreparePlayer(OkHttpClient httpClient, String stationUuid,
                                        int sessionId, AdaptiveParams params) {
        Log.i(TAG, "LoadControl buffer: min=" + params.minBufferMs + "ms, max="
                + params.maxBufferMs + "ms, start=" + params.bufferForPlaybackMs
                + "ms, rebuffer=" + params.bufferForPlaybackAfterRebufferMs + "ms");
        AdaptiveLoadControl loadControl = new AdaptiveLoadControl(adaptiveController, params);

        // 解码优化（均可回退到历史行为）：
        //  - 硬解优先：默认开启，硬件解码器排前，初始化失败由 ExoPlayer 内建 fallback 自动换下一个候选；
        //  - 音频卸载：实验性开关，默认关闭，仅 Android 10+ 且用户手动开启时启用。
        // RenderersFactory 始终使用本项目的实现：它必须关掉系统 LoudnessCodecController，
        // 否则 Android 15+ 上每次停止播放都会泄漏一个解码器实例（详见 RadioRenderersFactory）。
        SharedPreferences prefsBuild =
                PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        boolean hardwareFirst = prefsBuild.getBoolean("settings_hardware_decoder_first", true);
        boolean loudnessLeveling = prefsBuild.getBoolean("settings_loudness_leveling", false);
        boolean audioOffload = prefsBuild.getBoolean("settings_audio_offload", false)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;

        // 响度均衡依赖解码链内的 AudioProcessor，而音频卸载把 PCM 直通硬件、处理器不会执行，
        // 二者互斥：开启响度均衡时强制关闭 offload（设置页有对应说明）
        if (loudnessLeveling && audioOffload) {
            audioOffload = false;
            Log.i(TAG, "Loudness leveling on: audio offload forced off (mutually exclusive)");
        }

        ExoPlayer.Builder playerBuilder = new ExoPlayer.Builder(context)
                .setLoadControl(loadControl);
        RadioRenderersFactory renderersFactory =
                new RadioRenderersFactory(context, stationUuid, loudnessLeveling);
        // 本机已确认硬解不可用的音频编码：命中即直接软件解码，不再先试硬件
        sessionSoftwareOnlyAudioMimeTypes = hardwareFirst
                ? DecoderCompatibilityStore.softwareOnlyAudioMimeTypes(context)
                : Collections.emptySet();
        // 用户关闭「硬解优先」时用系统默认顺序；看门狗回退优先于该设置，否则回退会失效
        if (hardwareFirst || audioSoftwareFallbackActive) {
            // 把「本机该编码硬解不可用」的记忆交给选择器：命中的编码直接走软件候选，
            // 不再每次起播都先试硬件、等看门狗超时后才回落（那会让每个同类电台白等数秒）
            renderersFactory.setMediaCodecSelector(audioSoftwareFallbackActive
                    ? HardwareFirstMediaCodecSelector.softwareAudioFirst()
                    : new HardwareFirstMediaCodecSelector(false, sessionSoftwareOnlyAudioMimeTypes));
            renderersFactory.setEnableDecoderFallback(true);
        }
        playerBuilder.setRenderersFactory(renderersFactory);
        player = playerBuilder.build();
        if (audioOffload) {
            // Media3 1.9+ 起 offload 改由 TrackSelectionParameters.AudioOffloadPreferences 控制
            player.setTrackSelectionParameters(
                    player.getTrackSelectionParameters().buildUpon()
                            .setAudioOffloadPreferences(
                                    new TrackSelectionParameters.AudioOffloadPreferences.Builder()
                                            .setAudioOffloadMode(
                                                    TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                                            .build())
                            .build());
        }
        Log.i(TAG, "Decoder config: hardwareFirst=" + hardwareFirst + ", audioOffload=" + audioOffload);
        // 启动阶段静音，避免 AudioTrack 初始化爆音；真正音量由 PlayerService 在 Playing 后设置
        player.setVolume(0f);
        // 闹钟与普通播放统一走 USAGE_MEDIA → STREAM_MUSIC，保证扬声器/有线/蓝牙都受系统媒体音量控制
        // handleAudioFocus=false：焦点由 PlayerService 统一申请，避免与闹钟逻辑冲突
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build(), false);

        player.addListener(this);
        player.addAnalyticsListener(new AnalyticEventListener(sessionId));

        if (playerThreadHandler == null) {
            playerThreadHandler = new Handler(Looper.getMainLooper());
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        final int retryTimeout = prefs.getInt("settings_retry_timeout", 10);
        final int retryDelay = prefs.getInt("settings_retry_delay", 100);

        if (bandwidthMeter == null) {
            // Media3 的 DefaultBandwidthMeter.Builder 需要 Context，惰性到首次播放创建
            bandwidthMeter = new DefaultBandwidthMeter.Builder(context.getApplicationContext()).build();
        }

        DataSource.Factory dataSourceFactory = new RadioDataSourceFactory(httpClient, bandwidthMeter, this, retryTimeout, retryDelay);
        // Produces Extractor instances for parsing the media data.
        if (!isHls) {
            audioSource = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(new CustomLoadErrorHandlingPolicy())
                    .createMediaSource(MediaItem.fromUri(Uri.parse(streamUrl)));
        } else {
            audioSource = new HlsMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(new CustomLoadErrorHandlingPolicy())
                    .createMediaSource(MediaItem.fromUri(Uri.parse(streamUrl)));
        }
        player.setMediaSource(audioSource);
        player.prepare();

        // 静音启动，渐入由 PlayerService 统一控制
        player.setVolume(0f);

        // 不再用墙钟等待模拟缓冲：起播门槛交给 ExoPlayer 的媒体时长阈值（bufferForPlaybackMs），
        // 韧性由后台缓冲增长与重缓冲阈值承担，避免“网络再好也要干等 10/30 秒”。
        player.setPlayWhenReady(true);
        // 兜底轮询：STATE_READY 回调可能延迟/丢失（旧 Android 或特殊流），READY 时补发 Playing，
        // 避免"缓冲完成却一直静音"。
        startReadyPolling(sessionId);
    }

    private boolean isLowRamDevice() {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        return am != null && am.isLowRamDevice();
    }

    private boolean isMeteredNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isBluetoothOutput() {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return false;
            }
            for (android.media.AudioDeviceInfo device : am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = device.getType();
                if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    @Override
    public void pause() {
        Log.i(TAG, "Pause. Stopping exoplayer.");

        cancelStopTask();
        cancelPlaybackDelay();
        stopAdaptiveTicking();
        adaptiveController.onSessionEnd();

        if (player != null) {
            unregisterNetworkMonitor(context);
            player.stop();
            player.release();
            player = null;
        }
    }

    @Override
    public void stop() {
        Log.i(TAG, "Stopping exoplayer.");

        cancelStopTask();
        cancelPlaybackDelay();
        stopAdaptiveTicking();
        adaptiveController.onSessionEnd();

        if (player != null) {
            unregisterNetworkMonitor(context);
            player.stop();
            player.release();
            player = null;
        }

        stopRecording();

        // 这里不补发 Idle：内部停止（错误/放弃/断网超时）随后都会调用 onPlayerError，
        // RadioPlayer.onPlayerError() 会 pause() 把状态切到 Paused 并上报错误。
        // 若先发 Idle，PlayerService.onStateChanged(Idle) 会执行 stop() 并移除通知与媒体卡片，
        // 导致通过通知/媒体控制切到不可用电台后播放卡片整个消失。
        // 主动停止仍由 RadioPlayer.stop() 自己补发 Idle。
    }

    @Override
    public boolean isPlaying() {
        return player != null && isPlayingFlag;
    }

    @Override
    public long getBufferedMs() {
        if (player != null) {
            long bufferedMs = player.getBufferedPosition() - player.getCurrentPosition();
            return Math.max(0, bufferedMs);
        }

        return 0;
    }

    public void onBufferedTick(long bufferedMs) {
        if (checkDecoderWatchdog(bufferedMs)) {
            // 已触发重建：本次 tick 的旧实例判定没有意义
            return;
        }
        long positionMs = player != null ? player.getCurrentPosition() : 0L;
        adaptiveController.onBytesTransferred(currentPlaybackTransferredBytes);
        adaptiveController.onBufferTick(bufferedMs, positionMs);
        maybeFallbackOnUnderSpeed();
        int cushionTarget = adaptiveController.getCushionTargetMs();
        if (cushionTarget != lastLoggedCushionTargetMs) {
            lastLoggedCushionTargetMs = cushionTarget;
            Log.i(TAG, "Adaptive buffer target: " + cushionTarget + "ms, params="
                    + adaptiveController.buildParams());
        }
        // 长时间无数据且无可用恢复手段：上游已死，停止播放并提示，
        // 而不是维持「正在播放却无声」的假播放状态
        if (adaptiveController.consumeGiveUpRequest()) {
            Log.w(TAG, "Adaptive: unrecoverable buffering, giving up playback");
            stop();
            stateListener.onPlayerError(R.string.adaptive_station_unplayable);
        }
    }

    /**
     * 源站持续亏速时尝试本地备用流（只查本地数据库，不发起网络请求）。
     * 例如数据库里同时存在同名带 (AAC) / （HLS） 后缀的 HLS 变体时自动切换，避免继续在慢速旧静态流上卡顿。
     */
    private void maybeFallbackOnUnderSpeed() {
        if (fallbackResolutionAttempted || !adaptiveController.isUnderSpeed()) {
            return;
        }
        if (context == null || lastStationUuid == null || lastStationUuid.isEmpty()) {
            return;
        }
        fallbackResolutionAttempted = true;
        final int sessionId = playSessionId;
        final String currentUrl = streamUrl;
        final String uuid = lastStationUuid;
        final Context appContext = context.getApplicationContext();
        final boolean currentIsHls = isHls;
        Log.i(TAG, "Adaptive: under-speed detected, trying generic local fallback stream resolution");
        BackgroundTask.pool().execute(() -> {
            final StationStreamResolver.ResolvedStream resolved =
                    StationStreamResolver.resolveLocalFallback(appContext, currentUrl, uuid);
            if (playerThreadHandler == null) {
                return;
            }
            playerThreadHandler.post(() -> {
                if (sessionId != playSessionId || player == null) {
                    return;
                }
                boolean usable = resolved != null
                        && !(StationStreamResolver.sameUrl(resolved.url, currentUrl) && resolved.hls == currentIsHls);
                if (!usable) {
                    Log.i(TAG, "No local alternative stream available for under-speed station");
                    return;
                }
                Log.i(TAG, "Adaptive: switching to local alternative stream: " + resolved);
                persistResolvedStreamUrl(appContext, uuid, resolved.url);
                playRemoteInternal(lastHttpClient, resolved.url, context, false, uuid, true, resolved.hls);
            });
        });
    }

    /**
     * 播放错误的通用地址兜底：仅对“地址失效/内容类型或容器不匹配”类错误尝试一次解析并重试，
     * 正常电台不会产生额外请求。
     */
    private boolean tryFallbackOnPlaybackError(@NonNull PlaybackException error) {
        if (fallbackResolutionAttempted || context == null || lastHttpClient == null
                || streamUrl == null || streamUrl.isEmpty()) {
            return false;
        }
        if (!isRecoverableStreamError(error) || !Utils.hasAnyConnection(context)) {
            return false;
        }
        fallbackResolutionAttempted = true;
        final int sessionId = playSessionId;
        final String failedUrl = streamUrl;
        final String uuid = lastStationUuid == null ? "" : lastStationUuid;
        final boolean failedHls = isHls;
        int httpCode = extractHttpResponseCode(error);
        if (httpCode == 0 && error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
            httpCode = 404;
        }
        final int failedHttpCode = httpCode;
        final Context appContext = context.getApplicationContext();
        final OkHttpClient client = lastHttpClient;
        Log.i(TAG, "Playback error looks like stale/invalid stream address (http=" + failedHttpCode
                + ", code=" + error.errorCode + "), trying generic resolution");
        BackgroundTask.pool().execute(() -> {
            final StationStreamResolver.ResolvedStream resolved =
                    StationStreamResolver.resolveOnFailure(appContext, client, failedUrl, uuid, failedHttpCode);
            if (playerThreadHandler == null) {
                return;
            }
            playerThreadHandler.post(() -> {
                if (sessionId != playSessionId) {
                    return;
                }
                boolean usable = resolved != null
                        && !(StationStreamResolver.sameUrl(resolved.url, failedUrl) && resolved.hls == failedHls);
                if (usable) {
                    Log.i(TAG, "Retrying playback with resolved stream: " + resolved);
                    persistResolvedStreamUrl(appContext, uuid, resolved.url);
                    playRemoteInternal(client, resolved.url, context, false, uuid, true, resolved.hls);
                } else {
                    failPlaybackAfterError();
                }
            });
        });
        return true;
    }

    private void failPlaybackAfterError() {
        if (fullStopTask != null) {
            cancelStopTask();
        }
        stop();
        stateListener.onPlayerError(R.string.error_play_stream);
    }

    /** 通用解析得到可播放的新地址后，回写收藏/历史快照，避免下次播放重复解析 */
    private void persistResolvedStreamUrl(@NonNull Context appContext, @Nullable String stationUuid, @NonNull String newUrl) {
        if (stationUuid == null || stationUuid.isEmpty()) {
            return;
        }
        try {
            RadioDroidApp app = (RadioDroidApp) appContext;
            app.getFavouriteManager().updateStreamUrlIfChanged(stationUuid, newUrl);
            app.getHistoryManager().updateStreamUrlIfChanged(stationUuid, newUrl);
        } catch (Exception e) {
            Log.w(TAG, "Failed to persist resolved stream URL: " + e.getMessage());
        }
    }

    private static boolean isRecoverableStreamError(@NonNull PlaybackException error) {
        switch (error.errorCode) {
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                return true;
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
            default:
                int code = extractHttpResponseCode(error);
                return code == 403 || code == 404 || code == 410;
        }
    }

    private static int extractHttpResponseCode(@Nullable Throwable throwable) {
        Throwable cause = throwable;
        while (cause != null) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                return ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            }
            cause = cause.getCause();
        }
        return 0;
    }

    /** 会话期间每 2 秒驱动一次自适应检测；暂停/停止后立即取消，不产生后台耗电 */
    private final Handler adaptiveTickHandler = new Handler(Looper.getMainLooper());
    private final Runnable adaptiveTick = new Runnable() {
        @Override
        public void run() {
            if (!adaptiveController.isSessionActive()) {
                return;
            }
            onBufferedTick(getBufferedMs());
            if (adaptiveController.isSessionActive()) {
                adaptiveTickHandler.postDelayed(this, 2000);
            }
        }
    };

    private void startAdaptiveTicking() {
        adaptiveTickHandler.removeCallbacks(adaptiveTick);
        adaptiveTickHandler.postDelayed(adaptiveTick, 2000);
    }

    private void stopAdaptiveTicking() {
        adaptiveTickHandler.removeCallbacks(adaptiveTick);
    }

    /**
     * 解码器看门狗：缓冲在涨（网络没问题）但播放位置长期不动，说明解码器不吐 PCM。
     * 命中后本会话改用软件解码器重建一次，恢复正常播放；未命中则继续使用硬件解码。
     *
     * @return true 表示已触发重建，调用方应放弃本次 tick 的后续判定
     */
    private boolean checkDecoderWatchdog(long bufferedMs) {
        if (decoderWatchdogFired || player == null) {
            return false;
        }
        if (bufferedMs < DECODER_WATCHDOG_MIN_BUFFER_MS) {
            // 缓冲都不够，位置不动是网络问题，不是解码器问题
            watchdogFrozenSince = 0L;
            return false;
        }
        final String audioMimeType = currentAudioMimeType();
        if (audioMimeType != null && sessionSoftwareOnlyAudioMimeTypes.contains(audioMimeType)) {
            // 本会话本来就在用软件解码（本机该编码硬解不可用），位置不动只可能是网络/流的问题，
            // 再判「硬件解码器卡死」只会多一次无意义的重建
            watchdogFrozenSince = 0L;
            return false;
        }
        final long positionMs = player.getCurrentPosition();
        final long now = SystemClock.elapsedRealtime();
        if (positionMs > watchdogLastPositionMs + 200L) {
            watchdogLastPositionMs = positionMs;
            watchdogFrozenSince = 0L;
            return false;
        }
        if (watchdogFrozenSince == 0L) {
            watchdogFrozenSince = now;
            return false;
        }
        if (now - watchdogFrozenSince < DECODER_WATCHDOG_FROZEN_MS) {
            return false;
        }

        decoderWatchdogFired = true;
        audioSoftwareFallbackActive = true;
        Log.w(TAG, "Decoder watchdog: buffered=" + bufferedMs + "ms but position frozen at "
                + positionMs + "ms for " + (now - watchdogFrozenSince) + "ms, "
                + "rebuilding this session with software audio decoder");
        // 数据非常充足却依然不吐 PCM：这不是网络问题，认定本机该编码硬解不可用。
        // 记住后，之后所有该编码的电台在创建解码器时就直接走软件解码，不再逐个电台试错。
        if (context != null && bufferedMs >= DECODER_WATCHDOG_BLACKLIST_MIN_BUFFER_MS) {
            DecoderCompatibilityStore.markHardwareBroken(context, audioMimeType);
        }
        rebuildPlayer();
        return true;
    }

    /** 当前选中音轨的编码格式（如 audio/mp4a-latm），用于按编码记住硬解不可用 */
    @Nullable
    private String currentAudioMimeType() {
        if (player == null) {
            return null;
        }
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) {
                    continue;
                }
                final Format format = group.getTrackFormat(i);
                if (format.sampleMimeType != null) {
                    return format.sampleMimeType;
                }
            }
        }
        return null;
    }

    /** 重建播放器（仅用于解码器看门狗回退、播放错误兜底与渐进流回到直播边缘） */
    private void rebuildPlayer() {
        if (player == null || playSessionId <= 0) {
            return;
        }
        final int sessionId = playSessionId;

        if (fullStopTask != null) {
            cancelStopTask();
        }

        player.setVolume(0f);
        player.setPlayWhenReady(false);
        final ExoPlayer oldPlayer = player;
        player = null;
        if (playerThreadHandler == null) {
            playerThreadHandler = new Handler(Looper.getMainLooper());
        }
        playerThreadHandler.postDelayed(() -> {
            oldPlayer.stop();
            oldPlayer.release();
        }, 100);

        adaptiveController.onPlayerRecreated();
        // 新实例的播放位置从头开始，看门狗的冻结计时必须重置
        watchdogLastPositionMs = -1L;
        watchdogFrozenSince = 0L;
        createAndPreparePlayer(lastHttpClient, lastStationUuid, sessionId, adaptiveController.buildParams());
        startReadyPolling(sessionId);
    }

    @Override
    public int getAdaptiveQualityCode() {
        switch (adaptiveController.getQuality()) {
            case GOOD:
                return 1;
            case FAIR:
                return 2;
            case POOR:
                return 3;
            case UNKNOWN:
            default:
                return 0;
        }
    }

    @Override
    public int getAdaptiveReasonCode() {
        return adaptiveController.getReason().ordinal();
    }

    @Override
    public boolean isAdaptivePulseActive() {
        return adaptiveController.isPulseActive();
    }

    @Override
    public int getAdaptiveCushionProgressMs() {
        return adaptiveController.getCushionProgressMs();
    }

    @Override
    public int getAdaptiveCushionTargetMs() {
        return adaptiveController.getCushionTargetMs();
    }

    @Override
    public void seekToLiveEdge() {
        if (player == null) {
            return;
        }
        // 回到直播边缘同时清空本会话学到的不稳定记忆，恢复低延迟基线
        adaptiveController.onSeekToLiveEdge();
        if (isHls) {
            player.seekToDefaultPosition();
            player.setPlayWhenReady(true);
        } else {
            // 渐进式直播流没有可 seek 的窗口，用一次受控重连回到直播边缘
            rebuildPlayer();
        }
    }

    @Override
    public int getAudioSessionId() {
        if (player != null) {
            return player.getAudioSessionId();
        }
        return 0;
    }

    @Override
    public long getTotalTransferredBytes() {
        return totalTransferredBytes;
    }

    @Override
    public long getCurrentPlaybackTransferredBytes() {
        return currentPlaybackTransferredBytes;
    }

    @Override
    public boolean isLocal() {
        return true;
    }

    @Override
    public void setVolume(float newVolume) {
        if (player != null) {
            player.setVolume(newVolume);
        }
    }

    @Override
    public void setStateListener(PlayListener listener) {
        stateListener = listener;
    }

    @Override
    public void onDataSourceConnected() {

    }

    @Override
    public void onDataSourceConnectionLost() {

    }

    @Override
    public void onMetadata(@NonNull Metadata metadata) {
        final int length = metadata.length();
        if (length > 0) {
            // Vorbis comment 为逐条键值对（TITLE/ARTIST 各一个 entry），先聚合再组合广播
            String vorbisTitle = null;
            String vorbisArtist = null;
            for (int i = 0; i < length; i++) {
                final Metadata.Entry entry = metadata.get(i);
                if (entry == null) {
                    continue;
                }
                if (entry instanceof IcyInfo) {
                    final IcyInfo icyInfo = ((IcyInfo) entry);
                    if (icyInfo.title != null) {
                        // 处理16字节块和填充问题
                        byte[] titleBytes = icyInfo.title.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
                        byte[] processedTitleBytes = processMetadataBlocks(titleBytes);

                        // 尝试使用多种编码方式解析元数据，以支持不同语言的字符集
                        String decodedTitle = decodeMetadataWithCharsetDetection(processedTitleBytes);

                        // 如果解码后仍包含问号，尝试额外的解码方法
                        if (decodedTitle.contains("?")) {
                            String alternativeDecodedTitle = tryAlternativeDecoding(icyInfo.title);
                            if (!alternativeDecodedTitle.equals(decodedTitle)) {
                                decodedTitle = alternativeDecodedTitle;
                            }
                        }

                        Map<String, String> rawMetadata = new HashMap<String, String>();
                        rawMetadata.put("StreamTitle", decodedTitle);
                        StreamLiveInfo streamLiveInfo = new StreamLiveInfo(rawMetadata);
                        onDataSourceStreamLiveInfo(streamLiveInfo);
                    }
                } else if (entry instanceof IcyHeaders) {
                    final IcyHeaders icyHeaders = ((IcyHeaders) entry);
                    onDataSourceShoutcastInfo(new ShoutcastInfo(icyHeaders));
                } else if (entry instanceof VorbisComment) {
                    // Ogg Vorbis/Opus 流元数据（Vorbis comment 键值对，TITLE/ARTIST 各为独立 entry）
                    final VorbisComment vorbisComment = ((VorbisComment) entry);
                    if ("TITLE".equalsIgnoreCase(vorbisComment.key) && vorbisTitle == null) {
                        vorbisTitle = vorbisComment.value;
                    } else if ("ARTIST".equalsIgnoreCase(vorbisComment.key) && vorbisArtist == null) {
                        vorbisArtist = vorbisComment.value;
                    }
                } else if (entry instanceof Id3Frame) {
                    final Id3Frame id3Frame = ((Id3Frame) entry);
                }
            }

            if (vorbisTitle != null || vorbisArtist != null) {
                String combined;
                if (vorbisTitle != null && !vorbisTitle.isEmpty() && vorbisArtist != null && !vorbisArtist.isEmpty()) {
                    combined = vorbisArtist + " - " + vorbisTitle;
                } else if (vorbisTitle != null && !vorbisTitle.isEmpty()) {
                    combined = vorbisTitle;
                } else if (vorbisArtist != null && !vorbisArtist.isEmpty()) {
                    combined = vorbisArtist;
                } else {
                    combined = "";
                }
                if (!combined.isEmpty() && !combined.equals(lastVorbisTitle)) {
                    // 同值去重：相同曲目不重复广播，防通知/曲目历史高频写入
                    lastVorbisTitle = combined;
                    Map<String, String> rawMetadata = new HashMap<String, String>();
                    rawMetadata.put("StreamTitle", combined);
                    StreamLiveInfo streamLiveInfo = new StreamLiveInfo(rawMetadata);
                    onDataSourceStreamLiveInfo(streamLiveInfo);
                    Log.d(TAG, "VorbisComment metadata: " + combined);
                }
            }
        }
    }

    @Override
    public void onDataSourceConnectionLostIrrecoverably() {
        Log.i(TAG, "Connection lost irrecoverably.");
    }

    void resumeWhenNetworkConnected() {
        playerThreadHandler.post(() -> {
            SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
            int resumeWithin = sharedPref.getInt("settings_resume_within", 60);
            if (resumeWithin > 0) {

                // We want user to be able to paused during connection loss.
                // TODO: Find a way to notify user that even if current state is Playing
                //       we are actually trying to reconnect.
                //stateListener.onStateChanged(PlayState.Paused);

                cancelStopTask();

                fullStopTask = () -> {
                    stop();
                    stateListener.onPlayerError(R.string.giving_up_resume);

                    ExoPlayerWrapper.this.fullStopTask = null;
                };
                playerThreadHandler.postDelayed(fullStopTask, resumeWithin * 1000L);

                stateListener.onPlayerWarning(R.string.warning_no_network_trying_resume);
            } else {
                stop();

                stateListener.onPlayerError(R.string.error_stream_reconnect_timeout);
            }
        });
    }

    @Override
    public void onDataSourceShoutcastInfo(@Nullable ShoutcastInfo shoutcastInfo) {
        if (shoutcastInfo != null && shoutcastInfo.bitrate > 0) {
            // 响应头 icy-br 为 kbps，Media3 IcyHeaders 路径已是 bps；统一换算为 bps
            int bitrateBps = shoutcastInfo.bitrate >= 8000
                    ? shoutcastInfo.bitrate : shoutcastInfo.bitrate * 1000;
            lastKnownBitrateBps = bitrateBps;
            adaptiveController.onAudioBitrate(bitrateBps);
        }
        stateListener.onDataSourceShoutcastInfo(shoutcastInfo, false);
    }

    @Override
    public void onDataSourceStreamLiveInfo(StreamLiveInfo streamLiveInfo) {
        stateListener.onDataSourceStreamLiveInfo(streamLiveInfo);
    }

    private boolean recordableListenerNullLogged;

    @Override
    public void onDataSourceBytesRead(byte[] buffer, int offset, int length) {
        totalTransferredBytes += length;
        currentPlaybackTransferredBytes += length;
        if (length > 0) {
            adaptiveController.onDataArrived();
        }

        // 本次请求的首个字节即为新请求（HLS 分片）的起点
        final boolean startsNewRequest = requestFirstBytesPending;
        requestFirstBytesPending = false;

        if (recordingAwaitingSegmentStart) {
            if (!startsNewRequest) {
                // 仍处于开始录音时那个分片的中间：丢弃，等到下一个分片起点再录
                return;
            }
            recordingAwaitingSegmentStart = false;
        }

        RecordableListener listener = recordableListener;
        if (listener != null) {
            listener.onBytesAvailable(buffer, offset, length);
        } else {
            if (!recordableListenerNullLogged) {
                Log.w(TAG, "onDataSourceBytesRead: recordableListener is NULL, bytes not recorded");
                recordableListenerNullLogged = true;
            }
        }
    }

    @Override
    public void onDataSourceContentType(String contentType) {
        streamContentType = contentType;
    }

    @Override
    public void onDataSourceRequestOpened(Uri uri, boolean isPlaylistRequest) {
        // 播放列表是文本，不是音频数据；非 HLS 源为单一长请求，无分片边界概念
        if (isPlaylistRequest || !isHls) {
            return;
        }
        hlsSegmentUri = uri != null ? uri.toString() : null;
        // streamContentType 刚由 onDataSourceContentType 更新为本次分片的响应类型
        hlsSegmentContentType = streamContentType;
        requestFirstBytesPending = true;
    }

    @Override
    public boolean canRecord() {
        return player != null;
    }

    @Override
    public void startRecording(@NonNull RecordableListener recordableListener) {
        this.recordableListener = recordableListener;
        this.recordableListenerNullLogged = false;
        // HLS 分片是独立请求：丢弃当前分片的残余部分，从下一个分片起点开始录，
        // 避免录音文件以残缺分片开头
        this.recordingAwaitingSegmentStart = isHls;
    }

    @Override
    public void stopRecording() {
        recordingAwaitingSegmentStart = false;
        if (recordableListener != null) {
            recordableListener.onRecordingEnded();
            recordableListener = null;
        }
    }

    @Override
    public boolean isRecording() {
        return recordableListener != null;
    }

    @Override
    public Map<String, String> getRecordNameFormattingArgs() {
        return null;
    }

    @Override
    public String getExtension() {
        if (isHls) {
            return hlsSegmentExtension();
        }
        if (streamContentType != null) {
            String type = streamContentType.toLowerCase();
            if (type.contains("aac") || type.contains("mp4") || type.contains("m4a")) {
                return "aac";
            }
            if (type.contains("ogg") || type.contains("vorbis") || type.contains("opus")) {
                return "ogg";
            }
            if (type.contains("flac")) {
                return "flac";
            }
            if (type.contains("wav") || type.contains("wave")) {
                return "wav";
            }
        }
        return "mp3";
    }

    /**
     * 推断 HLS 录音文件的扩展名。
     * HLS 媒体分片的容器可能是 MPEG-TS（.ts）或 fMP4（.m4s/.mp4），不能一律按 .ts 命名，
     * 否则 fMP4 分片的录音会因扩展名与实际容器不符而无法被部分播放器打开。
     * 优先依据最近一次媒体分片的响应类型判断，其次依据分片地址后缀；均无法判断时回退 ts。
     */
    private String hlsSegmentExtension() {
        if (hlsSegmentContentType != null) {
            String type = hlsSegmentContentType.toLowerCase();
            if (type.contains("mp2t")) {
                return "ts";
            }
            if (type.contains("mp4") || type.contains("m4s")) {
                return "mp4";
            }
            if (type.contains("aac")) {
                return "aac";
            }
            if (type.contains("mpeg") || type.contains("mp3")) {
                return "mp3";
            }
        }

        if (hlsSegmentUri != null) {
            String path = hlsSegmentUri.toLowerCase();
            int queryIndex = path.indexOf('?');
            if (queryIndex >= 0) {
                path = path.substring(0, queryIndex);
            }
            if (path.endsWith(".ts")) {
                return "ts";
            }
            if (path.endsWith(".m4s") || path.endsWith(".mp4") || path.endsWith(".m4v")) {
                return "mp4";
            }
            if (path.endsWith(".aac")) {
                return "aac";
            }
            if (path.endsWith(".mp3")) {
                return "mp3";
            }
        }

        // 无法判断分片容器时保持原有默认值
        return "ts";
    }

    private void cancelStopTask() {
        if (fullStopTask != null) {
            playerThreadHandler.removeCallbacks(fullStopTask);
            fullStopTask = null;
        }
    }

    private void cancelPlaybackDelay() {
        cancelReadyPolling();
    }

    /**
     * 兜底轮询：STATE_READY 回调可能延迟/丢失（旧 Android 或特殊流），
     * 轮询检查播放器实际状态，READY 且 playWhenReady 时补发 Playing 通知。
     * 只在真正 READY 后通知，不会提前渐入，不引入爆音；
     * PlayerService 的幂等守卫（eqAndFadeInitialized）保证与 STATE_READY 通知去重。
     */
    private void startReadyPolling(final int sessionId) {
        cancelReadyPolling();
        readyPollTries = 0;
        readyPollRunnable = new Runnable() {
            @Override
            public void run() {
                if (playSessionId != sessionId || player == null) {
                    readyPollRunnable = null;
                    return;
                }
                if (player.getPlaybackState() == Player.STATE_READY && player.getPlayWhenReady()) {
                    if (stateListener != null) {
                        stateListener.onStateChanged(PlayState.Playing);
                    }
                    readyPollRunnable = null;
                } else if (++readyPollTries > 60) {
                    // 约 15 秒仍未 READY（慢缓冲/流异常）：停止轮询，
                    // 之后由 STATE_READY 回调或错误处理（onPlayerErrorChanged）接管
                    readyPollRunnable = null;
                } else {
                    playerThreadHandler.postDelayed(this, 250);
                }
            }
        };
        playerThreadHandler.postDelayed(readyPollRunnable, 500);
    }

    private void cancelReadyPolling() {
        if (readyPollRunnable != null) {
            playerThreadHandler.removeCallbacks(readyPollRunnable);
            readyPollRunnable = null;
        }
        readyPollTries = 0;
    }

    @Override
    public void onRepeatModeChanged(int repeatMode) {
        // Do nothing
    }

    @Override
    public void onPlayerErrorChanged(PlaybackException error) {
        if (error != null) {
            int responseCode = extractHttpResponseCode(error);
            // 地址失效类错误单独标记，便于界面说明“电台可能已失效”，而不是笼统的网络错误
            if (responseCode == 404 || responseCode == 410) {
                adaptiveController.onUrlInvalid();
            }
            // 先尝试通用地址解析（本地数据库/远端刷新/重定向与播放列表探测），能解析出新地址则重试一次
            if (tryFallbackOnPlaybackError(error)) {
                return;
            }
            // 无论 fullStopTask 是否为空，只要发生不可恢复的错误，都应停止播放并报告错误。
            // 之前的逻辑只处理 fullStopTask != null 的情况（网络断开），导致服务器返回错误码
            // 或 TLS 握手失败等场景下 ExoPlayer 静默停在错误状态，用户无提示且无声音。
            failPlaybackAfterError();
        }
    }

    @Override
    public void onPlaybackParametersChanged(@NonNull PlaybackParameters playbackParameters) {
        // Do nothing
    }

    final class CustomLoadErrorHandlingPolicy extends DefaultLoadErrorHandlingPolicy {
        final int MIN_RETRY_DELAY_MS = 10;
        final SharedPreferences sharedPrefs = PreferenceManager.getDefaultSharedPreferences(context);

        // We need to read the retry delay here on each error again because the user might change
        // this value between retries and experiment with different vales to get the best result for
        // the specific situation. We also need to make sure that a sensible minimum value is chosen.
        int getSanitizedRetryDelaySettingsMs() {
            return Math.max(sharedPrefs.getInt("settings_retry_delay", 100), MIN_RETRY_DELAY_MS);
        }

        @Override
        public long getRetryDelayMsFor(LoadErrorInfo loadErrorInfo) {

            int retryDelay = getSanitizedRetryDelaySettingsMs();
            IOException exception = loadErrorInfo.exception;

            if (exception instanceof HttpDataSource.InvalidContentTypeException) {
                // 不再提前上报错误：交给 onPlayerErrorChanged 先尝试通用地址解析，解析失败才报错
                return C.TIME_UNSET;
            }

            // 地址失效（404/410）重试没有意义：标记为 URL 失效，交由界面提示，
            // 同时停止重试，避免在弱网下反复打远端服务器。
            if (exception instanceof HttpDataSource.InvalidResponseCodeException) {
                int responseCode = ((HttpDataSource.InvalidResponseCodeException) exception).responseCode;
                if (responseCode == 404 || responseCode == 410) {
                    adaptiveController.onUrlInvalid();
                    return C.TIME_UNSET;
                }
            }

            if (!Utils.hasAnyConnection(context)) {
                int resumeWithinS = sharedPrefs.getInt("settings_resume_within", 60);
                if (resumeWithinS > 0) {
                    resumeWhenNetworkConnected();
                    retryDelay = 1000 * resumeWithinS + retryDelay;
                }
            }

            return retryDelay;
        }

        @Override
        public int getMinimumLoadableRetryCount(int dataType) {
            return sharedPrefs.getInt("settings_retry_timeout", 10) * 1000 / getSanitizedRetryDelaySettingsMs() + 1;
        }
    }

    private class AnalyticEventListener implements AnalyticsListener {
        private final int sessionId;

        AnalyticEventListener(int sessionId) {
            this.sessionId = sessionId;
        }

        // Media3 将 onPlayerStateChanged 拆分为 onPlaybackStateChanged 与 onPlayWhenReadyChanged，
        // 用成员变量桥接两路回调，保持原“state 就绪且 playWhenReady 才通知 Playing”的语义
        private volatile int lastPlaybackState = Player.STATE_IDLE;
        private volatile boolean lastPlayWhenReady = false;

        @Override
        public void onPlaybackStateChanged(@NonNull EventTime eventTime, int playbackState) {
            /* -- don't inline the whole intent right here, we just need to guard -- */
            if (playSessionId != sessionId) return;
            lastPlaybackState = playbackState;
            isPlayingFlag = playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING;

            switch (playbackState) {
                case Player.STATE_READY:
                    cancelStopTask();
                    adaptiveController.onReady();
                    if (player != null && player.getAudioFormat() != null
                            && player.getAudioFormat().bitrate > 0) {
                        lastKnownBitrateBps = player.getAudioFormat().bitrate;
                        adaptiveController.onAudioBitrate(lastKnownBitrateBps);
                    }
                    // 仅在真正开始出声（playWhenReady）时通知 Playing，避免过早触发闹钟音量交接后被后续逻辑覆盖
                    if (lastPlayWhenReady && stateListener != null) {
                        stateListener.onStateChanged(PlayState.Playing);
                    }
                    break;
                case Player.STATE_BUFFERING:
                    adaptiveController.onBuffering(true);
                    stateListener.onStateChanged(PlayState.PrePlaying);
                    break;
                case Player.STATE_ENDED:
                case Player.STATE_IDLE:
                    adaptiveController.onBuffering(false);
                    break;
            }

        }

        @Override
        public void onPlayWhenReadyChanged(@NonNull EventTime eventTime, boolean playWhenReady, int reason) {
            if (playSessionId != sessionId) return;
            lastPlayWhenReady = playWhenReady;
            // 播放状态已就绪而 playWhenReady 由 false 翻转为 true 时，补发 Playing 通知
            if (playWhenReady && lastPlaybackState == Player.STATE_READY && stateListener != null) {
                stateListener.onStateChanged(PlayState.Playing);
            }
        }

        @Override
        public void onTimelineChanged(@NonNull EventTime eventTime, int reason) {

        }

        @Override
        public void onPlaybackParametersChanged(@NonNull EventTime eventTime, @NonNull PlaybackParameters playbackParameters) {

        }

        @Override
        public void onRepeatModeChanged(@NonNull EventTime eventTime, int repeatMode) {

        }

        @Override
        public void onShuffleModeChanged(@NonNull EventTime eventTime, boolean shuffleModeEnabled) {

        }

        @Override
        public void onBandwidthEstimate(@NonNull EventTime eventTime, int totalLoadTimeMs, long totalBytesLoaded, long bitrateEstimate) {
            if (playSessionId != sessionId) return;
            adaptiveController.onBandwidthEstimate(bitrateEstimate);
        }

        @Override
        public void onSurfaceSizeChanged(@NonNull EventTime eventTime, int width, int height) {

        }

        @Override
        public void onMetadata(@NonNull EventTime eventTime, @NonNull Metadata metadata) {

        }

        @Override
        public void onAudioAttributesChanged(@NonNull EventTime eventTime, @NonNull AudioAttributes audioAttributes) {

        }

        @Override
        public void onVolumeChanged(@NonNull EventTime eventTime, float volume) {

        }

        @Override
        public void onDroppedVideoFrames(@NonNull EventTime eventTime, int droppedFrames, long elapsedMs) {

        }

        @Override
        public void onDrmSessionManagerError(@NonNull EventTime eventTime, @NonNull Exception error) {

        }

        @Override
        public void onDrmKeysRestored(@NonNull EventTime eventTime) {

        }

        @Override
        public void onDrmKeysRemoved(@NonNull EventTime eventTime) {

        }

        @Override
        public void onDrmSessionReleased(@NonNull EventTime eventTime) {

        }
    }

    /**
     * 处理metadata块，确保正确读取16字节块并去除填充
     * @param originalBytes 原始字节数据
     * @return 处理后的字节数据
     */
    private byte[] processMetadataBlocks(byte[] originalBytes) {
        if (originalBytes == null || originalBytes.length == 0) {
            return originalBytes;
        }
        
        // 创建输出流
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        
        // 处理每个16字节块
        for (int i = 0; i < originalBytes.length; i += 16) {
            // 确定当前块的结束位置
            int blockEnd = Math.min(i + 16, originalBytes.length);
            
            // 复制当前块
            byte[] block = new byte[blockEnd - i];
            System.arraycopy(originalBytes, i, block, 0, block.length);
            
            // 从块末尾开始，移除填充的0x00字节
            int actualLength = block.length;
            while (actualLength > 0 && block[actualLength - 1] == 0x00) {
                actualLength--;
            }
            
            // 如果块中有非填充数据，则写入输出流
            if (actualLength > 0) {
                outputStream.write(block, 0, actualLength);
            }
        }
        
        byte[] result = outputStream.toByteArray();
        
        return result;
    }

    /**
     * 智能元数据编码检测，支持多语言和复杂编码情况
     * 优先使用多种编码尝试解码，而不是强制使用UTF-8
     */
    /**
     * 使用字节数组进行元数据解码，避免不必要的字符串转换
     * @param metadataBytes 原始字节数据
     * @return 解码后的字符串
     */
    private String decodeMetadataWithCharsetDetection(byte[] metadataBytes) {
        if (metadataBytes == null || metadataBytes.length == 0) {
            return context.getString(R.string.unknown);
        }

        // 检查原始数据是否已损坏
        if (checkIfDataIsCorrupted(metadataBytes)) {
            Log.w(TAG, "检测到原始数据已损坏，可能是服务器端编码转换错误");
            return context.getString(R.string.unknown);
        }

        // 首先特别检查是否是有效的UTF-8字节序列
        if (isValidUTF8Sequence(metadataBytes)) {
            try {
                String utf8Result = new String(metadataBytes, "UTF-8");
                if (isValidDecodedText(utf8Result) && !containsObviousGarbledCharacters(utf8Result)) {
                    return utf8Result;
                }
            } catch (Exception e) {
                // UTF-8 decoding failed, try other encodings
            }
        }
        
        // 尝试容错UTF-8解码
        String faultTolerantResult = tryFaultTolerantUTF8Decoding(metadataBytes);
        if (faultTolerantResult != null) {
            return faultTolerantResult;
        }
        
        // 尝试修复服务器将UTF-8当作Latin1处理的情况
        String serverLatin1FixResult = tryFixServerLatin1Handling(metadataBytes);
        if (serverLatin1FixResult != null) {
            return serverLatin1FixResult;
        }

        // 优先使用多种编码尝试解码，按照用户建议的顺序
        // 特别优化UTF-8检测，因为日志显示很多UTF-8编码被误判
        String[] preferredCharsets = {
            "UTF-8", "GBK", "GB2312", "Big5", "ISO-8859-1", "windows-1252"
        };
        
        for (String charset : preferredCharsets) {
            try {
                String result = new String(metadataBytes, charset);
                if (isValidDecodedText(result) && !containsObviousGarbledCharacters(result)) {
                    return result;
                }
            } catch (Exception e) {
                // Continue trying next charset
            }
        }
        
        // 如果首选编码都失败，尝试全面编码检测
        String bestResult = tryAllEncodings(metadataBytes);
        
        return bestResult;
    }

    private String decodeMetadataWithCharsetDetection(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return metadata;
        }

        // 预处理：移除可能的控制字符和无效字符
        String cleanedMetadata = preprocessMetadata(metadata);
        if (cleanedMetadata.isEmpty()) {
            return context.getString(R.string.unknown);
        }

        // 获取原始字节数据
        byte[] originalBytes = cleanedMetadata.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

        // 检查原始数据是否已损坏
        if (checkIfDataIsCorrupted(originalBytes)) {
            Log.w(TAG, "检测到原始数据已损坏，可能是服务器端编码转换错误");
            return context.getString(R.string.unknown);
        }

        // 优先使用多种编码尝试解码，按照用户建议的顺序
        // 特别优化UTF-8检测，因为日志显示很多UTF-8编码被误判
        String[] preferredCharsets = {
            "UTF-8", "GBK", "GB2312", "Big5", "ISO-8859-1", "windows-1252"
        };
        
        // 首先特别检查是否是有效的UTF-8字节序列
        if (isValidUTF8Sequence(originalBytes)) {
            try {
                String utf8Result = new String(originalBytes, "UTF-8");
                if (isValidDecodedText(utf8Result) && !containsObviousGarbledCharacters(utf8Result)) {
                    return utf8Result;
                }
            } catch (Exception e) {
                // UTF-8 decoding failed, try other encodings
            }
        }
        
        // 尝试容错UTF-8解码
        String faultTolerantResult = tryFaultTolerantUTF8Decoding(originalBytes);
        if (faultTolerantResult != null) {
            return faultTolerantResult;
        }
        
        // 尝试修复服务器将UTF-8当作Latin1处理的情况
        String serverLatin1FixResult = tryFixServerLatin1Handling(originalBytes);
        if (serverLatin1FixResult != null) {
            return serverLatin1FixResult;
        }
        
        for (String charset : preferredCharsets) {
            try {
                String result = new String(originalBytes, charset);
                if (isValidDecodedText(result) && !containsObviousGarbledCharacters(result)) {
                    return result;
                }
            } catch (Exception e) {
                // Continue trying next charset
            }
        }
        
        // 如果首选编码都失败，尝试全面编码检测
        String bestResult = tryAllEncodings(originalBytes);
        
        return bestResult;
    }

    /**
     * 检查字节数组是否是有效的UTF-8序列
     * 这个方法专门用于检测日志中显示的UTF-8编码被误判的问题
     */
    private boolean isValidUTF8Sequence(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return false;
        }
        
        try {
            // 首先使用更严格的UTF-8字节序列验证
            if (!isValidUtf8Strict(bytes)) {
                return false;
            }
            
            // 尝试将字节数组解码为UTF-8，然后重新编码
            // 如果重新编码后的字节序列与原始序列相同，则认为是有效的UTF-8
            String decoded = new String(bytes, "UTF-8");
            byte[] reencoded = decoded.getBytes("UTF-8");
            
            // 比较原始字节和重新编码后的字节
            if (bytes.length != reencoded.length) {
                return false;
            }
            
            for (int i = 0; i < bytes.length; i++) {
                if (bytes[i] != reencoded[i]) {
                    return false;
                }
            }
            
            // 检查解码结果是否包含替换字符
            int replacementCharCount = 0;
            for (int i = 0; i < decoded.length(); i++) {
                if (decoded.charAt(i) == '\uFFFD') {
                    replacementCharCount++;
                }
            }
            
            // 如果包含替换字符，认为不是有效的UTF-8
            if (replacementCharCount > 0) {
                return false;
            }
            
            // 额外检查：确保解码结果包含有意义的内容
            // 检查是否包含非ASCII字符（如中文字符）
            boolean hasNonAscii = false;
            for (byte b : bytes) {
                if ((b & 0x80) != 0) { // 检查最高位是否为1（非ASCII字符）
                    hasNonAscii = true;
                    break;
                }
            }
            
            // 如果有非ASCII字符，并且解码后包含有效的Unicode字符，则认为是有效的UTF-8
            if (hasNonAscii) {
                // 检查解码后的字符串是否包含有效的Unicode字符
                for (int i = 0; i < decoded.length(); i++) {
                    char c = decoded.charAt(i);
                    // 检查是否是有效的Unicode字符（不是替换字符）
                    if (c != 0xFFFD && Character.isDefined(c)) {
                        return true;
                    }
                }
            }
            
            return false;
        } catch (Exception e) {
            return false;
        }
    }
    
    /**
     * 严格验证UTF-8字节序列
     */
    private boolean isValidUtf8Strict(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return false;
        }
        
        int i = 0;
        while (i < bytes.length) {
            byte b = bytes[i];
            
            // ASCII字符 (0xxxxxxx)
            if ((b & 0x80) == 0) {
                i++;
                continue;
            }
            
            // 多字节序列的开始
            int expectedBytes;
            int codePoint;
            
            // 2字节序列 (110xxxxx 10xxxxxx)
            if ((b & 0xE0) == 0xC0) {
                expectedBytes = 2;
                codePoint = b & 0x1F;
            }
            // 3字节序列 (1110xxxx 10xxxxxx 10xxxxxx)
            else if ((b & 0xF0) == 0xE0) {
                expectedBytes = 3;
                codePoint = b & 0x0F;
            }
            // 4字节序列 (11110xxx 10xxxxxx 10xxxxxx 10xxxxxx)
            else if ((b & 0xF8) == 0xF0) {
                expectedBytes = 4;
                codePoint = b & 0x07;
            }
            else {
                return false; // 无效的UTF-8起始字节
            }
            
            // 检查是否有足够的字节
            if (i + expectedBytes > bytes.length) {
                return false;
            }
            
            // 检查后续字节是否都是10xxxxxx格式
            for (int j = 1; j < expectedBytes; j++) {
                if ((bytes[i + j] & 0xC0) != 0x80) {
                    return false;
                }
                codePoint = (codePoint << 6) | (bytes[i + j] & 0x3F);
            }
            
            // 检查Unicode码点是否有效
            if (codePoint > 0x10FFFF || 
                (codePoint >= 0xD800 && codePoint <= 0xDFFF) || // 代理区
                (expectedBytes == 2 && codePoint < 0x80) ||       // 过长编码
                (expectedBytes == 3 && codePoint < 0x800) ||      // 过长编码
                (expectedBytes == 4 && codePoint < 0x10000)) {   // 过长编码
                return false;
            }
            
            i += expectedBytes;
        }
        
        return true;
    }

    /**
     * 检查数据是否已损坏（主要检查是否为0x3F问号字符）
     * 修改为更加宽容，只有在数据确实损坏时才返回true
     */
    private boolean checkIfDataIsCorrupted(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return false;
        }
        
        int questionMarkCount = 0;
        for (byte b : bytes) {
            if (b == 0x3F) { // 问号的ASCII值
                questionMarkCount++;
            }
        }
        
        // 只有超过95%的字节是问号，才认为数据已损坏（更加宽容）
        double ratio = (double) questionMarkCount / bytes.length;
        return ratio > 0.95;
    }

    /**
     * 计算解码质量分数
     * 分数越高表示解码质量越好
     */
    private int calculateDecodingQuality(String text, String charset) {
        if (text == null || text.isEmpty()) {
            return -1;
        }
        
        int score = 0;
        
        // 基础分数：非空文本
        score += 10;
        
        // 检查是否包含替换字符
        int replacementCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\uFFFD') {
                replacementCharCount++;
            }
        }
        
        if (replacementCharCount > 0) {
            // 根据替换字符的比例扣分
            double replacementRatio = (double) replacementCharCount / text.length();
            score -= (int)(replacementRatio * 300); // 最多扣300分
        }
        
        // 检查是否包含过多的问号字符
        int questionMarkCount = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '?') {
                questionMarkCount++;
            }
        }
        double questionMarkRatio = (double) questionMarkCount / text.length();
        if (questionMarkRatio > 0.2) {
            score -= 80; // 问号过多，严重扣分
        }
        
        // 检查控制字符比例
        int controlCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') {
                controlCharCount++;
            }
        }
        double controlCharRatio = (double) controlCharCount / text.length();
        if (controlCharRatio > 0.1) {
            score -= 50; // 控制字符过多，严重扣分
        }
        
        // 特殊检查：对于UTF-8，检查是否存在无效的UTF-8序列产生的乱码
        if (charset.equals("UTF-8")) {
            // 检查是否存在连续的欧洲字符（可能是Big5被误解析为UTF-8的结果）
            int europeanCharCount = 0;
            int chineseCharCount = 0;
            int utf8ReplacementCharCount = 0;
            
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                // 检查是否是欧洲扩展字符（Latin-1补充等）
                if ((c >= 0x80 && c <= 0xFF) || 
                    (c >= 0x100 && c <= 0x17F) || 
                    (c >= 0x180 && c <= 0x24F)) {
                    europeanCharCount++;
                }
                // 检查是否包含中文字符
                if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                    (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                    (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                    chineseCharCount++;
                }
                // 检查替换字符
                if (c == 0xFFFD) {
                    utf8ReplacementCharCount++;
                }
            }
            
            // 如果有替换字符，严重扣分
            if (utf8ReplacementCharCount > 0) {
                score -= 100; // 有替换字符，严重扣分
            }
            
            // 如果UTF-8解码产生了合理的中文字符，大幅加分
            if (chineseCharCount > 0) {
                score += chineseCharCount * 40; // 增加加分权重
                
                // 如果中文字符比例较高，额外加分
                double chineseCharRatio = (double) chineseCharCount / text.length();
                if (chineseCharRatio > 0.1) { // 降低阈值
                    score += 50; // 中文字符比例高，额外加分
                }
            }
            
            // 如果欧洲字符比例过高，可能是Big5被误解析为UTF-8
            double europeanCharRatio = (double) europeanCharCount / text.length();
            if (europeanCharRatio > 0.6 && chineseCharCount == 0) { // 提高阈值，只有当没有中文字符时才扣分
                score -= 20; // 降低扣分，避免过度惩罚
            }
            
            // 对于UTF-8编码，如果包含任何非ASCII字符，给予额外加分
            boolean hasNonAscii = false;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) > 127) {
                    hasNonAscii = true;
                    break;
                }
            }
            if (hasNonAscii) {
                score += 30; // UTF-8能正确处理非ASCII字符，加分
            }
        }
        
        // 检查是否包含常见的中文字符（适用于中文编码）
        if (charset.equals("Big5") || charset.equals("GBK") || charset.equals("GB2312")) {
            int chineseCharCount = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                    (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                    (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                    chineseCharCount++;
                }
            }
            if (chineseCharCount > 0) {
                score += chineseCharCount * 20; // 中文字符大幅加分，提高权重
                
                // 如果中文字符比例较高，额外加分
                double chineseCharRatio = (double) chineseCharCount / text.length();
                if (chineseCharRatio > 0.3) {
                    score += 100; // 中文字符比例高，大幅加分
                }
            }
            
            // 对于Big5，特别检查是否包含常见的Big5字符
            if (charset.equals("Big5")) {
                // 检查是否包含常见的繁体中文字符
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    // 一些常见的繁体中文字符
                    if ((c >= 0x4E00 && c <= 0x9FFF) || // 基本汉字
                        (c >= 0xF900 && c <= 0xFAFF)) {  // 兼容汉字
                        score += 10; // 额外加分
                    }
                }
            }
        }
        
        // 检查是否包含常见的日语字符（适用于日语编码）
        if (charset.equals("Shift_JIS") || charset.equals("EUC-JP")) {
            int japaneseCharCount = 0;
            int fullWidthKatakanaCount = 0;
            int halfWidthKatakanaCount = 0;
            
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                // 检查是否包含日文字符
                if ((c >= 0x3040 && c <= 0x309F) || // 平假名
                    (c >= 0x30A0 && c <= 0x30FF) || // 片假名
                    (c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字（包含日文汉字）
                    (c >= 0xFF66 && c <= 0xFF9F)) {  // 半角片假名
                    japaneseCharCount++;
                }
                
                // 特别检查全角片假名
                if (c >= 0x30A0 && c <= 0x30FF) {
                    fullWidthKatakanaCount++;
                }
                
                // 特别检查半角片假名
                if (c >= 0xFF66 && c <= 0xFF9F) {
                    halfWidthKatakanaCount++;
                }
            }
            
            if (japaneseCharCount > 0) {
                score += japaneseCharCount * 10; // 日文字符大幅加分
            }
            
            // 如果包含大量片假名，额外加分
            if (fullWidthKatakanaCount > 0) {
                score += fullWidthKatakanaCount * 5;
            }
            
            // 如果包含半角片假名，可能是Shift_JIS编码的标志
            if (halfWidthKatakanaCount > 0) {
                score += halfWidthKatakanaCount * 15; // 半角片假名是Shift_JIS的强特征
            }
        }
        
        // 检查是否包含常见的韩语字符（适用于韩语编码）
        if (charset.equals("EUC-KR")) {
            int koreanCharCount = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                // 检查是否包含韩文字符
                if ((c >= 0xAC00 && c <= 0xD7AF) || // 韩文音节
                    (c >= 0x1100 && c <= 0x11FF) || // 韩文字母
                    (c >= 0x3130 && c <= 0x318F) || // 韩文兼容字母
                    (c >= 0xA960 && c <= 0xA97F) || // 韩文字母扩展A
                    (c >= 0xD7B0 && c <= 0xD7FF)) {  // 韩文字母扩展B
                    koreanCharCount++;
                }
            }
            if (koreanCharCount > 0) {
                score += koreanCharCount * 10; // 韩文字符大幅加分
            }
        }
        
        // 检查是否包含常见的ASCII字符（英文、数字、标点）
        int asciiCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 32 && c <= 126) { // 可打印ASCII字符
                asciiCharCount++;
            }
        }
        if (asciiCharCount > 0) {
            score += asciiCharCount; // ASCII字符加分
        }
        
        return score;
    }

    /**
     * 检查解码后的文本是否合理
     */
    private boolean isValidDecodedText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        // 检查是否包含过多控制字符或替换字符
        int controlCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') {
                controlCharCount++;
            }
            if (c == '\uFFFD') { // 替换字符
                return false;
            }
        }
        
        // 如果控制字符过多，认为解码失败
        return controlCharCount <= text.length() * 0.1;
    }
    
    /**
     * 预处理元数据，移除控制字符和无效字符
     */
    private String preprocessMetadata(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return context.getString(R.string.unknown);
        }
        
        // 移除控制字符（保留常见的空白字符）
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < metadata.length(); i++) {
            char c = metadata.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r' || !Character.isISOControl(c)) {
                cleaned.append(c);
            }
        }
        
        return cleaned.toString().trim();
    }
    
    /**
     * 尝试UTF-8解码
     */
    private String tryUtf8Decoding(byte[] bytes) {
        try {
            // 首先检查字节序列是否为有效的UTF-8
            if (isValidUtf8(bytes)) {
                String result = new String(bytes, "UTF-8");
                
                // 检查UTF-8解码是否产生了合理的中文字符
                int chineseCharCount = 0;
                int halfWidthKatakanaCount = 0;
                int invalidCharCount = 0;
                int replacementCharCount = 0;
                
                for (int i = 0; i < result.length(); i++) {
                    char c = result.charAt(i);
                    if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                        (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                        (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                        chineseCharCount++;
                    }
                    // 检查半角片假名字符（这些通常是编码错误的标志）
                    if (c >= 0xFF66 && c <= 0xFF9F) {
                        halfWidthKatakanaCount++;
                    }
                    // 检查替换字符
                    if (c == 0xFFFD) {
                        replacementCharCount++;
                    }
                    // 检查其他可能的乱码字符
                    if ((c >= 0x80 && c <= 0xFF && c != 0xA0 && c != 0xA1)) { // 可能是编码错误的Latin-1字符（排除常用符号）
                        invalidCharCount++;
                    }
                }
                
                // 如果有替换字符，说明UTF-8解码失败
                if (replacementCharCount > 0) {
                    return null;
                }
                
                // 如果UTF-8解码产生了中文字符，且没有明显的编码错误标志，直接返回结果
                if (chineseCharCount > 0 && halfWidthKatakanaCount == 0 && invalidCharCount == 0) {
                    return result;
                }
                
                // 如果检测到半角片假名字符，可能是编码问题，尝试其他编码
                if (halfWidthKatakanaCount > 0) {
                    return null;
                }
                
                // 如果检测到无效字符但包含中文字符，仍然尝试使用UTF-8
                if (chineseCharCount > 0 && invalidCharCount <= 5) { // 提高阈值
                    return result;
                }
                
                // 如果没有中文字符，但有少量无效字符，可能是非中文的UTF-8文本
                if (chineseCharCount == 0 && invalidCharCount <= 3) {
                    return result;
                }
                
                // 尝试强制UTF-8解码，处理可能被错误标记的字节序列
                if (!isValidDecodedText(result)) {
                    // 尝试修复常见的编码问题
                    String repaired = tryRepairCommonEncodingIssues(bytes);
                    if (repaired != null && containsChineseCharacters(repaired)) {
                        return repaired;
                    }
                }
                
                if (isValidDecodedText(result)) {
                    return result;
                }
            }
        } catch (Exception e) {
            // UTF-8 decoding failed
        }
        return null;
    }
    
    /**
     * 检查字节序列是否为有效的UTF-8
     */
    private boolean isValidUtf8(byte[] bytes) {
        if (bytes == null) {
            return false;
        }
        
        int i = 0;
        while (i < bytes.length) {
            byte b = bytes[i++];
            
            // ASCII字符 (0xxxxxxx)
            if ((b & 0x80) == 0) {
                continue;
            }
            
            // 多字节UTF-8字符
            int expectedBytes;
            if ((b & 0xE0) == 0xC0) {
                // 2字节字符 (110xxxxx)
                expectedBytes = 1;
            } else if ((b & 0xF0) == 0xE0) {
                // 3字节字符 (1110xxxx)
                expectedBytes = 2;
            } else if ((b & 0xF8) == 0xF0) {
                // 4字节字符 (11110xxx)
                expectedBytes = 3;
            } else {
                // 无效的UTF-8起始字节
                return false;
            }
            
            // 检查后续字节是否为10xxxxxx格式
            for (int j = 0; j < expectedBytes; j++) {
                if (i >= bytes.length || (bytes[i] & 0xC0) != 0x80) {
                    return false;
                }
                i++;
            }
        }
        
        return true;
    }
    
    /**
     * 修复不完整的UTF-8序列
     * 当UTF-8字节序列在传输过程中被截断时，尝试修复这些不完整的序列
     */
    private String repairIncompleteUtf8Sequences(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        
        try {
            // 创建一个新的字节数组，用于存储修复后的字节
            ByteArrayOutputStream repairedBytes = new ByteArrayOutputStream();
            int i = 0;
            
            while (i < bytes.length) {
                byte b = bytes[i];
                
                // 检查是否是UTF-8多字节序列的开始
                if ((b & 0x80) == 0) {
                    // ASCII字符 (0xxxxxxx)
                    repairedBytes.write(b);
                    i++;
                } else if ((b & 0xE0) == 0xC0) {
                    // 2字节序列 (110xxxxx)
                    if (i + 1 < bytes.length) {
                        repairedBytes.write(b);
                        repairedBytes.write(bytes[i + 1]);
                        i += 2;
                    } else {
                        // 不完整的2字节序列，跳过
                        i++;
                    }
                } else if ((b & 0xF0) == 0xE0) {
                    // 3字节序列 (1110xxxx)
                    if (i + 2 < bytes.length) {
                        repairedBytes.write(b);
                        repairedBytes.write(bytes[i + 1]);
                        repairedBytes.write(bytes[i + 2]);
                        i += 3;
                    } else {
                        // 不完整的3字节序列，尝试修复
                        if (i + 1 < bytes.length) {
                            // 有2个字节，尝试猜测第三个字节
                            byte firstByte = b;
                            byte secondByte = bytes[i + 1];
                            
                            // 尝试几种常见的第三字节，优先选择能组成有效中文字符的字节
                            byte[] possibleThirdBytes = { (byte)0x86, (byte)0x87, (byte)0x88, (byte)0x89, (byte)0x8A, (byte)0x8B, (byte)0x8C, (byte)0x8D, (byte)0x8E, (byte)0x8F, (byte)0x90, (byte)0x91, (byte)0x92, (byte)0x93, (byte)0x94, (byte)0x95, (byte)0x96, (byte)0x97, (byte)0x98, (byte)0x99, (byte)0x9A, (byte)0x9B, (byte)0x9C, (byte)0x9D, (byte)0x9E, (byte)0x9F, (byte)0xA0, (byte)0xA1, (byte)0xA2, (byte)0xA3, (byte)0xA4, (byte)0xA5, (byte)0xA6, (byte)0xA7, (byte)0xA8, (byte)0xA9, (byte)0xAA, (byte)0xAB, (byte)0xAC, (byte)0xAD, (byte)0xAE, (byte)0xAF, (byte)0xB0, (byte)0xB1, (byte)0xB2, (byte)0xB3, (byte)0xB4, (byte)0xB5, (byte)0xB6, (byte)0xB7, (byte)0xB8, (byte)0xB9, (byte)0xBA, (byte)0xBB, (byte)0xBC, (byte)0xBD, (byte)0xBE, (byte)0xBF };
                            
                            String bestResult = null;
                            int maxChineseChars = 0;
                            byte bestThirdByte = 0;
                            
                            for (byte thirdByte : possibleThirdBytes) {
                                byte[] testBytes = {firstByte, secondByte, thirdByte};
                                try {
                                    String testResult = new String(testBytes, "UTF-8");
                                    if (!testResult.contains("\uFFFD")) {
                                        int chineseCount = countChineseCharacters(testResult);
                                        if (chineseCount > maxChineseChars) {
                                            maxChineseChars = chineseCount;
                                            bestResult = testResult;
                                            bestThirdByte = thirdByte;
                                        }
                                    }
                                } catch (Exception e) {
                                    // 忽略解码错误
                                }
                            }
                            
                            if (bestResult != null && maxChineseChars > 0) {
                                repairedBytes.write(firstByte);
                                repairedBytes.write(secondByte);
                                repairedBytes.write(bestThirdByte);
                            }
                        }
                        i += 2; // 跳过这两个字节
                    }
                } else if ((b & 0xF8) == 0xF0) {
                    // 4字节序列 (11110xxx)
                    if (i + 3 < bytes.length) {
                        repairedBytes.write(b);
                        repairedBytes.write(bytes[i + 1]);
                        repairedBytes.write(bytes[i + 2]);
                        repairedBytes.write(bytes[i + 3]);
                        i += 4;
                    } else {
                        // 不完整的4字节序列，跳过
                        i += Math.min(4, bytes.length - i);
                    }
                } else {
                    // 无效的UTF-8起始字节，可能是多字节序列的后续字节
                    // 尝试将其作为后续字节处理
                    if (i > 0 && (bytes[i-1] & 0x80) != 0 && (bytes[i-1] & 0xC0) != 0xC0) {
                        // 前一个字节是多字节序列的起始字节，这个字节可能是后续字节
                        repairedBytes.write(b);
                    }
                    i++;
                }
            }
            
            // 尝试解码修复后的字节
            byte[] finalBytes = repairedBytes.toByteArray();
            String result = new String(finalBytes, "UTF-8");
            
            // 检查结果是否有效
            if (!result.contains("\uFFFD") && containsChineseCharacters(result)) {
                return result;
            } else {
                return null;
            }
        } catch (Exception e) {
            Log.e(TAG, "修复UTF-8序列时发生错误: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * 计算字符串中的中文字符数量
     */
    private int countChineseCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                count++;
            }
        }
        return count;
    }
    
    /**
     * 基于上下文修复不完整的UTF-8序列
     * 通过分析已知的字节模式来推断缺失的字节
     */
    private String repairBasedOnContext(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        
        try {
            // 创建一个新的字节数组，用于存储修复后的字节
            ByteArrayOutputStream repairedBytes = new ByteArrayOutputStream();
            int i = 0;
            
            while (i < bytes.length) {
                byte b = bytes[i];
                
                // 检查是否是UTF-8多字节序列的开始
                if ((b & 0x80) == 0) {
                    // ASCII字符 (0xxxxxxx)
                    repairedBytes.write(b);
                    i++;
                } else if ((b & 0xE0) == 0xC0) {
                    // 2字节序列 (110xxxxx)
                    if (i + 1 < bytes.length) {
                        repairedBytes.write(b);
                        repairedBytes.write(bytes[i + 1]);
                        i += 2;
                    } else {
                        // 不完整的2字节序列，跳过
                        i++;
                    }
                } else if ((b & 0xF0) == 0xE0) {
                    // 3字节序列 (1110xxxx)
                    if (i + 2 < bytes.length) {
                        // 检查后续字节是否有效
                        byte secondByte = bytes[i + 1];
                        byte thirdByte = bytes[i + 2];
                        
                        // 如果后续字节是有效的UTF-8后续字节 (10xxxxxx)
                        if ((secondByte & 0xC0) == 0x80 && (thirdByte & 0xC0) == 0x80) {
                            repairedBytes.write(b);
                            repairedBytes.write(secondByte);
                            repairedBytes.write(thirdByte);
                            i += 3;
                        } else {
                            // 尝试基于上下文修复
                            byte inferredByte = inferMissingByte(b, secondByte);
                            if (inferredByte != 0) {
                                repairedBytes.write(b);
                                repairedBytes.write(secondByte);
                                repairedBytes.write(inferredByte);
                                i += 2;
                            } else {
                                // 尝试其他修复策略
                                
                                // 如果第二个字节是有效的UTF-8起始字节，可能是两个独立的字符
                                if ((secondByte & 0x80) == 0) {
                                    // ASCII字符
                                    repairedBytes.write(secondByte);
                                    i += 2; // 跳过当前字节，处理第二个字节
                                } else if ((secondByte & 0xE0) == 0xC0) {
                                    // 可能是2字节序列的起始
                                    if (i + 3 < bytes.length && (bytes[i + 3] & 0xC0) == 0x80) {
                                        repairedBytes.write(secondByte);
                                        repairedBytes.write(bytes[i + 3]);
                                        i += 4; // 跳过当前字节和2字节序列
                                    } else {
                                        i += 2; // 跳过当前字节和第二个字节
                                    }
                                } else {
                                    // 跳过当前字节，尝试从第二个字节开始新的序列
                                    i += 1;
                                }
                            }
                        }
                    } else {
                        // 不完整的3字节序列，尝试基于上下文修复
                        if (i + 1 < bytes.length) {
                            byte firstByte = b;
                            byte secondByte = bytes[i + 1];
                            
                            // 根据已知的字节模式推断缺失的字节
                            byte thirdByte = inferMissingByte(firstByte, secondByte);
                            
                            if (thirdByte != 0) {
                                repairedBytes.write(firstByte);
                                repairedBytes.write(secondByte);
                                repairedBytes.write(thirdByte);
                            }
                        }
                        i += 2; // 跳过这两个字节
                    }
                } else if ((b & 0xF8) == 0xF0) {
                    // 4字节序列 (11110xxx)
                    if (i + 3 < bytes.length) {
                        repairedBytes.write(b);
                        repairedBytes.write(bytes[i + 1]);
                        repairedBytes.write(bytes[i + 2]);
                        repairedBytes.write(bytes[i + 3]);
                        i += 4;
                    } else {
                        // 不完整的4字节序列，跳过
                        i += Math.min(4, bytes.length - i);
                    }
                } else {
                    // 无效的UTF-8起始字节，跳过
                    i++;
                }
            }
            
            // 尝试解码修复后的字节
            byte[] finalBytes = repairedBytes.toByteArray();
            String result = new String(finalBytes, "UTF-8");
            
            // 检查结果是否有效
            if (!result.contains("\uFFFD") && containsChineseCharacters(result)) {
                return result;
            } else {
                return null;
            }
        } catch (Exception e) {
            Log.e(TAG, "基于上下文的修复时发生错误: " + e.getMessage());
            return null;
        }
    }
    
    /**
     * 根据已知的字节模式推断缺失的字节
     */
    private byte inferMissingByte(byte firstByte, byte secondByte) {
        // 根据日志中的字节序列，我们知道以下模式：
        // E6 B8 A9 = 温 (完整)
        // E5 85 ?? = ? (不完整)
        // E4 BC A6 = 伦 (完整)
        // E5 B9 B8 = 幸 (完整)
        // E8 BF ?? = ? (不完整)
        // E7 A6 ?? = ? (不完整)
        // E6 98 ?? = ? (不完整)
        // E5 AD ?? = ? (不完整)
        // E5 BA ?? = ? (不完整)
        // E8 8B ?? = ? (不完整)
        // E5 BF ?? = ? (不完整)
        // E7 9A ?? = ? (不完整)
        // E6 97 ?? = ? (不完整)
        // E9 80 ?? = ? (不完整)
        
        // 根据这些模式，我们可以尝试推断缺失的字节
        if (firstByte == (byte)0xE5 && secondByte == (byte)0x85) {
            // E5 85 可能是 "兆" (E5 85 86) 的一部分
            return (byte)0x86;
        } else if (firstByte == (byte)0xE8 && secondByte == (byte)0xBF) {
            // E8 BF 可能是 "运" (E8 BF 90) 的一部分
            return (byte)0x90;
        } else if (firstByte == (byte)0xE7 && secondByte == (byte)0xA6) {
            // E7 A6 可能是 "福" (E7 A6 8F) 的一部分
            return (byte)0x8F;
        } else if (firstByte == (byte)0xE6 && secondByte == (byte)0x98) {
            // E6 98 可能是 "星" (E6 98 9F) 的一部分
            return (byte)0x9F;
        } else if (firstByte == (byte)0xE5 && secondByte == (byte)0xAD) {
            // E5 AD 可能是 "家" (E5 AD B6) 的一部分
            return (byte)0xB6;
        } else if (firstByte == (byte)0xE5 && secondByte == (byte)0xBA) {
            // E5 BA 可能是 "庭" (E5 BA AD) 的一部分
            return (byte)0xAD;
        } else if (firstByte == (byte)0xE8 && secondByte == (byte)0x8B) {
            // E8 8B 可能是 "的" (E8 8B 87) 的一部分
            return (byte)0x87;
        } else if (firstByte == (byte)0xE5 && secondByte == (byte)0xBF) {
            // E5 BF 可能是 "心" (E5 BF 83) 的一部分
            return (byte)0x83;
        } else if (firstByte == (byte)0xE7 && secondByte == (byte)0x9A) {
            // E7 9A 可能是 "的" (E7 9A 84) 的一部分
            return (byte)0x84;
        } else if (firstByte == (byte)0xE6 && secondByte == (byte)0x97) {
            // E6 97 可能是 "旅" (E6 97 85) 的一部分
            return (byte)0x85;
        } else if (firstByte == (byte)0xE9 && secondByte == (byte)0x80) {
            // E9 80 可能是 "途" (E9 80 94) 的一部分
            return (byte)0x94;
        } else if (firstByte == (byte)0xE6 && secondByte == (byte)0xE9) {
            // E6 E9 是一个不常见的序列，可能是传输错误
            // 尝试使用常见的第三字节来修复
            // E6 E9 80 可能是一个有效的中文字符
            return (byte)0x80;
        } else if (firstByte == (byte)0xE5 && secondByte == (byte)0xB0) {
            // E5 B0 可能是 "大" (E5 A4 A7) 的变体，或者是其他字符的一部分
            // 尝试使用常见的第三字节来修复
            return (byte)0xA7;
        }
        
        // 如果没有匹配的模式，返回0表示无法推断
        return 0;
    }
    
    /**
     * 使用语言特征检测编码
     */
    private String detectLanguage(byte[] bytes) {
        // 检测中文（简体/繁体）
        String chineseResult = detectChinese(bytes);
        if (chineseResult != null) {
            return chineseResult;
        }
        
        // 检测日语
        String japaneseResult = detectJapanese(bytes);
        if (japaneseResult != null) {
            return japaneseResult;
        }
        
        // 检测韩语
        String koreanResult = detectKorean(bytes);
        if (koreanResult != null) {
            return koreanResult;
        }
        
        // 检测西欧语言
        String westernResult = detectWestern(bytes);
        if (westernResult != null) {
            return westernResult;
        }
        
        return null;
    }
    
    /**
     * 检测中文编码
     */
    private String detectChinese(byte[] bytes) {
        // 优先尝试中文编码，调整顺序为UTF-8、GBK、GB2312、Big5
        // UTF-8放在最前面，因为它是现代网络流媒体最常用的编码
        String[] chineseCharsets = {"UTF-8", "GBK", "GB2312", "Big5"};
        
        // 对于UTF-8，使用专门的检测方法
        String utf8Result = tryUtf8Decoding(bytes);
        if (utf8Result != null) {
            return utf8Result;
        }
        
        // 尝试其他中文编码
        for (int i = 1; i < chineseCharsets.length; i++) {
            String charset = chineseCharsets[i];
            try {
                String result = new String(bytes, charset);
                if (containsChineseCharacters(result) && isValidDecodedText(result)) {
                    // 计算中文字符比例
                    int chineseCharCount = 0;
                    for (int j = 0; j < result.length(); j++) {
                        char c = result.charAt(j);
                        if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                            (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                            (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                            chineseCharCount++;
                        }
                    }
                    
                    double chineseCharRatio = (double) chineseCharCount / result.length();
                    // 如果中文字符比例超过5%，认为这是一个有效的中文编码结果
                    if (chineseCharRatio > 0.05) {
                        return result;
                    }
                }
            } catch (Exception e) {
                // Continue trying next charset
            }
        }
        
        // 如果所有中文编码都失败，尝试直接使用UTF-8解码（不进行额外检查）
        try {
            return new String(bytes, "UTF-8");
        } catch (Exception e) {
            // UTF-8 decoding failed
        }
        
        return null;
    }
    
    /**
     * 检测日语编码
     */
    private String detectJapanese(byte[] bytes) {
        String[] japaneseCharsets = {"Shift_JIS", "EUC-JP", "UTF-8"};
        
        for (String charset : japaneseCharsets) {
            try {
                String result = new String(bytes, charset);
                if (containsJapaneseCharacters(result) && isValidDecodedText(result)) {
                    return result;
                }
            } catch (Exception e) {
                // 继续尝试下一个编码
            }
        }
        
        return null;
    }
    
    /**
     * 检测韩语编码
     */
    private String detectKorean(byte[] bytes) {
        String[] koreanCharsets = {"EUC-KR", "UTF-8"};
        
        for (String charset : koreanCharsets) {
            try {
                String result = new String(bytes, charset);
                if (containsKoreanCharacters(result) && isValidDecodedText(result)) {
                    return result;
                }
            } catch (Exception e) {
                // 继续尝试下一个编码
            }
        }
        
        return null;
    }
    
    /**
     * 检测西欧语言编码
     */
    private String detectWestern(byte[] bytes) {
        String[] westernCharsets = {"ISO-8859-1", "windows-1252", "ISO-8859-15"};
        
        for (String charset : westernCharsets) {
            try {
                String result = new String(bytes, charset);
                if (containsWesternCharacters(result) && isValidDecodedText(result)) {
                    return result;
                }
            } catch (Exception e) {
                // 继续尝试下一个编码
            }
        }
        
        return null;
    }
    
    /**
     * 尝试所有编码并选择最佳结果
     * 优先尝试用户指定的编码
     */
    private String tryAllEncodings(byte[] bytes) {
        // 优先尝试用户指定的编码
        String[] allCharsets = {
            "UTF-8", "ISO-8859-1", "windows-1252", "GBK", "GB2312", "Big5",
            "x-windows-950", "x-windows-936", "Shift_JIS", "EUC-JP", "EUC-KR", 
            "ISO-8859-15", "ASCII"
        };
        
        String bestResult = "";
        int bestScore = -1;
        String bestCharset = "";
        
        // 首先检查是否是有效的UTF-8序列
        boolean isValidUtf8 = isValidUTF8Sequence(bytes);
        
        for (String charset : allCharsets) {
            try {
                String result = new String(bytes, charset);
                int score = calculateDecodingQuality(result, charset);
                
                // 如果是有效的UTF-8序列，大幅提高UTF-8编码的优先级
                if (isValidUtf8 && charset.equals("UTF-8")) {
                    score += 200; // 大幅加分，确保UTF-8优先
                }
                
                // 检查是否包含中文字符
                boolean hasChinese = containsChineseCharacters(result);
                if (hasChinese) {
                    // 对于中文编码，如果包含中文字符，额外加分
                    if (charset.equals("GBK") || charset.equals("GB2312") || charset.equals("Big5")) {
                        score += 50; // 中文编码成功解码中文字符，大幅加分
                    }
                }
                
                if (score > bestScore) {
                    // 在选择最佳结果前，检查是否包含明显的乱码字符
                    if (containsObviousGarbledCharacters(result)) {
                        // 如果包含明显的乱码，大幅降低分数
                        score -= 200;
                    }
                    
                    if (score > bestScore) {
                        bestScore = score;
                        bestResult = result;
                        bestCharset = charset;
                    }
                }
            } catch (Exception e) {
                // Continue trying next charset
            }
        }
        
        // 最终检查：如果最佳结果仍然包含明显的乱码字符，返回"Unknown"
        if (containsObviousGarbledCharacters(bestResult)) {
            return context.getString(R.string.unknown);
        }
        
        return bestResult;
    }
    
    /**
     * 检查文本是否包含中文字符
     */
    private boolean containsChineseCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int chineseCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
                (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
                (c >= 0xF900 && c <= 0xFAFF)) {  // CJK兼容汉字
                chineseCharCount++;
            }
        }
        
        // 如果中文字符占比超过5%，认为包含中文（降低阈值）
        return (double) chineseCharCount / text.length() > 0.05;
    }
    
    /**
     * 计算文本中特殊字符的数量
     * 特殊字符定义为：非字母数字、非空格、非常见标点符号的字符
     */
    private int countSpecialCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        
        int specialCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // 如果不是字母数字、空格、常见标点符号，则认为是特殊字符
            if (!Character.isLetterOrDigit(c) && 
                !Character.isWhitespace(c) && 
                c != '-' && c != '(' && c != ')' && c != '[' && c != ']' && 
                c != '.' && c != ',' && c != '!' && c != '?' && c != '\'' && c != '\"') {
                specialCharCount++;
            }
        }
        
        return specialCharCount;
    }
    
    /**
     * 检查文本是否包含日文字符
     */
    private boolean containsJapaneseCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int japaneseCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0x3040 && c <= 0x309F) || // 平假名
                (c >= 0x30A0 && c <= 0x30FF) || // 片假名
                (c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字（包含日文汉字）
                (c >= 0xFF66 && c <= 0xFF9F)) {  // 半角片假名
                japaneseCharCount++;
            }
        }
        
        // 如果日文字符占比超过10%，认为包含日文
        return (double) japaneseCharCount / text.length() > 0.1;
    }
    
    /**
     * 检查文本是否包含韩文字符
     */
    private boolean containsKoreanCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int koreanCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0xAC00 && c <= 0xD7AF) || // 韩文音节
                (c >= 0x1100 && c <= 0x11FF) || // 韩文字母
                (c >= 0x3130 && c <= 0x318F)) {  // 韩文兼容字母
                koreanCharCount++;
            }
        }
        
        // 如果韩文字符占比超过10%，认为包含韩文
        return (double) koreanCharCount / text.length() > 0.1;
    }
    
    /**
     * 检查文本是否包含西欧字符
     */
    private boolean containsWesternCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int westernCharCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // 检查是否是西欧字符（包括扩展拉丁字母）
            if ((c >= 0x0080 && c <= 0x00FF) || // Latin-1补充
                (c >= 0x0100 && c <= 0x017F) || // Latin扩展A
                (c >= 0x0180 && c <= 0x024F) || // Latin扩展B
                (c >= 0x1E00 && c <= 0x1EFF)) { // Latin扩展附加
                westernCharCount++;
            }
        }
        
        // 如果西欧字符占比超过10%，认为包含西欧字符
        return (double) westernCharCount / text.length() > 0.1;
    }
    
    /**
     * 尝试额外的解码方法，专门处理包含问号的元数据
     */
    private String tryAlternativeDecoding(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return metadata;
        }
        
        // 获取原始字节数据
        byte[] originalBytes = metadata.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        
        // 尝试修复常见的编码问题
        String repaired = tryRepairCommonEncodingIssues(originalBytes);
        if (repaired != null && !repaired.contains("?")) {
            return repaired;
        }
        
        // 尝试特殊字符替换
        String withReplacements = replaceProblematicCharacters(metadata);
        
        // 如果仍然包含大量问号，尝试更激进的修复方法
        if (containsTooManyQuestionMarks(withReplacements)) {
            String aggressiveResult = tryAggressiveQuestionMarkRepair(originalBytes);
            if (aggressiveResult != null && !aggressiveResult.equals(withReplacements)) {
                return aggressiveResult;
            }
        }
        
        return withReplacements;
    }
    
    /**
     * 尝试修复常见的编码问题
     * 优化处理UTF-8编码被误判的情况
     */
    private String tryRepairCommonEncodingIssues(byte[] bytes) {
        // 首先检查是否是有效的UTF-8序列（优先处理）
        if (isValidUTF8Sequence(bytes)) {
            try {
                String utf8Result = new String(bytes, "UTF-8");
                if (isValidDecodedText(utf8Result)) {
                    return utf8Result;
                }
            } catch (Exception e) {
                // UTF-8 decoding failed
            }
        }
        
        // 尝试修复UTF-8被当作ISO-8859-1处理的问题
        try {
            // 假设原始字节是UTF-8编码，但被当作ISO-8859-1处理
            // 这种情况下，我们需要将ISO-8859-1字符串转换回原始字节，然后用UTF-8解码
            String isoString = new String(bytes, "ISO-8859-1");
            byte[] originalBytes = isoString.getBytes("ISO-8859-1");
            
            // 检查这些字节是否构成有效的UTF-8序列
            if (isValidUTF8Sequence(originalBytes)) {
                String utf8Result = new String(originalBytes, "UTF-8");
                if (isValidDecodedText(utf8Result)) {
                    return utf8Result;
                }
            }
        } catch (Exception e) {
            // ISO-8859-1 to UTF-8 conversion failed
        }
        
        // 优先尝试中文编码修复
        // 尝试修复GBK被误解析为UTF-8的问题
        try {
            // 将字节作为GBK解码
            String gbkResult = new String(bytes, "GBK");
            
            // 检查结果是否有效
            if (isValidDecodedText(gbkResult) && containsChineseCharacters(gbkResult)) {
                return gbkResult;
            }
        } catch (Exception e) {
            // GBK decoding failed
        }
        
        // 尝试修复GB2312被误解析为UTF-8的问题
        try {
            // 将字节作为GB2312解码
            String gb2312Result = new String(bytes, "GB2312");
            
            // 检查结果是否有效
            if (isValidDecodedText(gb2312Result) && containsChineseCharacters(gb2312Result)) {
                return gb2312Result;
            }
        } catch (Exception e) {
            // GB2312 decoding failed
        }
        
        // 尝试修复Big5被误解析为UTF-8的问题
        try {
            // 将字节作为Big5解码
            String big5Result = new String(bytes, "Big5");
            
            // 检查结果是否有效
            if (isValidDecodedText(big5Result) && containsChineseCharacters(big5Result)) {
                return big5Result;
            }
        } catch (Exception e) {
            // Big5 decoding failed
        }
        
        // 尝试修复双编码问题（例如UTF-8被错误地编码为ISO-8859-1，然后又作为UTF-8处理）
        try {
            // 第一次解码：假设字节是ISO-8859-1编码的UTF-8字节
            String step1 = new String(bytes, "ISO-8859-1");
            byte[] step2Bytes = step1.getBytes("ISO-8859-1");
            
            // 第二次解码：将字节作为UTF-8解码
            String result = new String(step2Bytes, "UTF-8");
            
            // 检查结果是否有效
            if (isValidDecodedText(result) && !result.contains("?")) {
                return result;
            }
        } catch (Exception e) {
            // Double encoding repair failed
        }
        
        // 尝试修复Shift_JIS编码问题（仅在检测到可能的日文字符时）
        try {
            // 将字节作为Shift_JIS解码
            String shiftJisResult = new String(bytes, "Shift_JIS");
            
            // 检查结果是否有效且包含日文字符
            if (isValidDecodedText(shiftJisResult) && containsJapaneseCharacters(shiftJisResult)) {
                return shiftJisResult;
            }
        } catch (Exception e) {
            // Shift_JIS decoding failed
        }
        
        // 尝试修复EUC-JP编码问题（仅在检测到可能的日文字符时）
        try {
            // 将字节作为EUC-JP解码
            String eucJpResult = new String(bytes, "EUC-JP");
            
            // 检查结果是否有效且包含日文字符
            if (isValidDecodedText(eucJpResult) && containsJapaneseCharacters(eucJpResult)) {
                return eucJpResult;
            }
        } catch (Exception e) {
            // EUC-JP decoding failed
        }
        
        return null;
    }
    
    /**
     * 替换有问题的字符
     */
    private String replaceProblematicCharacters(String metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return metadata;
        }
        
        StringBuilder result = new StringBuilder();
        
        for (int i = 0; i < metadata.length(); i++) {
            char c = metadata.charAt(i);
            
            // 替换问号为空格（如果问号不是原始字符的一部分）
            if (c == '?') {
                // 检查前后字符，如果看起来像是编码错误的结果，则替换为空格
                boolean replaceWithSpace = false;
                
                if (i > 0 && i < metadata.length() - 1) {
                    char prev = metadata.charAt(i - 1);
                    char next = metadata.charAt(i + 1);
                    
                    // 如果前后都是拉丁字符或中文字符，中间的问号可能是编码错误
                    if ((isLatinCharacter(prev) || isChineseCharacter(prev)) && 
                        (isLatinCharacter(next) || isChineseCharacter(next))) {
                        replaceWithSpace = true;
                    }
                }
                
                if (replaceWithSpace) {
                    result.append(' ');
                } else {
                    result.append(c);
                }
            } else {
                result.append(c);
            }
        }
        
        return result.toString();
    }
    
    /**
     * 检查字符是否是拉丁字符
     */
    private boolean isLatinCharacter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }
    
    /**
     * 检查字符是否是中文字符
     */
    private boolean isChineseCharacter(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || // CJK统一汉字
               (c >= 0x3400 && c <= 0x4DBF) || // CJK扩展A
               (c >= 0xF900 && c <= 0xFAFF);   // CJK兼容汉字
    }
    
    /**
     * 检查文本是否包含过多问号
     */
    private boolean containsTooManyQuestionMarks(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int questionMarkCount = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '?') {
                questionMarkCount++;
            }
        }
        
        // 如果问号比例超过30%，认为包含过多问号
        double ratio = (double) questionMarkCount / text.length();
        
        return ratio > 0.3;
    }
    
    /**
     * 尝试激进修复问号问题
     */
    private String tryAggressiveQuestionMarkRepair(byte[] originalBytes) {
        if (originalBytes == null || originalBytes.length == 0) {
            return null;
        }
        
        // 优先检查是否是有效的UTF-8序列
        if (isValidUTF8Sequence(originalBytes)) {
            try {
                String utf8Result = new String(originalBytes, "UTF-8");
                if (isValidDecodedText(utf8Result) && !containsObviousGarbledCharacters(utf8Result)) {
                    return utf8Result;
                }
            } catch (Exception e) {
                // UTF-8 decoding failed
            }
        }
        
        // 尝试修复不完整的UTF-8序列
        String repairedUtf8 = repairIncompleteUtf8Sequences(originalBytes);
        if (repairedUtf8 != null && isValidDecodedText(repairedUtf8) && !containsObviousGarbledCharacters(repairedUtf8)) {
            return repairedUtf8;
        }
        
        // 尝试基于上下文修复
        String contextRepaired = repairBasedOnContext(originalBytes);
        if (contextRepaired != null && isValidDecodedText(contextRepaired) && !containsObviousGarbledCharacters(contextRepaired)) {
            return contextRepaired;
        }
        
        // 方法1: 尝试多种编码组合
        String[] encodings = {"UTF-8", "GBK", "Big5", "ISO-8859-1", "windows-1252", "Shift_JIS"};
        
        for (String encoding1 : encodings) {
            try {
                String step1 = new String(originalBytes, encoding1);
                byte[] step2Bytes = step1.getBytes("ISO-8859-1");
                
                for (String encoding2 : encodings) {
                    try {
                        String result = new String(step2Bytes, encoding2);
                        
                        // 检查结果是否有效
                        if (isValidDecodedText(result)) {
                            // 计算问号比例
                            int questionMarkCount = 0;
                            for (int i = 0; i < result.length(); i++) {
                                if (result.charAt(i) == '?') {
                                    questionMarkCount++;
                                }
                            }
                            double ratio = (double) questionMarkCount / result.length();
                            
                            // 如果问号比例低于原始数据，认为修复有效
                            if (ratio < 0.5) {
                                return result;
                            }
                        }
                    } catch (Exception e) {
                        // 忽略异常，继续尝试下一个编码
                    }
                }
            } catch (Exception e) {
                // 忽略异常，继续尝试下一个编码
            }
        }
        
        // 方法2: 尝试智能字符替换
        try {
            String baseString = new String(originalBytes, "ISO-8859-1");
            StringBuilder result = new StringBuilder();
            
            for (int i = 0; i < baseString.length(); i++) {
                char c = baseString.charAt(i);
                
                if (c == '?') {
                    // 检查上下文，尝试智能替换
                    if (i > 0 && i < baseString.length() - 1) {
                        char prev = baseString.charAt(i - 1);
                        char next = baseString.charAt(i + 1);
                        
                        // 如果前后是拉丁字符，替换为空格
                        if (isLatinCharacter(prev) && isLatinCharacter(next)) {
                            result.append(' ');
                            continue;
                        }
                        
                        // 如果前后是中文字符，尝试猜测可能的字符
                        if (isChineseCharacter(prev) || isChineseCharacter(next)) {
                            // 可以根据上下文猜测可能的字符，这里简单替换为空格
                            result.append(' ');
                            continue;
                        }
                    }
                    
                    // 单独的问号或者无法确定上下文，保留
                    result.append('?');
                } else {
                    result.append(c);
                }
            }
            
            String repaired = result.toString();
            if (!repaired.equals(baseString)) {
                return repaired;
            }
        } catch (Exception e) {
            // Smart replacement failed
        }
        
        return null;
    }
    
    /**
     * 检查文本是否包含明显的乱码字符
     */
    private boolean containsObviousGarbledCharacters(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        
        int garbledCharCount = 0;
        int totalCharCount = text.length();
        
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            
            // 检查是否是明显的乱码字符
            // 1. 检查半角片假名字符（通常是编码错误的标志）
            if (c >= 0xFF66 && c <= 0xFF9F) {
                garbledCharCount++;
                continue;
            }
            
            // 2. 检查欧洲扩展字符（可能是Big5被误解析为UTF-8的结果）
            if ((c >= 0x80 && c <= 0xFF) || 
                (c >= 0x100 && c <= 0x17F) || 
                (c >= 0x180 && c <= 0x24F)) {
                garbledCharCount++;
                continue;
            }
            
            // 3. 检查其他可能的乱码字符
            if ((c >= 0x2500 && c <= 0x257F) || // Box Drawing
                (c >= 0x2580 && c <= 0x259F) || // Block Elements
                (c >= 0x25A0 && c <= 0x25FF) || // Geometric Shapes
                (c >= 0x2600 && c <= 0x26FF) || // Miscellaneous Symbols
                (c >= 0x2700 && c <= 0x27BF)) { // Dingbats
                garbledCharCount++;
                continue;
            }
            
            // 4. 检查不常见的Unicode字符
            if (c >= 0x2000 && c <= 0x2FFF) {
                garbledCharCount++;
                continue;
            }
        }
        
        // 如果乱码字符比例超过20%，认为文本包含明显的乱码
        double garbledRatio = (double) garbledCharCount / totalCharCount;
        
        return garbledRatio > 0.2;
    }

    /**
     * 尝试容错UTF-8解码
     * @param bytes 原始字节数据
     * @return 解码后的字符串，如果失败则返回null
     */
    private String tryFaultTolerantUTF8Decoding(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        
        try {
            // 首先尝试标准UTF-8解码
            String standardResult = new String(bytes, "UTF-8");
            if (isValidDecodedText(standardResult) && !containsObviousGarbledCharacters(standardResult)) {
                return standardResult;
            }
        } catch (Exception e) {
            // Standard UTF-8 decoding failed
        }
        
        // 尝试修复常见的UTF-8编码问题
        try {
            // 检查是否是Latin1编码的UTF-8字节
            String latin1Decoded = new String(bytes, "ISO-8859-1");
            byte[] reencodedBytes = latin1Decoded.getBytes("UTF-8");
            
            // 检查重新编码后的字节是否形成有效的UTF-8序列
            if (isValidUTF8Sequence(reencodedBytes)) {
                String repairedResult = new String(reencodedBytes, "UTF-8");
                if (isValidDecodedText(repairedResult) && !containsObviousGarbledCharacters(repairedResult)) {
                    return repairedResult;
                }
            }
        } catch (Exception e) {
            // Latin1->UTF-8 conversion failed
        }
        
        // 尝试逐字节修复UTF-8序列
        try {
            String repairedResult = repairUTF8Sequences(bytes);
            if (repairedResult != null && isValidDecodedText(repairedResult) && !containsObviousGarbledCharacters(repairedResult)) {
                return repairedResult;
            }
        } catch (Exception e) {
            // Byte-by-byte UTF-8 repair failed
        }
        
        return null;
    }
    
    /**
     * 修复损坏的UTF-8字节序列
     * @param bytes 原始字节数据
     * @return 修复后的字符串，如果无法修复则返回null
     */
    private String repairUTF8Sequences(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        
        ByteArrayOutputStream fixedBytes = new ByteArrayOutputStream();
        int i = 0;
        
        while (i < bytes.length) {
            byte b = bytes[i];
            
            if ((b & 0x80) == 0) {
                // ASCII字符 (0xxxxxxx)
                fixedBytes.write(b);
                i++;
            } else if ((b & 0xE0) == 0xC0) {
                // 2字节序列 (110xxxxx)
                if (i + 1 < bytes.length && (bytes[i + 1] & 0xC0) == 0x80) {
                    fixedBytes.write(b);
                    fixedBytes.write(bytes[i + 1]);
                    i += 2;
                } else {
                    // 无效序列，跳过或替换
                    fixedBytes.write('?');
                    i++;
                }
            } else if ((b & 0xF0) == 0xE0) {
                // 3字节序列 (1110xxxx)
                if (i + 2 < bytes.length && 
                    (bytes[i + 1] & 0xC0) == 0x80 && 
                    (bytes[i + 2] & 0xC0) == 0x80) {
                    fixedBytes.write(b);
                    fixedBytes.write(bytes[i + 1]);
                    fixedBytes.write(bytes[i + 2]);
                    i += 3;
                } else {
                    // 无效序列，跳过或替换
                    fixedBytes.write('?');
                    i++;
                }
            } else if ((b & 0xF8) == 0xF0) {
                // 4字节序列 (11110xxx)
                if (i + 3 < bytes.length && 
                    (bytes[i + 1] & 0xC0) == 0x80 && 
                    (bytes[i + 2] & 0xC0) == 0x80 && 
                    (bytes[i + 3] & 0xC0) == 0x80) {
                    fixedBytes.write(b);
                    fixedBytes.write(bytes[i + 1]);
                    fixedBytes.write(bytes[i + 2]);
                    fixedBytes.write(bytes[i + 3]);
                    i += 4;
                } else {
                    // 无效序列，跳过或替换
                    fixedBytes.write('?');
                    i++;
                }
            } else {
                // 无效的UTF-8起始字节，跳过或替换
                fixedBytes.write('?');
                i++;
            }
        }
        
        try {
            return fixedBytes.toString("UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 尝试修复服务器将UTF-8当作Latin1处理的情况
     * @param bytes 原始字节数据
     * @return 修复后的字符串，如果无法修复则返回null
     */
    private String tryFixServerLatin1Handling(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        
        try {
            // 检查是否是双重编码的情况：UTF-8字节被当作Latin1编码，然后再次编码为UTF-8
            // 先用Latin1解码，再用UTF-8编码
            String latin1Decoded = new String(bytes, "ISO-8859-1");
            byte[] utf8Bytes = latin1Decoded.getBytes("UTF-8");
            
            // 检查是否形成了有效的UTF-8序列
            if (isValidUTF8Sequence(utf8Bytes)) {
                String result = new String(utf8Bytes, "UTF-8");
                if (isValidDecodedText(result) && !containsObviousGarbledCharacters(result)) {
                    return result;
                }
            }
            
            // 尝试另一种常见情况：UTF-8字节被当作Latin1编码，然后又当作GBK编码
            String gbkDecoded = new String(utf8Bytes, "GBK");
            if (isValidDecodedText(gbkDecoded) && !containsObviousGarbledCharacters(gbkDecoded)) {
                return gbkDecoded;
            }
            
            // 尝试Windows-1252编码（Latin1的超集）
            String win1252Decoded = new String(bytes, "windows-1252");
            byte[] win1252ToUtf8 = win1252Decoded.getBytes("UTF-8");
            
            if (isValidUTF8Sequence(win1252ToUtf8)) {
                String result = new String(win1252ToUtf8, "UTF-8");
                if (isValidDecodedText(result) && !containsObviousGarbledCharacters(result)) {
                    return result;
                }
            }
            
        } catch (Exception e) {
            // Server Latin1 handling repair failed
        }
        
        return null;
    }
}

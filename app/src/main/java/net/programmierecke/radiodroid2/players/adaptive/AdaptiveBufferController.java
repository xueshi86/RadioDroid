package net.programmierecke.radiodroid2.players.adaptive;

import android.os.SystemClock;

/**
 * 会话级自适应缓冲控制器。
 *
 * <p>设计约束（与产品要求一致）：</p>
 * <ul>
 *     <li>完全自动：没有任何用户可见的档位选择；</li>
 *     <li>不做记忆：状态只存在于当前播放会话内存中，换台/停止即丢弃，
 *         因为同一电台在不同网络、不同时段的表现完全不同；</li>
 *     <li>不依赖远程查询：所有判定只使用本地可得的缓冲进度、到达速率与网络能力。</li>
 * </ul>
 *
 * <p>缓冲策略（以用户听感为核心，而不是固定加大秒数）：</p>
 * <ul>
 *     <li>健康电台保持低延迟：快速起播 1.5 秒，任何情况下有意落后直播不超过 8 秒；</li>
 *     <li>出现真实中断后按实测中断时长计算缓冲目标 {@code clamp(1.5 * 最近最大中断 + 1s, 3s, 8s)}，
 *         下一次中断时等待缓冲达到目标再恢复播放，单次等待最多 10 秒，界面以黄灯进度呈现；</li>
 *     <li>是否值得蓄缓冲按收益比判断：到达速率 A 达到电台名义码率 P 的 75% 及以上才蓄缓冲，
 *         低于该比例时保持低延迟断续播放并提示源站速度不足，不反复等待；</li>
 *     <li>缓冲目标已达上限仍继续中断时，停止继续加码并标记为源站受限，避免反复蓄缓冲的循环；</li>
 *     <li>缓冲参数通过可运行时调整的 LoadControl 直接生效，不需要重建播放器。</li>
 * </ul>
 */
public final class AdaptiveBufferController {

    public enum Quality {
        UNKNOWN, GOOD, FAIR, POOR
    }

    public enum Reason {
        NONE, WARMUP, BUFFERING, LOW_BANDWIDTH, UNSTABLE, OFFLINE, STALLED, URL_INVALID,
        /** 出声后水位偏低（仍能播但余量少）：黄色灯的说明文案，避免黄灯配「连接稳定」的矛盾 */
        LOW_BUFFER,
        /** 到达码率长期低于电台名义码率：问题在电台源站速度，而不是用户网络 */
        UNDER_SPEED,
        /** 正在有意建立缓冲以减少后续中断（黄灯 + x/目标秒数进度） */
        CUSHIONING
    }

    /** 时间源：便于单元测试注入虚拟时钟；生产环境使用系统单调时钟 */
    interface Clock {
        long elapsedRealtime();
    }

    private final Clock clock;

    // ===== 基线参数（健康电台：快速起播、低延迟） =====
    static final int BASELINE_START_BUFFER_MS = 1_500;
    static final int BASELINE_REBUFFER_MS = 2_500;
    static final int BASELINE_MIN_BUFFER_MS = 2_500;
    /** 有意落后直播的上限：8 秒（所有设备与网络类型统一） */
    static final int BASELINE_MAX_BUFFER_MS = 8_000;

    // ===== 蓄缓冲策略 =====
    static final int MIN_CUSHION_MS = 3_000;
    static final int MAX_CUSHION_MS = 8_000;
    /** 单次蓄缓冲最多等待时长；超时后放行已有缓冲，不再继续让用户干等 */
    static final int MAX_CUSHION_WAIT_MS = 10_000;
    /** 等待超时后的放行门槛：只要有少量可播数据就恢复，不再等满缓冲目标 */
    static final int AFTER_WAIT_CAP_RESUME_MS = 200;
    /** 缓冲目标 = 1.5 × 最近最大中断 + 1 秒 */
    private static final long CUSHION_GAP_EXTRA_MS = 1_000L;
    /** 中断记忆窗口：超过该时长没有新中断，缓冲目标自然衰减回低延迟 */
    private static final long GAP_MEMORY_MS = 120_000L;
    /** 过短的播放器状态抖动不算一次真实听感中断 */
    private static final long MIN_RECORDED_GAP_MS = 300L;
    /**
     * 缓冲已达上限并刚蓄满过，仍在该窗口内再次中断：说明源站无法靠蓄缓冲平抑，
     * 停止继续蓄缓冲，避免「等待 10 秒→再断→再等待」的循环。
     */
    private static final long CUSHION_STABILIZE_WINDOW_MS = 120_000L;
    private static final int MAX_GAP_HISTORY = 8;

    /** 到达速率低于名义码率该比例时判定为源站速度不足；同时也是蓄缓冲的收益门槛 */
    static final long BENEFIT_RATIO_MIN_PERCENT = 75L;
    /** 到达速率统计窗口：15 秒有效加载时间（不含缓冲已满主动暂停下载的时间） */
    static final long ARRIVAL_WINDOW_MS = 15_000L;

    /**
     * 放弃阈值：出过声后连续缓冲该时长仍无可播数据——上游已死，
     * 继续挂着只会让用户面对一个「正在播放」却无声的假播放状态。
     */
    private static final long PLAYING_GIVE_UP_MS = 30_000L;
    /** 从未出声的起播阶段：连续缓冲超过该时长即放弃（慢服务器也给足机会） */
    private static final long STARTUP_BUFFERING_GIVE_UP_MS = 45_000L;
    /** 从未出声的起播阶段：覆盖「反复小步缓冲始终凑不齐 1 秒音频」的滴流场景 */
    private static final long STARTUP_TOTAL_GIVE_UP_MS = 120_000L;

    // ===== 指示灯分档：以「用户实际听感」为准，不以水位绝对值定色 =====
    /** 变好方向（转绿灯）需要的连续稳定时长；变差方向一律立即生效 */
    private static final long IMPROVE_CONFIRM_MS = 4_000L;
    /** 出声后：最近该窗口内出现过中断（重缓冲/停滞），只能黄灯 */
    private static final long INTERRUPTION_MEMORY_MS = 30_000L;
    /** 出声后：一次重缓冲超过该时长，用户已经明确听到断音 → 红灯 */
    private static final long AUDIBLE_REBUFFER_MS = 4_000L;
    /** 出声后：水位低于该值随时可能断 → 黄灯；高于它且无中断就是一绿灯，与具体秒数无关 */
    private static final long RISKY_BUFFER_MS = 1_500L;
    /** 数据到达的保持窗口：平滑相邻两次采样之间的空档，避免呼吸断断续续 */
    private static final long DATA_ACTIVE_HOLD_MS = 3_000L;
    /** 起播余量窗口：刚出声的这段时间里，播放器状态抖动（READY 后立刻再报 BUFFERING）都不算中断 */
    private static final long PLAYBACK_SETTLE_MS = 3_000L;

    private boolean sessionActive;

    /** 名义音频码率；<=0 表示尚未得知，此时不做源站速度判定，避免误报 */
    private int stationBitrateBps;
    private long bandwidthEstimateBps = -1L;

    // ===== 到达速率统计（有效加载时间） =====
    private long lastBytesSampleAt;
    private long lastBytesSampleValue;
    private long arrivalActiveMs;
    private long arrivalActiveBytes;
    private long measuredArrivalBitrateBps = -1L;
    private boolean underSpeed;
    /** LoadControl 当前是否处于加载状态；缓冲已满主动暂停下载的时间不计入源站速度 */
    private boolean loadingActive = true;

    // ===== 蓄缓冲状态 =====
    private final long[] recentGapDurationsMs = new long[MAX_GAP_HISTORY];
    private final long[] recentGapRecordedAt = new long[MAX_GAP_HISTORY];
    private int recentGapCount;
    private int nextGapIndex;
    private long lastGapRecordedAt;
    /** 当前学习到的缓冲目标（0 表示不蓄缓冲，保持低延迟） */
    private int cushionTargetMs;
    /** 本次中断是否正在有意蓄缓冲（黄灯进度态） */
    private boolean cushioningActive;
    /** 本次蓄缓冲使用的目标；记录中断时不把有意等待的时间算成源站中断 */
    private int cushioningEpisodeTargetMs;
    private int cushionProgressMs;
    /** 本次中断等待已超过上限，主动放行恢复播放 */
    private boolean cushionWaitCapped;
    /** 上一次实际执行过蓄缓冲的目标与恢复时刻，用于识别反复蓄缓冲无效的上限场景 */
    private int lastAppliedCushionTargetMs;
    private long lastCushionResumeAt;
    /** 缓冲已达上限仍反复中断：停止继续蓄缓冲 */
    private boolean sourceLimited;

    private boolean giveUpRequested;

    private Quality quality = Quality.UNKNOWN;
    private Reason reason = Reason.WARMUP;
    private Quality candidateQuality = Quality.UNKNOWN;
    private long candidateSince;

    private long sessionStartAt;
    private long lastTickAt;
    private long lastBufferedMs = -1L;
    private long stallSince = -1L;
    private boolean readySeen;
    private boolean buffering;
    private long bufferingSince = -1L;

    /** 本次中断的实际断流结束时刻（字节/缓冲重新到达），用于排除有意蓄缓冲等待时间 */
    private long gapDataResumeAt;
    /** 本次中断是否发生在播放出声之后（只有出声后的中断才计入听感中断） */
    private boolean rebufferGapInProgress;
    /** 中断期间断过网：这是用户网络问题，不计入电台中断历史 */
    private boolean gapDisqualifiedByOffline;
    /** 用户主动回到直播边缘后的一小段时间内，忽略该操作本身引起的缓冲，不计入中断历史 */
    private long ignoreRebufferGapUntil;

    private long lastRebufferAt = -1L;

    private boolean networkAvailable = true;
    private boolean urlInvalid;

    /** 本会话曾播放到的最大位置：只有真正出过声才认为“起播成功” */
    private long maxPlaybackPositionMs;
    /** 首次出声（播放位置开始前进）的时刻；起播阶段的黄灯到此结束，统计从此刻清零 */
    private long firstAudioAt;

    /** 最近一次「数据到达」（缓冲增长）的时刻 */
    private long lastDataArrivedAt;
    /**
     * 指示灯是否呼吸：true = 正在干活（拉数据/蓄缓冲/重试），false = 状态稳定或终态。
     * 语义对用户是「闪=在努力，稳=放心听」。
     */
    private boolean pulseActive;

    public AdaptiveBufferController() {
        this(SystemClock::elapsedRealtime);
    }

    AdaptiveBufferController(Clock clock) {
        this.clock = clock;
    }

    /** 是否已经真正播放过音频（而不是仅仅到达 READY） */
    private boolean hasPlayedAudio() {
        return maxPlaybackPositionMs > 0L;
    }

    // ==================== 会话生命周期 ====================

    public synchronized void onSessionStart(boolean lowRam, boolean metered, boolean bluetooth,
                                            boolean hls, int stationBitrateHintBps) {
        // 低内存机型与计量网络同样允许有限蓄缓冲：统一受 8 秒目标 / 10 秒等待上限约束，
        // 不再在起播阶段直接禁止蓄缓冲；下面参数仅保留接口兼容与后续扩展能力
        this.sessionActive = true;
        this.stationBitrateBps = stationBitrateHintBps > 0 ? stationBitrateHintBps : 0;
        this.bandwidthEstimateBps = -1L;

        resetAdaptiveHistory();

        this.giveUpRequested = false;
        this.quality = Quality.UNKNOWN;
        this.reason = Reason.WARMUP;
        this.candidateQuality = Quality.UNKNOWN;
        this.candidateSince = 0L;
        this.sessionStartAt = clock.elapsedRealtime();
        this.lastTickAt = 0L;
        this.lastBufferedMs = -1L;
        this.stallSince = -1L;
        this.readySeen = false;
        this.buffering = false;
        this.bufferingSince = -1L;
        this.gapDataResumeAt = 0L;
        this.rebufferGapInProgress = false;
        this.gapDisqualifiedByOffline = false;
        this.lastRebufferAt = -1L;
        this.networkAvailable = true;
        this.urlInvalid = false;
        this.maxPlaybackPositionMs = 0L;
        this.firstAudioAt = 0L;
        this.lastDataArrivedAt = 0L;
        this.pulseActive = false;
    }

    public synchronized void onSessionEnd() {
        sessionActive = false;
        cushioningActive = false;
        cushionWaitCapped = false;
        cushioningEpisodeTargetMs = 0;
        giveUpRequested = false;
        // 保留最近一次质量/原因，供停止后的界面说明使用；下一次 onSessionStart 会重置
    }

    /**
     * 播放器被重建（解码器看门狗回退、回到直播边缘）后调用：
     * 重置与播放器实例绑定的一次性状态与中断/速率统计，
     * 避免重建期间的断流被误记为电台中断或源站速度不足。
     */
    public synchronized void onPlayerRecreated() {
        resetPlaybackInstanceState();
        resetAdaptiveHistory();
        loadingActive = true;
    }

    /** 用户主动回到直播边缘：恢复低延迟基线，清空本次会话学到的不稳定记忆 */
    public synchronized void onSeekToLiveEdge() {
        long now = clock.elapsedRealtime();
        resetAdaptiveHistory();
        // 保留播放器实例与已出声状态（HLS 直接 seek 不重建播放器），只清理自适应统计
        rebufferGapInProgress = false;
        gapDataResumeAt = 0L;
        gapDisqualifiedByOffline = false;
        if (buffering) {
            bufferingSince = now;
        }
        stallSince = -1L;
        lastBufferedMs = -1L;
        lastRebufferAt = -1L;
        ignoreRebufferGapUntil = now + 5_000L;
        giveUpRequested = false;
        quality = Quality.UNKNOWN;
        reason = Reason.WARMUP;
        candidateQuality = Quality.UNKNOWN;
        candidateSince = 0L;
    }

    private void resetPlaybackInstanceState() {
        readySeen = false;
        buffering = false;
        bufferingSince = -1L;
        stallSince = -1L;
        lastBufferedMs = -1L;
        lastTickAt = 0L;
        gapDataResumeAt = 0L;
        rebufferGapInProgress = false;
        gapDisqualifiedByOffline = false;
    }

    private void resetAdaptiveHistory() {
        clearGapHistory();
        lastGapRecordedAt = 0L;
        lastRebufferAt = -1L;
        cushionTargetMs = 0;
        cushioningActive = false;
        cushioningEpisodeTargetMs = 0;
        cushionProgressMs = 0;
        cushionWaitCapped = false;
        lastAppliedCushionTargetMs = 0;
        lastCushionResumeAt = 0L;
        sourceLimited = false;
        ignoreRebufferGapUntil = 0L;

        lastBytesSampleAt = 0L;
        lastBytesSampleValue = 0L;
        arrivalActiveMs = 0L;
        arrivalActiveBytes = 0L;
        measuredArrivalBitrateBps = -1L;
        underSpeed = false;
        loadingActive = true;
    }

    private void clearGapHistory() {
        for (int i = 0; i < MAX_GAP_HISTORY; i++) {
            recentGapDurationsMs[i] = 0L;
            recentGapRecordedAt[i] = 0L;
        }
        recentGapCount = 0;
        nextGapIndex = 0;
    }

    // ==================== 播放器事件 ====================

    public synchronized void onReady() {
        if (!sessionActive) {
            return;
        }
        long now = clock.elapsedRealtime();
        if (buffering) {
            finishBufferingGap(now);
        }
        readySeen = true;
        buffering = false;
        bufferingSince = -1L;
    }

    public synchronized void onBuffering(boolean nowBuffering) {
        if (!sessionActive) {
            return;
        }
        if (nowBuffering == buffering) {
            return;
        }
        long now = clock.elapsedRealtime();
        if (nowBuffering) {
            buffering = true;
            bufferingSince = now;
            gapDataResumeAt = 0L;
            rebufferGapInProgress = false;
            gapDisqualifiedByOffline = false;
            cushioningActive = false;
            cushionWaitCapped = false;
            cushionProgressMs = 0;
            cushioningEpisodeTargetMs = 0;
            // 首次 READY 之前的缓冲属于正常起播，不计入中断与蓄缓冲；
            // 「回到直播边缘」操作本身引发的短暂缓冲同样忽略，避免污染中断历史
            if (readySeen && hasPlayedAudio() && now > ignoreRebufferGapUntil) {
                rebufferGapInProgress = true;
                lastRebufferAt = now;
                maybeStartCushioning(now);
            }
        } else {
            finishBufferingGap(now);
            buffering = false;
            bufferingSince = -1L;
        }
    }

    /**
     * 数据源收到音频字节（由加载线程调用，频率约每秒数次）。
     * 用于精确记录一次中断的断流结束时刻，避免把有意蓄缓冲的等待时间计入中断时长。
     */
    public synchronized void onDataArrived() {
        onDataArrived(clock.elapsedRealtime());
    }

    synchronized void onDataArrived(long atElapsedMs) {
        if (!sessionActive) {
            return;
        }
        if (buffering && rebufferGapInProgress && gapDataResumeAt == 0L) {
            gapDataResumeAt = atElapsedMs;
        }
    }

    /** 中断结束（恢复就绪或离开缓冲态）时结算本次中断 */
    private void finishBufferingGap(long now) {
        if (rebufferGapInProgress) {
            long outageEnd = gapDataResumeAt > 0L ? gapDataResumeAt : now;
            long gapMs = Math.max(0L, outageEnd - bufferingSince);
            if (cushioningEpisodeTargetMs > 0) {
                lastAppliedCushionTargetMs = cushioningEpisodeTargetMs;
                lastCushionResumeAt = now;
            }
            if (!gapDisqualifiedByOffline && gapMs >= MIN_RECORDED_GAP_MS) {
                recordGap(gapMs, now);
            }
            rebufferGapInProgress = false;
        }
        cushioningActive = false;
        cushionWaitCapped = false;
        cushionProgressMs = 0;
        cushioningEpisodeTargetMs = 0;
        gapDataResumeAt = 0L;
        gapDisqualifiedByOffline = false;
    }

    private void maybeStartCushioning(long now) {
        if (!networkAvailable || urlInvalid) {
            return;
        }
        if (underSpeed || sourceLimited) {
            return;
        }
        int target = cushionTargetMs;
        if (target <= 0) {
            // 第一次中断只用于学习真实中断时长，不额外改变恢复门槛
            return;
        }
        if (target >= MAX_CUSHION_MS
                && lastAppliedCushionTargetMs >= MAX_CUSHION_MS
                && lastCushionResumeAt > 0L
                && now - lastCushionResumeAt <= CUSHION_STABILIZE_WINDOW_MS) {
            // 已用最大缓冲仍迅速再次中断：源站无法靠蓄缓冲平抑，停止继续加码
            sourceLimited = true;
            cushionTargetMs = 0;
            return;
        }
        cushioningActive = true;
        cushioningEpisodeTargetMs = target;
        cushionProgressMs = 0;
        cushionWaitCapped = false;
    }

    public synchronized void onBandwidthEstimate(long bitrateEstimateBps) {
        if (bitrateEstimateBps > 0) {
            bandwidthEstimateBps = bitrateEstimateBps;
        }
    }

    public synchronized void onAudioBitrate(int bitrateBps) {
        if (bitrateBps > 0) {
            stationBitrateBps = bitrateBps;
            if (measuredArrivalBitrateBps > 0L) {
                refreshUnderSpeedFromMeasurement(clock.elapsedRealtime());
            }
        }
    }

    /** 当前实测到达码率是否低于电台名义码率的 75%（源站速度不足） */
    public synchronized boolean isUnderSpeed() {
        return underSpeed;
    }

    /** 加载器加载状态变化（由自适应 LoadControl 在状态切换时通知） */
    public synchronized void onLoadingActiveChanged(boolean active) {
        loadingActive = active;
    }

    /**
     * 会话累计已接收音频字节数（每次周期 tick 上报一次）。
     * 仅在真实播放出声后、网络可用且加载器处于加载状态时累计有效时间与字节，
     * 按 {@link #ARRIVAL_WINDOW_MS} 窗口估算实际到达码率。
     */
    public synchronized void onBytesTransferred(long cumulativeBytes) {
        if (!sessionActive) {
            return;
        }
        long now = clock.elapsedRealtime();
        if (!hasPlayedAudio() || !networkAvailable) {
            lastBytesSampleAt = now;
            lastBytesSampleValue = cumulativeBytes;
            arrivalActiveMs = 0L;
            arrivalActiveBytes = 0L;
            return;
        }
        if (lastBytesSampleAt == 0L) {
            lastBytesSampleAt = now;
            lastBytesSampleValue = cumulativeBytes;
            return;
        }
        long dt = now - lastBytesSampleAt;
        long delta = cumulativeBytes - lastBytesSampleValue;
        lastBytesSampleAt = now;
        lastBytesSampleValue = cumulativeBytes;
        if (dt <= 0L) {
            return;
        }
        if (delta < 0L) {
            // 会话内字节计数被重置（如切换了流地址）：重新开始统计
            arrivalActiveMs = 0L;
            arrivalActiveBytes = 0L;
            measuredArrivalBitrateBps = -1L;
            boolean wasUnderSpeed = underSpeed;
            underSpeed = false;
            if (wasUnderSpeed) {
                recomputeCushionTarget(now);
            }
            return;
        }
        if (!loadingActive) {
            // 缓冲已满、加载器主动暂停下载：这段时间不代表源站速度，不计入窗口
            return;
        }
        arrivalActiveMs += dt;
        arrivalActiveBytes += delta;
        if (arrivalActiveMs >= ARRIVAL_WINDOW_MS) {
            measuredArrivalBitrateBps = arrivalActiveBytes * 8000L / arrivalActiveMs;
            arrivalActiveMs = 0L;
            arrivalActiveBytes = 0L;
            refreshUnderSpeedFromMeasurement(now);
        }
    }

    private void refreshUnderSpeedFromMeasurement(long now) {
        boolean wasUnderSpeed = underSpeed;
        underSpeed = stationBitrateBps > 0
                && measuredArrivalBitrateBps > 0
                && measuredArrivalBitrateBps * 100L < stationBitrateBps * BENEFIT_RATIO_MIN_PERCENT;
        if (underSpeed) {
            // 源站速度不足：任何蓄缓冲都填不满播放消耗，保持低延迟断续播放，不做无谓等待
            cushionTargetMs = 0;
            cushioningActive = false;
            cushionWaitCapped = false;
            cushionProgressMs = 0;
            cushioningEpisodeTargetMs = 0;
        } else if (wasUnderSpeed) {
            recomputeCushionTarget(now);
        }
    }

    public synchronized void onConnectivityChanged(boolean available) {
        networkAvailable = available;
        long now = clock.elapsedRealtime();
        if (!available) {
            setQualityImmediately(Quality.POOR, Reason.OFFLINE);
            if (rebufferGapInProgress) {
                gapDisqualifiedByOffline = true;
            }
            cushioningActive = false;
            cushionWaitCapped = false;
            cushionProgressMs = 0;
            cushioningEpisodeTargetMs = 0;
            // 离线期间没有字节不是源站慢：清空采样基线
            lastBytesSampleAt = 0L;
            lastBytesSampleValue = 0L;
            arrivalActiveMs = 0L;
            arrivalActiveBytes = 0L;
            measuredArrivalBitrateBps = -1L;
            underSpeed = false;
        } else if (sessionActive) {
            // 网络恢复后重新进入预热，避免立刻用旧估计误判
            candidateSince = now;
            candidateQuality = Quality.FAIR;
            lastBytesSampleAt = 0L;
            lastBytesSampleValue = 0L;
            arrivalActiveMs = 0L;
            arrivalActiveBytes = 0L;
        }
    }

    public synchronized void onUrlInvalid() {
        urlInvalid = true;
        cushioningActive = false;
        cushionWaitCapped = false;
        cushionProgressMs = 0;
        setQualityImmediately(Quality.POOR, Reason.URL_INVALID);
    }

    public synchronized boolean isUrlInvalid() {
        return urlInvalid;
    }

    // ==================== 周期检测（由现有 2 秒缓冲轮询驱动） ====================

    public synchronized void onBufferTick(long bufferedMs, long playbackPositionMs) {
        if (!sessionActive) {
            return;
        }
        long now = clock.elapsedRealtime();

        if (playbackPositionMs > maxPlaybackPositionMs) {
            maxPlaybackPositionMs = playbackPositionMs;
        }
        if (firstAudioAt == 0L && maxPlaybackPositionMs > 0L) {
            // 刚刚出第一声：起播阶段的黄灯立刻结束；自适应统计从此刻清零重新开始
            firstAudioAt = now;
            resetStatsAtFirstAudio();
            setQualityImmediately(Quality.GOOD, Reason.NONE);
        }

        if (bufferedMs >= 0) {
            boolean progressing = lastBufferedMs < 0 || bufferedMs > lastBufferedMs;
            if (progressing && lastBufferedMs >= 0) {
                // 缓冲确实在增长：这一刻有数据到达，供「呼吸」判定使用
                lastDataArrivedAt = now;
            }
            if (readySeen && !progressing && bufferedMs < 1000L) {
                if (stallSince < 0) {
                    stallSince = now;
                }
            } else {
                stallSince = -1L;
            }
            lastBufferedMs = bufferedMs;
        }
        lastTickAt = now;

        updateCushioningProgress(now, bufferedMs);
        decayExpiredCushion(now);
        evaluateQuality(now, bufferedMs);
        evaluateGiveUp(now);
        evaluatePulse(now, bufferedMs);
    }

    /** 起播出声后清零统计：起播阶段的抖动、字节采样都不算作自适应依据 */
    private void resetStatsAtFirstAudio() {
        clearGapHistory();
        lastGapRecordedAt = 0L;
        cushionTargetMs = 0;
        cushioningActive = false;
        cushioningEpisodeTargetMs = 0;
        cushionProgressMs = 0;
        cushionWaitCapped = false;
        lastAppliedCushionTargetMs = 0;
        lastCushionResumeAt = 0L;
        sourceLimited = false;
        lastRebufferAt = -1L;
        stallSince = -1L;
        lastBytesSampleAt = 0L;
        lastBytesSampleValue = 0L;
        arrivalActiveMs = 0L;
        arrivalActiveBytes = 0L;
        measuredArrivalBitrateBps = -1L;
        underSpeed = false;
    }

    private void updateCushioningProgress(long now, long bufferedMs) {
        if (!cushioningActive) {
            return;
        }
        int target = cushioningEpisodeTargetMs;
        long buffered = Math.max(0L, bufferedMs);
        cushionProgressMs = (int) Math.min(buffered, (long) target);
        if (bufferingSince >= 0 && now - bufferingSince >= MAX_CUSHION_WAIT_MS) {
            // 单次蓄缓冲最多等 10 秒：放行已有数据恢复播放，避免无限干等
            cushionWaitCapped = true;
            cushioningActive = false;
        }
    }

    /** 超过中断记忆窗口没有新中断时，让缓冲目标自然衰减回低延迟 */
    private void decayExpiredCushion(long now) {
        if (cushioningActive || cushionTargetMs <= 0 || lastGapRecordedAt <= 0L) {
            return;
        }
        if (now - lastGapRecordedAt <= GAP_MEMORY_MS) {
            return;
        }
        recomputeCushionTarget(now);
    }

    private void recordGap(long gapMs, long now) {
        recentGapDurationsMs[nextGapIndex] = gapMs;
        recentGapRecordedAt[nextGapIndex] = now;
        nextGapIndex = (nextGapIndex + 1) % MAX_GAP_HISTORY;
        if (recentGapCount < MAX_GAP_HISTORY) {
            recentGapCount++;
        }
        lastGapRecordedAt = now;
        recomputeCushionTarget(now);
    }

    private long maxRecentGapMs(long now) {
        long max = 0L;
        for (int i = 0; i < recentGapCount; i++) {
            if (now - recentGapRecordedAt[i] <= GAP_MEMORY_MS
                    && recentGapDurationsMs[i] > max) {
                max = recentGapDurationsMs[i];
            }
        }
        return max;
    }

    private void recomputeCushionTarget(long now) {
        if (!sessionActive || underSpeed || sourceLimited) {
            cushionTargetMs = 0;
            return;
        }
        long maxGap = maxRecentGapMs(now);
        if (maxGap <= 0L) {
            cushionTargetMs = 0;
            return;
        }
        long target = maxGap * 3L / 2L + CUSHION_GAP_EXTRA_MS;
        target = Math.max(MIN_CUSHION_MS, Math.min(MAX_CUSHION_MS, target));
        long ratioPercent = arrivalRatioPercent();
        if (ratioPercent > 0L && ratioPercent < 100L) {
            // 源站略慢于实时（75% ≤ A/P < 100%）时，按 A/P 折算 10 秒内能蓄到的媒体时长
            long waitLimited = MAX_CUSHION_WAIT_MS * ratioPercent / 100L;
            if (waitLimited < target) {
                target = Math.max(MIN_CUSHION_MS, waitLimited);
            }
        }
        cushionTargetMs = (int) target;
    }

    private long arrivalRatioPercent() {
        if (stationBitrateBps <= 0 || measuredArrivalBitrateBps <= 0L) {
            return -1L;
        }
        return measuredArrivalBitrateBps * 100L / stationBitrateBps;
    }

    /**
     * 呼吸判定（灯「在不活着」的表达层）：
     * <ul>
     *     <li>终态（无网络 / 地址失效 / 放弃止损）→ 静态；</li>
     *     <li>尚未出声 → 有数据到达才呼吸；</li>
     *     <li>红灯 → 重缓冲/停滞重试时呼吸；</li>
     *     <li>绿灯 → 常亮；</li>
     *     <li>黄灯 → 水位偏低、正在蓄缓冲或仍在拉数据时呼吸。</li>
     * </ul>
     */
    private void evaluatePulse(long now, long bufferedMs) {
        if (!sessionActive) {
            pulseActive = false;
            return;
        }
        if (!networkAvailable || urlInvalid || giveUpRequested) {
            pulseActive = false;
            return;
        }
        boolean dataActive = now - lastDataArrivedAt < DATA_ACTIVE_HOLD_MS;
        boolean interrupted = buffering || stallSince >= 0;

        if (!readySeen || !hasPlayedAudio()) {
            pulseActive = dataActive;
            return;
        }
        switch (quality) {
            case POOR:
                pulseActive = interrupted || (reason == Reason.LOW_BANDWIDTH && dataActive);
                break;
            case FAIR:
                pulseActive = interrupted || bufferedMs < RISKY_BUFFER_MS || dataActive;
                break;
            case GOOD:
            default:
                pulseActive = false;
                break;
        }
    }

    private void evaluateQuality(long now, long bufferedMs) {
        if (!networkAvailable) {
            setQualityImmediately(Quality.POOR, Reason.OFFLINE);
            return;
        }
        if (urlInvalid) {
            setQualityImmediately(Quality.POOR, Reason.URL_INVALID);
            return;
        }

        if (readySeen && hasPlayedAudio()) {
            classifyPlaying(now, bufferedMs);
            return;
        }

        // 尚未出声：一律灰色。起播超 30 秒仍无音频才升级为红色「电台无响应」
        if (buffering && now - sessionStartAt > 30_000L) {
            setQualityImmediately(Quality.POOR, Reason.STALLED);
            return;
        }
        if (buffering) {
            setQualityImmediately(Quality.UNKNOWN, Reason.BUFFERING);
            return;
        }
        setQualityImmediately(Quality.UNKNOWN, Reason.WARMUP);
    }

    /**
     * 出声后的分类——按「用户实际听感」分档：
     * <ul>
     *     <li><b>绿灯</b>：连续播放、最近无中断且水位安全；</li>
     *     <li><b>黄灯（蓄缓冲）</b>：正在有意建立缓冲以换取后续流畅，进度 x/目标 秒；</li>
     *     <li><b>黄灯</b>：短暂重缓冲、刚中断过、水位偏低或源站略慢但仍在播放；</li>
     *     <li><b>红灯</b>：重缓冲超过 4 秒、停滞、断网、地址失效或源站速度不足且正在缓冲。</li>
     * </ul>
     */
    private void classifyPlaying(long now, long bufferedMs) {
        Quality candidate;
        Reason candidateReason;
        boolean settling = firstAudioAt > 0L && now - firstAudioAt < PLAYBACK_SETTLE_MS;

        if (cushioningActive) {
            // 有意蓄缓冲是正常且可控的等待：始终黄灯，不因等待超过 4 秒转红
            candidate = Quality.FAIR;
            candidateReason = Reason.CUSHIONING;
        } else if (!settling && cushionWaitCapped && buffering) {
            // 蓄缓冲等待已封顶并正在放行：按短暂恢复处理，不显示成严重故障
            candidate = Quality.FAIR;
            candidateReason = Reason.BUFFERING;
        } else if (!settling && underSpeed) {
            // 到达速率长期低于电台名义码率：原因归位到源站
            candidate = (buffering || stallSince >= 0) ? Quality.POOR : Quality.FAIR;
            candidateReason = Reason.UNDER_SPEED;
        } else if (stallSince >= 0 && now - stallSince > 3000L) {
            candidate = Quality.POOR;
            candidateReason = Reason.STALLED;
        } else if (buffering) {
            long bufferingFor = bufferingSince >= 0 ? now - bufferingSince : 0L;
            if (bufferingFor >= AUDIBLE_REBUFFER_MS) {
                candidate = Quality.POOR;
                candidateReason = Reason.BUFFERING;
            } else if (settling) {
                candidate = Quality.GOOD;
                candidateReason = Reason.NONE;
            } else {
                candidate = Quality.FAIR;
                candidateReason = Reason.BUFFERING;
            }
        } else if (!settling && lastRebufferAt > 0 && now - lastRebufferAt < INTERRUPTION_MEMORY_MS) {
            candidate = Quality.FAIR;
            candidateReason = Reason.UNSTABLE;
        } else if (!settling && bufferedMs < RISKY_BUFFER_MS) {
            candidate = Quality.FAIR;
            candidateReason = Reason.LOW_BUFFER;
        } else {
            candidate = Quality.GOOD;
            candidateReason = Reason.NONE;
        }

        if (candidate == quality) {
            candidateSince = 0L;
            candidateQuality = candidate;
            // 颜色档位保持（防抖），但原因每拍跟上当前真实成因
            reason = candidateReason;
            return;
        }
        if (candidate.ordinal() > quality.ordinal()) {
            // 变差立即生效
            quality = candidate;
            reason = candidateReason;
            candidateQuality = candidate;
            candidateSince = 0L;
            return;
        }
        if (candidate != candidateQuality) {
            candidateQuality = candidate;
            candidateSince = now;
            return;
        }
        if (candidateSince > 0 && now - candidateSince >= IMPROVE_CONFIRM_MS) {
            quality = candidate;
            reason = candidateReason;
            candidateSince = 0L;
        }
    }

    /**
     * 放弃判定：连续缓冲超时且没有任何可播数据。
     * 有意蓄缓冲期间暂停判定；到达速率仍达到名义码率 75% 时保留断续播放机会，不停止。
     */
    private void evaluateGiveUp(long now) {
        if (giveUpRequested || !sessionActive) {
            return;
        }
        if (!networkAvailable || urlInvalid) {
            return;
        }
        if (cushioningActive) {
            // 正在有意蓄缓冲（最长 10 秒），暂停放弃判定
            return;
        }
        if (buffering && bufferingSince >= 0) {
            long limit = hasPlayedAudio() ? PLAYING_GIVE_UP_MS : STARTUP_BUFFERING_GIVE_UP_MS;
            if (now - bufferingSince >= limit) {
                // 到达速率仍接近名义码率：源站只是偏慢而非断流，保持断续播放机会
                if (hasPlayedAudio() && isArrivalRateHealthy()) {
                    return;
                }
                giveUpRequested = true;
                setQualityImmediately(Quality.POOR, Reason.STALLED);
            }
        } else if (readySeen && !hasPlayedAudio()
                && now - sessionStartAt >= STARTUP_TOTAL_GIVE_UP_MS) {
            giveUpRequested = true;
            setQualityImmediately(Quality.POOR, Reason.STALLED);
        }
    }

    /** 实测到达码率是否仍达到名义码率的 75%（名义码率未知时按不健康处理，保守止损） */
    private boolean isArrivalRateHealthy() {
        return stationBitrateBps > 0
                && measuredArrivalBitrateBps > 0L
                && measuredArrivalBitrateBps * 100L >= stationBitrateBps * BENEFIT_RATIO_MIN_PERCENT;
    }

    private void setQualityImmediately(Quality q, Reason r) {
        quality = q;
        reason = r;
        candidateQuality = q;
        candidateSince = 0L;
    }

    // ==================== 输出（供动态 LoadControl 与界面读取） ====================

    private int effectiveCushionTargetMs() {
        return (underSpeed || sourceLimited) ? 0 : cushionTargetMs;
    }

    /** 起播所需缓冲：健康电台始终快速起播 */
    public synchronized int getBufferForPlaybackMs() {
        return BASELINE_START_BUFFER_MS;
    }

    /** 重缓冲后恢复播放所需缓冲：已学习到蓄缓冲目标时等待达到目标，等待封顶时立即放行 */
    public synchronized int getBufferForPlaybackAfterRebufferMs() {
        if (!hasPlayedAudio()) {
            return BASELINE_REBUFFER_MS;
        }
        if (cushionWaitCapped) {
            return AFTER_WAIT_CAP_RESUME_MS;
        }
        if (cushioningActive) {
            return cushioningEpisodeTargetMs;
        }
        int target = effectiveCushionTargetMs();
        return target > 0 ? target : BASELINE_REBUFFER_MS;
    }

    /** 开始/继续加载的最低缓冲水位：至少维持低延迟基线，不稳定时抬高到蓄缓冲目标 */
    public synchronized int getMinBufferMs() {
        int target = cushioningActive ? cushioningEpisodeTargetMs : effectiveCushionTargetMs();
        return Math.max(BASELINE_MIN_BUFFER_MS, target);
    }

    /** 缓冲加载上限：统一封顶 8 秒（有意落后直播上限） */
    public synchronized int getMaxBufferMs() {
        return Math.max(BASELINE_MAX_BUFFER_MS, getMinBufferMs());
    }

    /** 当前生效的缓冲目标（毫秒）；0 表示保持低延迟基线 */
    public synchronized int getCushionTargetMs() {
        int target = cushioningActive ? cushioningEpisodeTargetMs : effectiveCushionTargetMs();
        return Math.max(0, target);
    }

    /** 蓄缓冲进度（毫秒，已封顶到目标） */
    public synchronized int getCushionProgressMs() {
        return cushioningActive ? cushionProgressMs : 0;
    }

    public synchronized boolean isCushioning() {
        return cushioningActive;
    }

    public synchronized boolean isSourceLimited() {
        return sourceLimited;
    }

    public synchronized AdaptiveParams buildParams() {
        return new AdaptiveParams(getBufferForPlaybackMs(), getMinBufferMs(), getMaxBufferMs(),
                getBufferForPlaybackAfterRebufferMs());
    }

    /** 取出一次放弃请求；播放器据此停止播放并提示用户「电台暂时无法播放」 */
    public synchronized boolean consumeGiveUpRequest() {
        if (!giveUpRequested) {
            return false;
        }
        giveUpRequested = false;
        return true;
    }

    public synchronized Quality getQuality() {
        return quality;
    }

    public synchronized Reason getReason() {
        return reason;
    }

    /** 指示灯是否呼吸：正在拉数据/蓄缓冲/重试 = true；稳定或终态 = false */
    public synchronized boolean isPulseActive() {
        return pulseActive;
    }

    public synchronized boolean isSessionActive() {
        return sessionActive;
    }
}

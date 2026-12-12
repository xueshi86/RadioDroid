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
 *     <li>不依赖远程查询：所有判定只使用本地可得的缓冲进度、带宽估计与网络能力。</li>
 * </ul>
 *
 * <p>判定信号：</p>
 * <ul>
 *     <li>指示灯分档以「用户实际听感」为准：连续播放的稳定性、重缓冲的时长与次数、缓冲水位是否薄到随时会断；</li>
 *     <li>缓冲填充速率（缓冲增量 / 墙钟增量）与长时间零字节（上游停滞）用于中断判定；</li>
 *     <li>带宽估计只作为辅助信息保留，不直接决定灯色——直播流只要有几秒余量就能稳定播放。</li>
 * </ul>
 */
public final class AdaptiveBufferController {

    public enum Quality {
        UNKNOWN, GOOD, FAIR, POOR
    }

    public enum Reason {
        NONE, WARMUP, BUFFERING, LOW_BANDWIDTH, UNSTABLE, OFFLINE, STALLED, URL_INVALID,
        /** 出声后水位偏低（仍能播但余量少）：黄色灯的说明文案，避免黄灯配「连接稳定」的矛盾 */
        LOW_BUFFER
    }

    /** 变好方向（转绿灯）需要的连续稳定时长；变差方向一律立即生效 */
    private static final long IMPROVE_CONFIRM_MS = 4_000L;
    /** 连续缓冲/零字节超过该时长，视为需要升档的硬中断 */
    private static final long STALL_ESCALATE_MS = 10_000L;
    /** 重缓冲统计窗口 */
    private static final long REBUFFER_WINDOW_MS = 90_000L;
    /** 窗口内重缓冲次数达到该值即升档（宁可不升档，也不多一次重建重连） */
    private static final int REBUFFER_ESCALATE_COUNT = 3;
    /** 码率未知时的兜底值（常见网络电台码率） */
    private static final int DEFAULT_BITRATE_BPS = 128_000;
    private static final int MAX_ESCALATION_LEVEL = 1;

    /**
     * 放弃阈值：出过声后连续缓冲该时长且已无升档可用——数据上游已死，
     * 继续挂着只会让用户面对一个「正在播放」却无声的假播放状态。
     * 触发后停止播放并提示「电台暂时无法播放」，按钮回到待播放态。
     */
    private static final long PLAYING_GIVE_UP_MS = 30_000L;
    /** 从未出声的起播阶段：连续缓冲超过该时长即放弃（慢服务器也给足机会） */
    private static final long STARTUP_BUFFERING_GIVE_UP_MS = 45_000L;
    /** 从未出声的起播阶段：覆盖「反复小步缓冲始终凑不齐 1 秒音频」的滴流场景 */
    private static final long STARTUP_TOTAL_GIVE_UP_MS = 120_000L;

    // ===== 指示灯分档：以「用户实际听感」为准，不以水位绝对值定色 =====
    /** 出声后：最近该窗口内出现过中断（重缓冲/停滞），只能黄灯 */
    private static final long INTERRUPTION_MEMORY_MS = 30_000L;
    /** 出声后：一次重缓冲超过该时长，用户已经明确听到断音 → 红灯 */
    private static final long AUDIBLE_REBUFFER_MS = 4_000L;
    /** 出声后：水位低于该值随时可能断 → 黄灯；高于它且无中断就是一绿灯，与具体秒数无关 */
    private static final long RISKY_BUFFER_MS = 1_500L;
    /** 数据到达的保持窗口：平滑相邻两次采样之间的空档，避免呼吸断断续续 */
    private static final long DATA_ACTIVE_HOLD_MS = 3_000L;
    /**
     * 起播余量窗口：刚出声的这段时间里，播放器状态抖动（READY 后立刻再报 BUFFERING、
     * 缓冲水位恰好偏低）都不算中断——用户已经听到声音，指示灯就该是绿灯。
     */
    private static final long PLAYBACK_SETTLE_MS = 3_000L;

    private boolean sessionActive;
    private boolean lowRam;
    private boolean metered;
    private boolean bluetooth;
    private boolean hls;

    private int stationBitrateBps = DEFAULT_BITRATE_BPS;
    private long bandwidthEstimateBps = -1L;

    private int escalationLevel;
    private boolean escalationRequested;
    /** 低内存设备上限被钳制后，继续升档已无意义 */
    private boolean escalationBlocked;
    /** 连续缓冲超时且无升档可用：请求播放器停止并提示用户，而不是无限假播放 */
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

    private long lastRebufferAt = -1L;
    private int rebufferCountInWindow;
    private long rebufferWindowStart;

    private boolean networkAvailable = true;
    private boolean urlInvalid;

    /** 本会话曾播放到的最大位置：只有真正出过声才认为“起播成功” */
    private long maxPlaybackPositionMs;
    /** 首次出声（播放位置开始前进）的时刻；起播阶段的黄灯到此结束 */
    private long firstAudioAt;
    private long lastEscalationAt;

    /** 最近一次「数据到达」（缓冲增长）的时刻 */
    private long lastDataArrivedAt;
    /**
     * 指示灯是否呼吸：true = 正在干活（拉数据/蓄缓冲/重试），false = 状态稳定或终态。
     * 语义对用户是「闪=在努力，稳=放心听」。
     */
    private boolean pulseActive;

    /** 是否已经真正播放过音频（而不是仅仅到达 READY） */
    private boolean hasPlayedAudio() {
        // 播放位置一旦前进就说明用户已经听到声音；原先要求 >1 秒会让起播后仍停留在黄灯
        return maxPlaybackPositionMs > 0L;
    }

    // ==================== 会话生命周期 ====================

    public synchronized void onSessionStart(boolean lowRam, boolean metered, boolean bluetooth,
                                            boolean hls, int stationBitrateHintBps) {
        this.sessionActive = true;
        this.lowRam = lowRam;
        this.metered = metered;
        this.bluetooth = bluetooth;
        this.hls = hls;
        this.stationBitrateBps = stationBitrateHintBps > 0 ? stationBitrateHintBps : DEFAULT_BITRATE_BPS;
        this.bandwidthEstimateBps = -1L;
        this.escalationLevel = bluetooth ? 1 : 0;
        this.escalationRequested = false;
        this.escalationBlocked = false;
        this.giveUpRequested = false;
        this.quality = Quality.UNKNOWN;
        this.reason = Reason.WARMUP;
        this.candidateQuality = Quality.UNKNOWN;
        this.candidateSince = 0L;
        this.sessionStartAt = SystemClock.elapsedRealtime();
        this.lastTickAt = 0L;
        this.lastBufferedMs = -1L;
        this.stallSince = -1L;
        this.readySeen = false;
        this.buffering = false;
        this.bufferingSince = -1L;
        this.lastRebufferAt = -1L;
        this.rebufferCountInWindow = 0;
        this.rebufferWindowStart = 0L;
        this.networkAvailable = true;
        this.urlInvalid = false;
        this.maxPlaybackPositionMs = 0L;
        this.firstAudioAt = 0L;
        this.lastEscalationAt = 0L;
        this.lastDataArrivedAt = 0L;
        this.pulseActive = false;
    }

    public synchronized void onSessionEnd() {
        sessionActive = false;
        escalationRequested = false;
        // 保留最近一次质量/原因，供停止后的界面说明使用；下一次 onSessionStart 会重置
    }

    /** 播放器因升档被重建后调用：重置与播放器实例绑定的一次性状态 */
    public synchronized void onPlayerRecreated() {
        readySeen = false;
        buffering = false;
        bufferingSince = -1L;
        stallSince = -1L;
        lastBufferedMs = -1L;
        lastTickAt = 0L;
    }

    // ==================== 播放器事件 ====================

    public synchronized void onReady() {
        if (!sessionActive) {
            return;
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
        buffering = nowBuffering;
        long now = SystemClock.elapsedRealtime();
        if (nowBuffering) {
            bufferingSince = now;
            // 首次 READY 之前的缓冲属于正常起播，不计入重缓冲
            if (readySeen) {
                lastRebufferAt = now;
                if (rebufferWindowStart == 0L || now - rebufferWindowStart > REBUFFER_WINDOW_MS) {
                    rebufferWindowStart = now;
                    rebufferCountInWindow = 0;
                }
                rebufferCountInWindow++;
            }
        } else {
            bufferingSince = -1L;
        }
    }

    public synchronized void onBandwidthEstimate(long bitrateEstimateBps) {
        if (bitrateEstimateBps > 0) {
            bandwidthEstimateBps = bitrateEstimateBps;
        }
    }

    public synchronized void onAudioBitrate(int bitrateBps) {
        if (bitrateBps > 0) {
            stationBitrateBps = bitrateBps;
        }
    }

    public synchronized void onConnectivityChanged(boolean available) {
        networkAvailable = available;
        if (!available) {
            setQualityImmediately(Quality.POOR, Reason.OFFLINE);
        } else if (sessionActive) {
            // 网络恢复后重新进入预热，避免立刻用旧估计误判
            candidateSince = SystemClock.elapsedRealtime();
            candidateQuality = Quality.FAIR;
        }
    }

    public synchronized void onUrlInvalid() {
        urlInvalid = true;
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
        long now = SystemClock.elapsedRealtime();

        if (playbackPositionMs > maxPlaybackPositionMs) {
            maxPlaybackPositionMs = playbackPositionMs;
        }
        if (firstAudioAt == 0L && maxPlaybackPositionMs > 0L) {
            // 刚刚出第一声：起播阶段的黄灯立刻结束（不必等凑满 1 秒，也不必等防抖确认）
            firstAudioAt = now;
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

        evaluateQuality(now, bufferedMs);
        evaluateEscalation(now);
        evaluateGiveUp(now);
        evaluatePulse(now, bufferedMs);
    }

    /**
     * 呼吸判定（灯「在不活着」的表达层）：
     * <ul>
     *     <li>终态（无网络 / 地址失效 / 放弃止损）→ 静态，此时按钮已重置为待播放；</li>
     *     <li>灰灯阶段（尚未出声）→ 有数据到达则呼吸，纯等待则静态；</li>
     *     <li>红灯 → 重缓冲/停滞重试时呼吸；</li>
     *     <li>绿灯 → <b>常亮</b>：绿灯的含义就是「稳定可听」，稳定状态下闪烁只会让人怀疑；</li>
     *     <li>黄灯 → 水位偏低或仍在拉数据时呼吸。</li>
     * </ul>
     * 以水位（而非累计流量）为主信号：直播流即使稳定播放也在持续下载，
     * 用流量判定会让绿灯永远呼吸，闪烁就失去了信息量。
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
            // 检测/连接阶段：有数据到达才呼吸
            pulseActive = dataActive;
            return;
        }
        switch (quality) {
            case POOR:
                // 红色：只有「重缓冲/重试中」才呼吸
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

    /**
     * 质量分类（颜色直觉修正版）：
     * <ul>
     *     <li>出过声 → 立即按实时信号分类，不再套预热灰灯（「正在播放却灰灯」是最大困惑源）；</li>
     *     <li>未出声 → 灰色系：静态灰=连接中暂无数据，呼吸灰=有数据到达，
     *         起播超 30 秒仍无音频才转红「电台无响应」。</li>
     * </ul>
     */
    private void evaluateQuality(long now, long bufferedMs) {
        if (!networkAvailable) {
            setQualityImmediately(Quality.POOR, Reason.OFFLINE);
            return;
        }
        if (urlInvalid) {
            setQualityImmediately(Quality.POOR, Reason.URL_INVALID);
            return;
        }

        // 已出过声：立即分类。灰色只属于「还没听到声音」的阶段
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
     * 出声后的分类——按「用户实际听感」分档，而不是按缓冲水位绝对值：
     * <ul>
     *     <li><b>绿灯</b>：正在连续播放，最近 {@link #INTERRUPTION_MEMORY_MS} 内没有任何中断，
     *         且水位高于随时会断的临界值。缓冲只有 3~5 秒但稳定播着，就应该是一绿灯；</li>
     *     <li><b>黄灯</b>：正在短暂重缓冲（听感上仍在努力续播）、最近有过中断、或水位薄到随时会断；</li>
     *     <li><b>红灯</b>：一次重缓冲持续超过 {@link #AUDIBLE_REBUFFER_MS}（用户已明确听到断音）、
     *         数据停滞、断网、地址失效——播放基本不可用。</li>
     * </ul>
     * 方向性防抖：变差（绿→黄→红）立即生效，避免「已经在断音却还亮绿灯」；
     * 变好只要求 {@link #IMPROVE_CONFIRM_MS} 的连续稳定，既能快速回绿，又不会被相邻两次采样抖动带偏。
     */
    private void classifyPlaying(long now, long bufferedMs) {
        Quality candidate;
        Reason candidateReason;
        // 刚出声的窗口内，把播放器状态抖动与低水位都按「已正常播放」处理
        boolean settling = firstAudioAt > 0L && now - firstAudioAt < PLAYBACK_SETTLE_MS;

        if (stallSince >= 0 && now - stallSince > 3000L) {
            candidate = Quality.POOR;
            candidateReason = Reason.STALLED;
        } else if (buffering) {
            long bufferingFor = bufferingSince >= 0 ? now - bufferingSince : 0L;
            if (bufferingFor >= AUDIBLE_REBUFFER_MS) {
                candidate = Quality.POOR;
                candidateReason = Reason.BUFFERING;
            } else if (settling) {
                // 起播瞬间的正常状态抖动，不是用户听感上的中断
                candidate = Quality.GOOD;
                candidateReason = Reason.NONE;
            } else {
                // 短暂重缓冲：听到的是一下顿挫，仍然在续播，按黄灯算
                candidate = Quality.FAIR;
                candidateReason = Reason.BUFFERING;
            }
        } else if (!settling && lastRebufferAt > 0 && now - lastRebufferAt < INTERRUPTION_MEMORY_MS) {
            // 刚中断过：能继续播，但还谈不上「稳定」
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
            // 颜色档位保持（防抖），但「原因」必须每拍跟上：黄灯/红灯的弹窗文案要描述
            // 此刻的真实成因，否则会出现「因刚中断转黄，弹窗却说缓冲余量偏少」的错配
            reason = candidateReason;
            return;
        }
        if (candidate.ordinal() > quality.ordinal()) {
            // 变差立即生效：状态落后于听感是最大的困惑源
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
     * 放弃判定：连续缓冲超时且无升档可用（次数用尽/低内存钳制/起播阶段永不升档）。
     * 此时数据上游大概率已死，继续挂着只会维持「正在播放却无声」的假播放状态——
     * 请求停止并提示用户，按钮回到待播放态。
     */
    private void evaluateGiveUp(long now) {
        if (giveUpRequested || !sessionActive) {
            return;
        }
        if (!networkAvailable || urlInvalid) {
            // 断网由网络监视器的恢复/停止倒计时处理；地址失效由错误路径处理
            return;
        }
        if (escalationRequested) {
            // 重建已在路上，给新播放器机会
            return;
        }
        boolean noEscalationLeft = escalationLevel >= MAX_ESCALATION_LEVEL || escalationBlocked;
        if (buffering && bufferingSince >= 0) {
            if (noEscalationLeft || !hasPlayedAudio()) {
                long limit = hasPlayedAudio() ? PLAYING_GIVE_UP_MS : STARTUP_BUFFERING_GIVE_UP_MS;
                if (now - bufferingSince >= limit) {
                    giveUpRequested = true;
                    setQualityImmediately(Quality.POOR, Reason.STALLED);
                }
            }
        } else if (readySeen && !hasPlayedAudio()
                && now - sessionStartAt >= STARTUP_TOTAL_GIVE_UP_MS) {
            // 滴流场景：反复小步缓冲始终凑不齐 1 秒音频，缓冲计时器不断重置，
            // 用会话总时长兜底
            giveUpRequested = true;
            setQualityImmediately(Quality.POOR, Reason.STALLED);
        }
    }

    private void setQualityImmediately(Quality q, Reason r) {
        quality = q;
        reason = r;
        candidateQuality = q;
        candidateSince = 0L;
    }

    private void evaluateEscalation(long now) {
        if (escalationRequested || escalationBlocked) {
            return;
        }
        // 尚未成功播放过一帧：启动阶段的缓冲不计入升档触发
        if (!readySeen || !hasPlayedAudio()) {
            return;
        }
        // 升档最多每 60 秒一次，避免重建播放器本身造成的缓冲骤减引发连续升档
        if (lastEscalationAt > 0 && now - lastEscalationAt < 60_000L) {
            return;
        }
        if (escalationLevel >= MAX_ESCALATION_LEVEL) {
            return;
        }
        boolean hardStall = (buffering && bufferingSince >= 0 && now - bufferingSince > STALL_ESCALATE_MS)
                || (stallSince >= 0 && now - stallSince > STALL_ESCALATE_MS);
        boolean repeatedRebuffer = rebufferWindowStart > 0
                && now - rebufferWindowStart <= REBUFFER_WINDOW_MS
                && rebufferCountInWindow >= REBUFFER_ESCALATE_COUNT;
        if (!hardStall && !repeatedRebuffer) {
            return;
        }
        if (lowRam) {
            // 低内存设备上限被钳制，继续升档不会带来更多韧性，避免“升档-仍卡-再升档”死循环
            escalationBlocked = true;
            return;
        }
        escalationRequested = true;
    }

    // ==================== 输出 ====================

    public synchronized AdaptiveParams buildParams() {
        AdaptiveParams base = AdaptiveParams.forLevel(escalationLevel);
        return base.withCaps(lowRam, metered);
    }

    /** 取出一次升档请求；播放器据此用新参数重建会话 */
    public synchronized boolean consumeEscalationRequest() {
        if (!escalationRequested) {
            return false;
        }
        escalationRequested = false;
        escalationLevel++;
        if (escalationLevel > MAX_ESCALATION_LEVEL) {
            escalationLevel = MAX_ESCALATION_LEVEL;
        }
        lastEscalationAt = SystemClock.elapsedRealtime();
        return true;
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

    public synchronized int getEscalationLevel() {
        return escalationLevel;
    }

    public synchronized boolean isSessionActive() {
        return sessionActive;
    }
}

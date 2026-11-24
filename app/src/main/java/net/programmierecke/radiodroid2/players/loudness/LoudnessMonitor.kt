package net.programmierecke.radiodroid2.players.loudness

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * 进程内「当前播放会话的响度测量」发布点。
 *
 * [LoudnessAudioProcessor] 在音频链内部无法直接与 PlayerService 通信，这里做一个
 * 进程级单例作为中转：链路开始配置时注册测量器与所属电台，播放服务按需轮询读数。
 *
 * 切台时旧播放器会延迟 100ms 释放，期间可能存在两个处理器，采用「后注册者生效、
 * 只有当前会话能注销」的规则，避免旧实例把新会话的读数清掉。
 */
object LoudnessMonitor {

    /** 一次播放会话的测量上下文。 */
    class Session(
        val meter: LoudnessMeter,
        val stationUuid: String?,
        val startedAtMs: Long,
    )

    @Volatile
    private var session: Session? = null

    @Volatile
    private var generation: Long = 0

    /**
     * 当前要施加的响度增益（线性系数）。
     *
     * 增益由业务层决策（[net.programmierecke.radiodroid2.service.PlayerService]），
     * 但**必须作用在处理器内部的 PCM 上**，不能再塞进 `player.setVolume()`：
     * ExoPlayer 对音量参数硬限幅在 [0,1]（`Util.constrainValue(volume, 0f, 1f)`），
     * 增益与用户音量相乘后一旦超过 1 就被丢弃——衰减会被"吞掉"，提升更是发不出去。
     * 放在这里由处理器读取，与用户音量彻底解耦：用户音量只做整体缩放，
     * 响度增益只做台间差的补偿。
     */
    @Volatile
    private var gainFactor: Float = 1f

    /** 设置要施加的响度增益（线性系数，1.0 表示不处理）。 */
    fun setGainFactor(factor: Float) {
        gainFactor = if (factor.isFinite()) factor.coerceIn(0f, MAX_GAIN_FACTOR) else 1f
    }

    /** 当前响度增益（线性系数）。 */
    fun gainFactor(): Float = gainFactor

    /** 线性系数上限（+6dB）。超过即视为异常值，回落到 1.0。 */
    private const val MAX_GAIN_FACTOR = 2.0f

    /** 新会话开始（音频链配置完成时调用）。返回本会话的世代号，供注销时比对。 */
    @Synchronized
    fun begin(meter: LoudnessMeter, stationUuid: String?): Long {
        generation++
        session = Session(meter, stationUuid, System.currentTimeMillis())
        return generation
    }

    /** 会话结束（音频链重置/释放时调用）。只有当前世代能清空，避免误清后继会话。 */
    @Synchronized
    fun end(sessionGeneration: Long) {
        if (sessionGeneration == generation) {
            session = null
        }
    }

    /** 当前会话的电台 UUID；无会话返回 null。 */
    fun sessionStationUuid(): String? = session?.stationUuid

    /** 当前会话的测量器；无会话返回 null。 */
    fun currentMeter(): LoudnessMeter? = session?.meter

    /** 最近 3s 短时响度（LUFS）；无读数返回 null。 */
    fun shortTermLufs(): Float? = session?.meter?.getShortTermLufs()

    /** 会话积分响度（LUFS）；无有效读数返回 null。 */
    fun integratedLufs(): Float? = session?.meter?.getIntegratedLufs()

    /** 会话峰值（dBFS）；用于决定还能提升多少。无读数返回 null。 */
    fun peakDbfs(): Float? = session?.meter?.getPeakDbfs()

    /** 会话累计测量的音频秒数。 */
    fun measuredSeconds(): Float = session?.meter?.getMeasuredSeconds() ?: 0f
}

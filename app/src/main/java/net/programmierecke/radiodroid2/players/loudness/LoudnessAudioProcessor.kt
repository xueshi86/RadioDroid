package net.programmierecke.radiodroid2.players.loudness

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.max

/**
 * 响度测量 + 按台增益施加的音频处理器。
 *
 * 两件事在同一处完成，顺序不能反：
 * 1. **先测量**（用未经校正的原始样本）：否则增益会改变读数，形成"压得越多、
 *    测出来越轻、于是继续压"的正反馈。
 * 2. **后施加增益**：乘在 float 样本上，再按原编码写回。
 *
 * 为什么增益放在这里而不是 `player.setVolume()`：
 * ExoPlayer 对音量参数硬限幅在 [0,1]（`ExoPlayerImpl.setVolume` 内部调用
 * `Util.constrainValue(volume, 0f, 1f)`）。若把增益与用户音量相乘后交给它，
 * 乘积超过 1 的部分会被静默丢弃——响台该压的压不下去，轻台想抬的根本抬不上来。
 * 处理器在混音之前自己乘，不受该限制，也与用户音量彻底解耦。
 *
 * 增益变化按约 8ms 时间常数逐样本平滑：校准期每 250ms 可能跳 2dB，换台
 * `LoudnessGainController.snapTo` 一次可跳 6dB，直接阶跃会有可闻的"嗒"声。
 *
 * 采样率与声道数以音频链实际协商结果为准（[onConfigure]），换格式时重建测量器。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LoudnessAudioProcessor : BaseAudioProcessor() {

    companion object {
        /**
         * 增益平滑时间常数（毫秒）。3 个时间常数约 24ms 完成 95% 的跳变，
         * 对 6dB 的换台跳变足够快、又慢到听不出阶跃。
         */
        const val GAIN_SMOOTHING_TAU_MS = 8.0

        /** 增益超过该值启用软限幅（+0.4dB），低于 [LIMITER_RELEASE_GAIN] 才关闭，留滞回。 */
        private const val LIMITER_ENGAGE_GAIN = 1.05f
        private const val LIMITER_RELEASE_GAIN = 1.02f
    }

    private var meter: LoudnessMeter? = null
    private var sessionGeneration: Long = 0

    /** 输入 PCM 编码（16bit / float），由 [onConfigure] 决定。 */
    private var inputEncoding: Int = C.ENCODING_INVALID

    /** 复用的样本缓冲，避免每个音频块都分配新数组。 */
    private var sampleBuffer = FloatArray(0)

    /** 复用的字节缓冲。 */
    private var rawBuffer = ByteArray(8192)

    /** 每样本的平滑系数（1 - exp(-1/(tau*fs))），[onConfigure] 时按采样率算好。 */
    private var smoothingAlpha: Float = 1f

    /** 当前已生效的平滑增益（线性系数）。只在音频线程读写。 */
    private var smoothedGain: Float = 1f

    /** 限幅器是否已接合（带滞回，避免在增益≈1.0 时反复开关）。 */
    private var limiterEngaged: Boolean = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // 不支持 float 输出的机型同样能测能改，这里两种编码都接受，其余一律透传
        inputEncoding = inputAudioFormat.encoding

        val newMeter = LoudnessMeter(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        meter = newMeter
        sessionGeneration = LoudnessMonitor.begin(newMeter, stationUuid)

        val framesPerTau = inputAudioFormat.sampleRate * (GAIN_SMOOTHING_TAU_MS / 1000.0)
        smoothingAlpha = if (framesPerTau > 0) (1.0 - exp(-1.0 / framesPerTau)).toFloat() else 1f

        // 配置阶段播放器还没出声（音量被置 0），此处直接对齐当前增益，
        // 避免每次开台都从 1.0 渐变到目标值（那是一次多余的 7dB 下滑）
        smoothedGain = LoudnessMonitor.gainFactor()

        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (rawBuffer.size < size) {
            rawBuffer = ByteArray(max(size, 8192))
        }
        // 先把输入完整取出：替换缓冲在链内复用时可能与输入是同一个对象，
        // 直接 put(inputBuffer) 会抛 "The source buffer is this buffer"
        inputBuffer.get(rawBuffer, 0, size)

        val targetGain = LoudnessMonitor.gainFactor()
        when (inputEncoding) {
            C.ENCODING_PCM_16BIT -> process16Bit(size, targetGain)
            C.ENCODING_PCM_FLOAT -> processFloat(size, targetGain)
            else -> Unit // 其他编码（极少见）不测不改，保持透传
        }

        val outputBuffer = replaceOutputBuffer(size)
        outputBuffer.put(rawBuffer, 0, size)
        outputBuffer.flip()
    }

    override fun onFlush() {
        // 刻意不清零测量：网络电台断流重连、缓冲重建都会触发 flush，
        // 每次清零会让积分永远攒不到有效时长。换台/换格式由 onConfigure 重建测量器处理。
        // 增益同样保留：断流重连不该让响度跳变。
    }

    override fun onReset() {
        LoudnessMonitor.end(sessionGeneration)
        meter = null
        sampleBuffer = FloatArray(0)
        smoothedGain = 1f
        limiterEngaged = false
    }

    /** 由播放器在创建时注入，标识本次测量属于哪家电台。 */
    var stationUuid: String? = null

    /**
     * 16bit 路径：先转 float 测响度，再逐样本乘增益写回。
     *
     * 解码、乘增益、**夹回 16bit 范围**都在 [PcmGainApplier] 里（纯 JVM，可单测）：
     * 增益 >1 时 30000×1.5=45000 若不夹取会溢出成负数，输出一声巨响。
     */
    private fun process16Bit(size: Int, targetGain: Float) {
        if (size / 2 <= 0) {
            return
        }
        if (sampleBuffer.size < size / 2) {
            ensureCapacity(size / 2)
        }
        val count = PcmGainApplier.decode16Bit(rawBuffer, size, sampleBuffer)
        if (count <= 0) {
            return
        }

        // 测量必须在施加增益之前：否则形成"压得越狠、测得越轻、继续压"的正反馈
        meter?.process(sampleBuffer, 0, count)

        val limiter = limiterActiveFor(targetGain)
        if (targetGain == 1f && smoothedGain == 1f && !limiter) {
            return // 恒等变换：不改动任何一个字节，也避免无谓的量化
        }
        smoothedGain = PcmGainApplier.applyGain16Bit(
            rawBuffer, sampleBuffer, count, smoothingAlpha, targetGain, smoothedGain, limiter
        )
    }

    /** float 路径：float PCM 本身不会数值溢出，只做乘增益。 */
    private fun processFloat(size: Int, targetGain: Float) {
        if (size / 4 <= 0) {
            return
        }
        if (sampleBuffer.size < size / 4) {
            ensureCapacity(size / 4)
        }
        val count = PcmGainApplier.decodeFloat(rawBuffer, size, sampleBuffer)
        if (count <= 0) {
            return
        }

        meter?.process(sampleBuffer, 0, count)

        val limiter = limiterActiveFor(targetGain)
        if (targetGain == 1f && smoothedGain == 1f && !limiter) {
            return
        }
        smoothedGain = PcmGainApplier.applyGainFloat(
            rawBuffer, sampleBuffer, count, smoothingAlpha, targetGain, smoothedGain, limiter
        )
    }

    /**
     * 限幅器接合判定（带滞回）。
     *
     * 只在提升时接合：衰减路径永远不会触发它，压台的音质一点不受影响。
     * 滞回是为了避免增益在 1.0 附近漂移（慢速跟踪 1dB/s）时反复开关，
     * 每次开关都会让膝点附近的谐波成分突变，听感上是轻微的"沙沙"。
     */
    private fun limiterActiveFor(targetGain: Float): Boolean {
        if (!limiterEngaged && targetGain > LIMITER_ENGAGE_GAIN) {
            limiterEngaged = true
        } else if (limiterEngaged && targetGain < LIMITER_RELEASE_GAIN) {
            limiterEngaged = false
        }
        return limiterEngaged
    }

    private fun ensureCapacity(sampleCount: Int) {
        if (sampleBuffer.size < sampleCount) {
            sampleBuffer = FloatArray(max(sampleCount, 4096))
        }
    }
}

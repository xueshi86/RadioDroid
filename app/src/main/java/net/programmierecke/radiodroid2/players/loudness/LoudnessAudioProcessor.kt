package net.programmierecke.radiodroid2.players.loudness

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * 只测不改的响度测量处理器。
 *
 * 挂在音频链上把 PCM 镜像一份喂给 [LoudnessMeter]，输出与输入字节完全一致——
 * 不做任何增益、限幅或抖动，因此不会引入音质损失，也不会与均衡器/音量映射冲突。
 * 增益由业务层（PlayerService → RadioPlayer 音量系数）统一施加。
 *
 * 采样率与声道数以音频链实际协商结果为准（[onConfigure]），换格式时自动重建测量器。
 * 注册到 [LoudnessMonitor]，供播放服务轮询。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LoudnessAudioProcessor : BaseAudioProcessor() {

    private var meter: LoudnessMeter? = null
    private var sessionGeneration: Long = 0

    /** 输入 PCM 编码（16bit / float），由 [onConfigure] 决定。 */
    private var inputEncoding: Int = C.ENCODING_INVALID

    /** 复用的样本缓冲，避免每个音频块都分配新数组。 */
    private var sampleBuffer = FloatArray(0)

    /** 复用的字节缓冲：把输入原样搬运到输出。 */
    private var rawBuffer = ByteArray(8192)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // 不支持 float 输出的机型同样能测，这里两种编码都接受，其余一律透传不测量
        inputEncoding = inputAudioFormat.encoding

        val newMeter = LoudnessMeter(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        meter = newMeter
        sessionGeneration = LoudnessMonitor.begin(newMeter, stationUuid)

        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeMeter = meter
        if (activeMeter != null) {
            measure(activeMeter, inputBuffer)
        }

        // 先把输入完整取出再写输出：替换缓冲在链内缓冲复用时可能与输入是同一个对象，
        // 直接 put(inputBuffer) 会抛 "The source buffer is this buffer"
        val size = inputBuffer.remaining()
        if (rawBuffer.size < size) {
            rawBuffer = ByteArray(max(size, 8192))
        }
        inputBuffer.get(rawBuffer, 0, size)

        val outputBuffer = replaceOutputBuffer(size)
        outputBuffer.put(rawBuffer, 0, size)
        outputBuffer.flip()
    }

    override fun onFlush() {
        // 刻意不清零测量：网络电台断流重连、缓冲重建都会触发 flush，
        // 每次清零会让积分永远攒不到有效时长。换台/换格式由 onConfigure 重建测量器处理。
    }

    override fun onReset() {
        LoudnessMonitor.end(sessionGeneration)
        meter = null
        sampleBuffer = FloatArray(0)
    }

    /** 由播放器在创建时注入，标识本次测量属于哪家电台。 */
    var stationUuid: String? = null

    private fun measure(activeMeter: LoudnessMeter, inputBuffer: ByteBuffer) {
        val view = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)

        when (inputEncoding) {
            C.ENCODING_PCM_16BIT -> {
                val shortBuffer = view.asShortBuffer()
                val sampleCount = shortBuffer.remaining()
                if (sampleCount <= 0) {
                    return
                }
                ensureCapacity(sampleCount)
                val samples = sampleBuffer
                var index = 0
                while (shortBuffer.hasRemaining()) {
                    samples[index++] = shortBuffer.get() / 32768.0f
                }
                activeMeter.process(samples, 0, sampleCount)
            }

            C.ENCODING_PCM_FLOAT -> {
                val floatBuffer = view.asFloatBuffer()
                val sampleCount = floatBuffer.remaining()
                if (sampleCount <= 0) {
                    return
                }
                ensureCapacity(sampleCount)
                floatBuffer.get(sampleBuffer, 0, sampleCount)
                activeMeter.process(sampleBuffer, 0, sampleCount)
            }

            else -> {
                // 其他编码（极少见）不测量，保持透传
            }
        }
    }

    private fun ensureCapacity(sampleCount: Int) {
        if (sampleBuffer.size < sampleCount) {
            sampleBuffer = FloatArray(max(sampleCount, 4096))
        }
    }
}

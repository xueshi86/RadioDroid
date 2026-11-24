package net.programmierecke.radiodroid2.players.loudness

import kotlin.math.roundToInt

/**
 * PCM 增益施加的纯运算部分（无 Android 依赖，可直接单测）。
 *
 * 从 [LoudnessAudioProcessor] 抽出来只为一个目的：**让"乘完增益后夹回 16bit 范围"
 * 这件事可被测试证明**。漏掉夹取时 30000×1.5=45000 会溢出成负数，输出一声巨响，
 * 而这类问题只在特定机型（不支持 float 输出、走 16bit 通路）才会暴露。
 *
 * 所有函数都在音频线程调用，不分配对象、不加锁。
 */
internal object PcmGainApplier {

    private const val PCM16_FULL_SCALE = 32768f
    private const val PCM16_MAX = 32767
    private const val PCM16_MIN = -32768

    /** 解码小端 16bit 到 float（归一化到 [-1, 1]），返回样本数。 */
    fun decode16Bit(buffer: ByteArray, size: Int, out: FloatArray): Int {
        val count = size / 2
        for (i in 0 until count) {
            val lo = buffer[i * 2].toInt() and 0xFF
            val hi = buffer[i * 2 + 1].toInt() shl 8
            out[i] = (hi or lo).toShort() / PCM16_FULL_SCALE
        }
        return count
    }

    /** 解码小端 float32 到 float 数组，返回样本数。 */
    fun decodeFloat(buffer: ByteArray, size: Int, out: FloatArray): Int {
        val count = size / 4
        for (i in 0 until count) {
            val bits = (buffer[i * 4].toInt() and 0xFF) or
                ((buffer[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((buffer[i * 4 + 2].toInt() and 0xFF) shl 16) or
                ((buffer[i * 4 + 3].toInt() and 0xFF) shl 24)
            out[i] = Float.fromBits(bits)
        }
        return count
    }

    /**
     * 对 16bit 样本乘增益并写回，逐样本按 [alpha] 向 [targetGain] 平滑。
     *
     * 乘积**必须夹回 [-32768, 32767]**：增益提升（>1.0）时这是唯一防止整数溢出的关口。
     *
     * @return 平滑后的最终增益，调用方保存为下一块的起点
     */
    fun applyGain16Bit(
        buffer: ByteArray,
        samples: FloatArray,
        count: Int,
        alpha: Float,
        targetGain: Float,
        currentGain: Float,
    ): Float {
        var gain = currentGain
        for (i in 0 until count) {
            gain += (targetGain - gain) * alpha
            val scaled = (samples[i] * gain * PCM16_FULL_SCALE).roundToInt().coerceIn(PCM16_MIN, PCM16_MAX)
            buffer[i * 2] = (scaled and 0xFF).toByte()
            buffer[i * 2 + 1] = ((scaled shr 8) and 0xFF).toByte()
        }
        return gain
    }

    /** 对 float 样本乘增益并写回（float 不会数值溢出，无需夹取）。返回平滑后的增益。 */
    fun applyGainFloat(
        buffer: ByteArray,
        samples: FloatArray,
        count: Int,
        alpha: Float,
        targetGain: Float,
        currentGain: Float,
    ): Float {
        var gain = currentGain
        for (i in 0 until count) {
            gain += (targetGain - gain) * alpha
            val bits = (samples[i] * gain).toRawBits()
            buffer[i * 4] = (bits and 0xFF).toByte()
            buffer[i * 4 + 1] = ((bits shr 8) and 0xFF).toByte()
            buffer[i * 4 + 2] = ((bits shr 16) and 0xFF).toByte()
            buffer[i * 4 + 3] = ((bits shr 24) and 0xFF).toByte()
        }
        return gain
    }
}

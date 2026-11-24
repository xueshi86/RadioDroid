package net.programmierecke.radiodroid2.players.loudness

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * ITU-R BS.1770-4 / EBU R128 响度计（纯 JVM 实现，无 Android 依赖）。
 *
 * 只做测量，不改动音频数据；调用方按 PCM 块喂入，随时读取短时与积分响度。
 *
 * 算法要点（与 libebur128、pyloudnorm 同源）：
 * - K 加权：高架滤波器（模拟头部声学）+ RLB 高通（-3dB @ 38Hz）。系数按实际采样率
 *   现算，因此 44.1kHz / 48kHz 等任意采样率都无需重采样即可得到一致读数。
 * - 门限：绝对门限 -70 LUFS；相对门限为过绝对门限部分的能量均值再减 10 LU。
 *   积分响度对同时通过两道门限的块取能量平均。静音段因此不会把读数拉低。
 * - 积分用 400ms 块、100ms 步进（75% 重叠），与标准一致。
 * - 短时为最近 3s 内各块的能量均值，用于实时收敛；积分用于按台持久化。
 *
 * 线程模型：写入（[process]）应在单一音频线程，读取可在任意线程。
 * 每次块结算后把结果写入 volatile 字段，读侧无需加锁。
 *
 * @param sampleRate   输入 PCM 采样率（Hz），非法值回退 48kHz
 * @param channelCount 输入 PCM 声道数，非法值回退 1
 */
class LoudnessMeter(sampleRate: Int, channelCount: Int) {

    companion object {
        /** 绝对门限：低于此响度的块不参与积分。 */
        const val ABSOLUTE_GATE_LUFS = -70.0

        /** 相对门限：比过绝对门限的能量均值低 10 LU 以上的块被剔除。 */
        const val RELATIVE_GATE_LU = -10.0

        /** 积分块长度（秒），标准值 0.4。 */
        const val BLOCK_SECONDS = 0.4

        /** 块步进（秒），标准值 0.1（75% 重叠）。 */
        const val HOP_SECONDS = 0.1

        /** 短时窗口（秒），标准值 3。 */
        const val SHORT_TERM_SECONDS = 3.0

        /**
         * 积分累积上限（秒）。达到后停止累积、保留现有结果：
         * 60s 有效音频对电台响度估计已足够，同时给块缓冲一个确定的边界。
         */
        const val MAX_INTEGRATION_SECONDS = 60.0

        /**
         * 峰值保持的释放速度（dB/s）。峰值只用来判断"还能提多少"，
         * 不需要跟随每一个瞬时尖峰：释放太慢会让一次爆破音永久压低提升量，
         * 太快又会忽略真实的持续高电平。6dB/s 约 10 秒回落 60dB。
         */
        const val PEAK_RELEASE_DB_PER_SECOND = 6.0

        /** BS.1770 校准常数。 */
        private const val CALIBRATION_OFFSET = -0.691

        /** 低于该幅度（约 -80dBFS）视为静音，避免对 0 取对数。 */
        private const val PEAK_SILENCE_FLOOR = 1e-4

        /** 每个 400ms 块包含的子块数（4）。 */
        private val SUB_BLOCKS_PER_BLOCK = (BLOCK_SECONDS / HOP_SECONDS).roundToInt()

        // libebur128 使用的滤波器设计参数（与标准 48kHz 系数等价，按采样率重算）
        private const val SHELF_F0 = 1681.974450955533
        private const val SHELF_GAIN_DB = 3.999843853973347
        private const val SHELF_Q = 0.7071752369554196
        private const val SHELF_VB_EXPONENT = 0.4996667741545416

        private const val HIGHPASS_F0 = 38.13547087602444
        private const val HIGHPASS_Q = 0.5003270373238773

        /**
         * 声道权重（BS.1770 表 1）：L/R/C = 1.0，Ls/Rs = +1.5dB（1.41），LFE 不计入。
         * 电台流绝大多数是单声道或立体声，多声道仅作保守近似。
         */
        private fun channelWeights(channelCount: Int): DoubleArray = when {
            channelCount <= 0 -> doubleArrayOf(1.0)
            channelCount <= 3 -> DoubleArray(channelCount) { 1.0 }
            else -> DoubleArray(channelCount) { index ->
                when (index) {
                    3 -> 0.0          // LFE 不计入
                    4, 5 -> 1.41      // 环绕声道
                    else -> 1.0
                }
            }
        }
    }

    /** 生效的采样率。 */
    val sampleRate: Int = if (sampleRate > 0) sampleRate else 48000

    /** 生效的声道数。 */
    val channelCount: Int = if (channelCount > 0) channelCount else 1

    private val weights = channelWeights(this.channelCount)

    /** 每声道两级 K 加权滤波器（[0]=高架，[1]=高通）。 */
    private val filters: Array<Array<Biquad>> = Array(this.channelCount) {
        val shelf = Biquad.highShelf(this.sampleRate)
        val highpass = Biquad.highPass(this.sampleRate)
        arrayOf(shelf, highpass)
    }

    /** 每 100ms 子块的帧数。 */
    private val framesPerSubBlock = (this.sampleRate * HOP_SECONDS).roundToInt().coerceAtLeast(1)

    /** 400ms 块的帧数。 */
    private val framesPerBlock = framesPerSubBlock * SUB_BLOCKS_PER_BLOCK

    /** 短时窗口容纳的块数（3s / 100ms）。 */
    private val shortTermCapacity = (SHORT_TERM_SECONDS / HOP_SECONDS).roundToInt()

    /** 积分块上限（60s / 100ms）。 */
    private val integratedCapacity = (MAX_INTEGRATION_SECONDS / HOP_SECONDS).roundToInt()

    // ---- 子块累积 ----
    private var subBlockSum = 0.0
    private var subBlockFrames = 0

    /** 当前 100ms 子块内的样本峰值（绝对值）。 */
    private var subBlockPeak = 0.0

    // ---- 400ms 块窗口（存各子块的加权平方和） ----
    private val blockSumRing = DoubleArray(SUB_BLOCKS_PER_BLOCK)
    private var blockRingCount = 0
    private var blockRingPos = 0

    // ---- 短时窗口（存各 400ms 块的能量均方） ----
    private val shortTermRing = DoubleArray(shortTermCapacity)
    private var shortTermCount = 0
    private var shortTermPos = 0

    // ---- 积分块（存各 400ms 块的能量均方） ----
    private val integratedBlocks = DoubleArray(integratedCapacity)
    private var integratedCount = 0

    // ---- 对外快照（写侧单一音频线程，读侧任意线程） ----
    @Volatile
    private var shortTermLufs: Float = Float.NaN

    @Volatile
    private var integratedLufs: Float = Float.NaN

    @Volatile
    private var measuredSeconds: Float = 0f

    /** 峰值保持（线性幅度，带释放）。 */
    @Volatile
    private var peakHold: Double = 0.0

    /** 已结算的 400ms 块数（含静音块）。 */
    @Volatile
    private var blockCount: Int = 0

    /**
     * 喂入一段交织 PCM。
     *
     * @param buffer      float PCM，取值范围 [-1, 1]
     * @param offset      起始下标（以样本计，非帧）
     * @param size        有效样本数；不足整帧的尾部样本被忽略
     */
    fun process(buffer: FloatArray, offset: Int, size: Int) {
        if (size <= 0 || offset < 0) {
            return
        }
        val end = (offset + size).coerceAtMost(buffer.size)
        val frames = (end - offset) / channelCount
        var index = offset

        for (frame in 0 until frames) {
            var weightedSquareSum = 0.0
            for (channel in 0 until channelCount) {
                val raw = buffer[index].toDouble()
                // 峰值按原始样本统计（不过 K 加权、不做门限）：它回答的是"离满刻度还有多远"，
                // 与响度是两回事
                val absRaw = abs(raw)
                if (absRaw > subBlockPeak) {
                    subBlockPeak = absRaw
                }
                val weight = weights[channel]
                if (weight == 0.0) {
                    index++
                    continue
                }
                val filtered = filters[channel][0].process(raw)
                val weighted = filters[channel][1].process(filtered)
                weightedSquareSum += weight * weighted * weighted
                index++
            }
            subBlockSum += weightedSquareSum
            subBlockFrames++
            if (subBlockFrames >= framesPerSubBlock) {
                flushSubBlock()
            }
        }
    }

    /**
     * 当前短时响度（最近 3s）；尚无完整 400ms 块或整段静音（读数为 -∞）时返回 null。
     */
    fun getShortTermLufs(): Float? = shortTermLufs.takeIf { it.isFinite() }

    /** 当前积分响度；没有通过门限的块（静音/过短）时返回 null。 */
    fun getIntegratedLufs(): Float? = integratedLufs.takeIf { it.isFinite() }

    /** 已完成测量的音频时长（秒），用于置信度判断。 */
    fun getMeasuredSeconds(): Float = measuredSeconds

    /**
     * 当前峰值（dBFS，带 6dB/s 释放）；尚无任何声音（峰值接近 0）时返回 null。
     *
     * 用来判断"还能提多少"：提升量 = 天花板 − 峰值。
     */
    fun getPeakDbfs(): Float? =
        if (peakHold > PEAK_SILENCE_FLOOR) (20.0 * log10(peakHold)).toFloat() else null

    /** 已结算的块数，可用来判断测量是否已稳定。 */
    fun getBlockCount(): Int = blockCount

    /** 清空全部状态（换台/换格式时调用）。 */
    fun reset() {
        for (channelFilters in filters) {
            for (filter in channelFilters) {
                filter.reset()
            }
        }
        subBlockSum = 0.0
        subBlockFrames = 0
        subBlockPeak = 0.0
        peakHold = 0.0
        blockRingCount = 0
        blockRingPos = 0
        shortTermCount = 0
        shortTermPos = 0
        integratedCount = 0
        shortTermLufs = Float.NaN
        integratedLufs = Float.NaN
        measuredSeconds = 0f
        blockCount = 0
    }

    private fun flushSubBlock() {
        // 峰值保持：先按释放速度衰减，再与本周期的峰值取大
        val decay = Math.pow(10.0, -PEAK_RELEASE_DB_PER_SECOND * HOP_SECONDS / 20.0)
        peakHold = max(subBlockPeak, peakHold * decay)
        subBlockPeak = 0.0

        blockSumRing[blockRingPos] = subBlockSum
        blockRingPos = (blockRingPos + 1) % SUB_BLOCKS_PER_BLOCK
        if (blockRingCount < SUB_BLOCKS_PER_BLOCK) {
            blockRingCount++
        }
        subBlockSum = 0.0
        subBlockFrames = 0

        if (blockRingCount < SUB_BLOCKS_PER_BLOCK) {
            return
        }

        var total = 0.0
        for (i in 0 until SUB_BLOCKS_PER_BLOCK) {
            total += blockSumRing[i]
        }
        val meanSquare = total / framesPerBlock
        onBlockCompleted(meanSquare)
    }

    /** 一个 400ms 块结算完成：更新短时、积分与对外快照。 */
    private fun onBlockCompleted(meanSquare: Double) {
        blockCount++

        // 短时：最近 3s 内的块能量平均
        shortTermRing[shortTermPos] = meanSquare
        shortTermPos = (shortTermPos + 1) % shortTermCapacity
        if (shortTermCount < shortTermCapacity) {
            shortTermCount++
        }
        var shortSum = 0.0
        for (i in 0 until shortTermCount) {
            shortSum += shortTermRing[i]
        }
        shortTermLufs = loudnessOf(shortSum / shortTermCount).toFloat()

        // 积分：累积到上限即停，保留已测结果
        if (integratedCount < integratedCapacity) {
            integratedBlocks[integratedCount] = meanSquare
            integratedCount++
            measuredSeconds = (integratedCount * HOP_SECONDS).toFloat()
            integratedLufs = computeIntegratedLufs().toFloat()
        }
    }

    /**
     * 按 BS.1770 双门限计算积分响度。
     * 第一遍按绝对门限求能量均值得到相对门限，第二遍同时通过两道门限的块取能量平均。
     */
    private fun computeIntegratedLufs(): Double {
        if (integratedCount == 0) {
            return Double.NaN
        }

        var absoluteSum = 0.0
        var absolutePassed = 0
        for (i in 0 until integratedCount) {
            val meanSquare = integratedBlocks[i]
            if (loudnessOf(meanSquare) > ABSOLUTE_GATE_LUFS) {
                absoluteSum += meanSquare
                absolutePassed++
            }
        }
        if (absolutePassed == 0) {
            return Double.NaN
        }

        val relativeGate = loudnessOf(absoluteSum / absolutePassed) + RELATIVE_GATE_LU

        var gatedSum = 0.0
        var gatedCount = 0
        for (i in 0 until integratedCount) {
            val meanSquare = integratedBlocks[i]
            val loudness = loudnessOf(meanSquare)
            if (loudness > ABSOLUTE_GATE_LUFS && loudness > relativeGate) {
                gatedSum += meanSquare
                gatedCount++
            }
        }
        if (gatedCount == 0) {
            return Double.NaN
        }
        return loudnessOf(gatedSum / gatedCount)
    }

    private fun loudnessOf(meanSquare: Double): Double =
        if (meanSquare <= 0.0) Double.NEGATIVE_INFINITY
        else CALIBRATION_OFFSET + 10.0 * log10(meanSquare)

    /**
     * 二阶 IIR 段，转置直接 II 型（Transposed Direct Form II）：
     * 比直接 I 型少一半状态延迟、对定点/浮点误差更稳，系数已按 a0 归一。
     */
    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(input: Double): Double {
            val output = b0 * input + z1
            z1 = b1 * input - a1 * output + z2
            z2 = b2 * input - a2 * output
            return output
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        companion object {
            /** K 加权第一级：高架滤波器，+4dB @ 高频。 */
            fun highShelf(sampleRate: Int): Biquad {
                val k = tan(PI * SHELF_F0 / sampleRate)
                val vh = 10.0.pow(SHELF_GAIN_DB / 20.0)
                val vb = vh.pow(SHELF_VB_EXPONENT)
                val denominator = 1.0 + k / SHELF_Q + k * k
                val b0 = (vh + vb * k / SHELF_Q + k * k) / denominator
                val b1 = 2.0 * (k * k - vh) / denominator
                val b2 = (vh - vb * k / SHELF_Q + k * k) / denominator
                val a1 = 2.0 * (k * k - 1.0) / denominator
                val a2 = (1.0 - k / SHELF_Q + k * k) / denominator
                return Biquad(b0, b1, b2, a1, a2)
            }

            /**
             * K 加权第二级：RLB 高通（-3dB @ 38.135Hz）。
             * 分子固定为 [1, -2, 1]（与 libebur128 一致，避免整体增益偏移）。
             */
            fun highPass(sampleRate: Int): Biquad {
                val k = tan(PI * HIGHPASS_F0 / sampleRate)
                val denominator = 1.0 + k / HIGHPASS_Q + k * k
                val a1 = 2.0 * (k * k - 1.0) / denominator
                val a2 = (1.0 - k / HIGHPASS_Q + k * k) / denominator
                return Biquad(1.0, -2.0, 1.0, a1, a2)
            }
        }
    }
}

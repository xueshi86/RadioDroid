package net.programmierecke.radiodroid2.players.loudness

import kotlin.math.abs
import kotlin.math.pow

/**
 * 按台响度补偿的增益决策器（纯逻辑，无 Android 依赖，可直接单测）。
 *
 * 设计取舍（方案 B' v2）：主诉是「跨台切换时响度跳变」，解法是**按台静态增益**，
 * 而不是台内动态压缩。因此：
 * - 只衰减、不提升：增益上限锁在 0dB（系数 1.0）。提升相当于放大已经接近满刻度的
 *   MP3/AAC 流，极易削波，且需要限幅器兜底；衰减则天然安全。
 * - 死区 ±[deadZoneLu] LU：测量误差与节目自身起伏都在这个量级，不进出死区反复抖动。
 * - 分两档收敛：**首次校准**用 [calibrationStepDbPerSecond] 快速到位（一次开台只经历一次），
 *   校准完成后降为 [maxStepDbPerSecond] 慢速跟踪，避免台内自然起伏被过度追随。
 * - 切台时若已有本次运行的测量，[snapTo] 直接到位，不经历任何渐变。
 * - 没有测量时从**上一台实际生效的增益**起步（见 [reset]），而不是固定猜一个值：
 *   电台之间响度是同数量级的，沿用上一台比固定 -4dB 更接近，开台那一下的跳变更小。
 *
 * 目标响度取 [DEFAULT_TARGET_LUFS]：比多数网络电台的实测值更轻一档，
 * 保证「只衰减」策略下仍有可观的调整余地。
 */
class LoudnessGainController(
    private val targetLufs: Double = DEFAULT_TARGET_LUFS,
    private val maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB,
    private val deadZoneLu: Double = DEFAULT_DEAD_ZONE_LU,
    private val maxStepDbPerSecond: Double = DEFAULT_MAX_STEP_DB_PER_SECOND,
    private val calibrationStepDbPerSecond: Double = DEFAULT_CALIBRATION_STEP_DB_PER_SECOND,
    private val defaultInitialGainDb: Double = INITIAL_GAIN_DB,
) {

    companion object {
        /** 目标响度（LUFS）。 */
        const val DEFAULT_TARGET_LUFS = -16.0

        /** 最大衰减量（dB，正数表示衰减上限）。 */
        const val DEFAULT_MAX_ATTENUATION_DB = 12.0

        /** 死区（LU）：目标与实际相差在此范围内不做调整。 */
        const val DEFAULT_DEAD_ZONE_LU = 1.5

        /** 校准完成后的跟踪限速（dB/s）：只在电台自身响度缓慢漂移时起作用。 */
        const val DEFAULT_MAX_STEP_DB_PER_SECOND = 1.0

        /**
         * 首次校准限速（dB/s）。开台后测到的第一个稳定读数就把增益推到位：
         * 8dB/s 配合 250ms 轮询即每步 2dB，最坏 -4→-12dB 也在 1 秒内完成，
         * 不用让用户听十几秒的渐变。
         */
        const val DEFAULT_CALIBRATION_STEP_DB_PER_SECOND = 8.0

        /**
         * 首听默认增益（dB）。测量未完成前先保守衰减，避免一上来就比别的台响；
         * 测到结果后立即快速校准到目标。
         */
        const val INITIAL_GAIN_DB = -4.0

        /**
         * 本台手动微调的上限（dB，两个方向各 6dB）。
         * 微调叠加在实测增益上，最终仍受 [clampGainDb] 约束（不低于 -12dB、不高于 0dB），
         * 因此永远不会放大到超过原始信号——避免削波。
         */
        const val MAX_TRIM_DB = 6.0

        /** 判定「已到目标」的容差（dB），用于结束快速校准阶段。 */
        private const val CALIBRATION_EPSILON_DB = 0.05

        /** dB → 线性系数（限幅在 0~1，调用方再与音量相乘）。 */
        @JvmStatic
        fun dBToFactor(db: Double): Float = 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 1f)

        /** 把增益限制在「最多衰减 12dB、最多 0dB（不放大）」的合法区间内。 */
        @JvmStatic
        @JvmOverloads
        fun clampGainDb(db: Double, maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB): Double =
            if (!db.isFinite()) 0.0 else db.coerceIn(-maxAttenuationDb, 0.0)

        /**
         * 实测基准增益 + 本台微调 → 实际下发的增益。
         *
         * 微调量先限幅到 ±[MAX_TRIM_DB]，叠加后再限幅到 [-12, 0]：
         * 因此微调**永远不会把增益推到 0dB 以上**（不放大、不削波），
         * 对手动调轻的电台也没有额外限制。
         */
        @JvmStatic
        @JvmOverloads
        fun effectiveGainDb(
            baseGainDb: Double,
            trimDb: Double,
            maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB,
        ): Double {
            val trim = if (trimDb.isFinite()) trimDb.coerceIn(-MAX_TRIM_DB, MAX_TRIM_DB) else 0.0
            return clampGainDb(baseGainDb + trim, maxAttenuationDb)
        }
    }

    /** 当前生效的增益（dB，≤ 0）。 */
    var currentGainDb: Double = clampGainDb(defaultInitialGainDb)
        private set

    /** 是否已完成首次校准（完成后不再使用快速档）。 */
    var isCalibrated: Boolean = false
        private set

    /**
     * 测量值对应的目标增益（dB）。
     *
     * @param measuredLufs 实测积分响度；null/非有限值表示尚无有效测量，维持 0dB 不动
     */
    fun targetGainDb(measuredLufs: Double?): Double {
        if (measuredLufs == null || !measuredLufs.isFinite()) {
            return 0.0
        }
        val delta = targetLufs - measuredLufs
        if (abs(delta) <= deadZoneLu) {
            return 0.0
        }
        // 只衰减：正偏差（电台比目标轻）一律不提升
        return delta.coerceIn(-maxAttenuationDb, 0.0)
    }

    /**
     * 按限速逼近目标。首次校准用快速档，完成后降为慢速跟踪。
     *
     * @param measuredLufs   当前实测积分响度；null 表示还没有可信读数，此时保持不动
     * @param elapsedSeconds 距上次调用的秒数
     * @return 调整后的当前增益（dB）
     */
    fun update(measuredLufs: Double?, elapsedSeconds: Double): Double {
        if (measuredLufs == null || !measuredLufs.isFinite()) {
            // 没有有效测量就不动：此时 targetGainDb 会返回 0，若照常收敛会把首听的
            // -4dB 凭空抬到 0dB，开台瞬间音量反而先升后降
            return currentGainDb
        }
        val target = targetGainDb(measuredLufs)
        val step = if (isCalibrated) maxStepDbPerSecond else calibrationStepDbPerSecond
        val maxStep = step * elapsedSeconds.coerceAtLeast(0.0)
        val diff = target - currentGainDb
        currentGainDb += diff.coerceIn(-maxStep, maxStep)
        if (abs(target - currentGainDb) <= CALIBRATION_EPSILON_DB) {
            isCalibrated = true
        }
        return currentGainDb
    }

    /**
     * 直接跳到某响度对应的增益（本次运行已测过该台时使用），不做渐变。
     *
     * @return 跳转后的增益（dB）
     */
    fun snapTo(measuredLufs: Double?): Double {
        currentGainDb = targetGainDb(measuredLufs)
        // 已有本次运行的测量即视为已校准：后续按慢速跟踪即可
        isCalibrated = true
        return currentGainDb
    }

    /**
     * 重置为「未校准」状态，并指定起始增益。
     *
     * @param startGainDb 起始增益（dB）。切台时传上一台实际生效的增益，
     *   让开台瞬间就落在接近正确的水平；首次播放传 [INITIAL_GAIN_DB]。
     *   超出 [-上限, 0] 的值会被限幅。
     */
    @JvmOverloads
    fun reset(startGainDb: Double = defaultInitialGainDb) {
        currentGainDb = clampGainDb(startGainDb, maxAttenuationDb)
        isCalibrated = false
    }

    /** 当前增益对应的线性系数（0~1）。 */
    fun gainFactor(): Float = dBToFactor(currentGainDb)
}

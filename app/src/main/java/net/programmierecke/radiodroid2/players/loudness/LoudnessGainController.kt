package net.programmierecke.radiodroid2.players.loudness

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * 按台响度补偿的增益决策器（纯逻辑，无 Android 依赖，可直接单测）。
 *
 * 主诉是「跨台切换时响度跳变」，解法是**按台静态增益**，而不是台内动态压缩：
 * - 双向调整：比目标响的台衰减（最多 -12dB），比目标轻的台提升（最多 +6dB）。
 *   只压不抬时轻台永远没人管，高低不平的问题只能解决一半。
 * - 提升量受**峰值余量**约束：谈话类电台常常"均值低、峰值高"，硬提 +6dB 会把
 *   本来就在 -2dBFS 的爆破音顶到 +4dBFS。这里按实测峰值算可用余量，
 *   不允许把信号本身推过满刻度（处理器里还有软限幅兜底）。
 * - 死区 ±[deadZoneLu] LU：测量误差与节目自身起伏都在这个量级，不进出死区反复抖动。
 * - 分两档收敛：**首次校准**用 [calibrationStepDbPerSecond] 快速到位（一次开台只经历一次），
 *   校准完成后降为 [maxStepDbPerSecond] 慢速跟踪，避免台内自然起伏被过度追随。
 * - 切台时若已有本次运行的测量，[snapTo] 直接到位，不经历任何渐变。
 * - 没有测量时从**上一台实际生效的增益**起步（见 [reset]）。
 *
 * 目标响度取 [DEFAULT_TARGET_LUFS]：比多数网络电台的实测值更轻一档，
 * 让"压低 12dB / 提升 6dB"这个不对称区间大致覆盖常见电台的分布。
 */
class LoudnessGainController(
    private val targetLufs: Double = DEFAULT_TARGET_LUFS,
    private val maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB,
    private val maxLiftDb: Double = MAX_LIFT_DB,
    private val deadZoneLu: Double = DEFAULT_DEAD_ZONE_LU,
    private val maxStepDbPerSecond: Double = DEFAULT_MAX_STEP_DB_PER_SECOND,
    private val calibrationStepDbPerSecond: Double = DEFAULT_CALIBRATION_STEP_DB_PER_SECOND,
    private val defaultInitialGainDb: Double = INITIAL_GAIN_DB,
    private val peakCeilingDbfs: Double = PEAK_CEILING_DBFS,
) {

    companion object {
        /** 目标响度（LUFS）。 */
        const val DEFAULT_TARGET_LUFS = -16.0

        /** 最大衰减量（dB，正数表示衰减上限）。 */
        const val DEFAULT_MAX_ATTENUATION_DB = 12.0

        /** 最大提升量（dB）。覆盖到约 -22 LUFS 的谈话台。 */
        const val MAX_LIFT_DB = 6.0

        /**
         * 允许的峰值天花板（dBFS）。留 1.5dB 余量给瞬时过冲：
         * 积分响度是"平均值"，短促的爆破音不会体现在 LUFS 里，但会体现在峰值上。
         */
        const val PEAK_CEILING_DBFS = -1.5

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

        /** 判定「已到目标」的容差（dB），用于结束快速校准阶段。 */
        private const val CALIBRATION_EPSILON_DB = 0.05

        /** dB → 线性系数（0 ~ 最大提升系数）。 */
        @JvmStatic
        fun dBToFactor(db: Double): Float = if (!db.isFinite()) {
            1f
        } else {
            10.0.pow(db / 20.0).toFloat().coerceIn(0f, MAX_LIFT_FACTOR)
        }

        /** 最大提升对应的线性系数（+6dB ≈ 1.995）。 */
        private val MAX_LIFT_FACTOR: Float = 10.0.pow(MAX_LIFT_DB / 20.0).toFloat()

        /** 把增益限制在「最多衰减 12dB、最多提升 6dB」的合法区间内。 */
        @JvmStatic
        @JvmOverloads
        fun clampGainDb(
            db: Double,
            maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB,
            maxLiftDb: Double = MAX_LIFT_DB,
        ): Double = if (!db.isFinite()) 0.0 else db.coerceIn(-maxAttenuationDb, maxLiftDb)

        /**
         * 未测过的电台的起步增益：沿用上一台的实际增益，但**只继承衰减、不继承提升**。
         *
         * 为什么不对等：上一台被衰减到 -9dB，带到新台最多让开台那一下偏轻 9dB，
         * 一秒内爬回来，听感是"渐强"；而上一台被提升到 +5dB，带到本来就偏响的台，
         * 开台那一下会**过响 5dB**，随后被压下来，听感是"先炸一下"——两个方向的
         * 难受程度不对称，所以起步值上限取 0dB。
         *
         * @param lastAppliedDb 上一台实际生效的增益；NaN 表示本次运行还没播过
         * @param initialDb     没有上一台时使用的保守默认值
         */
        @JvmStatic
        @JvmOverloads
        fun startGainForNewStation(
            lastAppliedDb: Double,
            initialDb: Double = INITIAL_GAIN_DB,
            maxAttenuationDb: Double = DEFAULT_MAX_ATTENUATION_DB,
        ): Double = if (!lastAppliedDb.isFinite()) {
            clampGainDb(initialDb, maxAttenuationDb)
        } else {
            clampGainDb(min(lastAppliedDb, 0.0), maxAttenuationDb)
        }
    }

    /** 当前生效的增益（dB）。 */
    var currentGainDb: Double = clampGainDb(defaultInitialGainDb)
        private set

    /** 是否已完成首次校准（完成后不再使用快速档）。 */
    var isCalibrated: Boolean = false
        private set

    /**
     * 该台允许的提升量（dB），由峰值余量决定。
     *
     * 峰值越低余量越大；峰值未知时返回 0（不许提升），
     * 因为"不知道有多高"时提升就是在赌不会削波。
     */
    fun liftCapacityDb(peakDbfs: Double?): Double {
        if (peakDbfs == null || !peakDbfs.isFinite()) {
            return 0.0
        }
        return (peakCeilingDbfs - peakDbfs).coerceIn(0.0, maxLiftDb)
    }

    /**
     * 测量值对应的目标增益（dB）。
     *
     * 比目标响 → 衰减（最多 [maxAttenuationDb]）；比目标轻 → 提升，
     * 提升量取 [maxLiftDb] 与峰值余量中较小的那个。
     *
     * @param measuredLufs 实测积分响度；null/非有限值表示尚无有效测量，维持不动
     * @param peakDbfs     实测峰值（dBFS）；null 表示未知，此时不提升
     */
    @JvmOverloads
    fun targetGainDb(measuredLufs: Double?, peakDbfs: Double? = null): Double {
        if (measuredLufs == null || !measuredLufs.isFinite()) {
            return 0.0
        }
        val delta = targetLufs - measuredLufs
        if (abs(delta) <= deadZoneLu) {
            return 0.0
        }
        if (delta < 0) {
            // 太响：只受衰减上限约束
            return delta.coerceAtLeast(-maxAttenuationDb)
        }
        // 太轻：受提升上限与峰值余量双重约束
        return delta.coerceAtMost(minOf(maxLiftDb, liftCapacityDb(peakDbfs)))
    }

    /**
     * 按限速逼近目标。首次校准用快速档，完成后降为慢速跟踪。
     *
     * @param measuredLufs   当前实测积分响度；null 表示还没有可信读数，此时保持不动
     * @param peakDbfs       当前实测峰值；决定允许的提升量
     * @param elapsedSeconds 距上次调用的秒数
     * @return 调整后的当前增益（dB）
     */
    fun update(measuredLufs: Double?, peakDbfs: Double?, elapsedSeconds: Double): Double {
        if (measuredLufs == null || !measuredLufs.isFinite()) {
            // 没有有效测量就不动：此时 targetGainDb 会返回 0，若照常收敛会把首听的
            // -4dB 凭空抬到 0dB，开台瞬间音量反而先升后降
            return currentGainDb
        }
        val target = targetGainDb(measuredLufs, peakDbfs)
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
    @JvmOverloads
    fun snapTo(measuredLufs: Double?, peakDbfs: Double? = null): Double {
        currentGainDb = targetGainDb(measuredLufs, peakDbfs)
        // 已有本次运行的测量即视为已校准：后续按慢速跟踪即可
        isCalibrated = true
        return currentGainDb
    }

    /**
     * 重置为「未校准」状态，并指定起始增益。
     *
     * @param startGainDb 起始增益（dB）。切台时传上一台实际生效的增益，
     *   让开台瞬间就落在接近正确的水平；首次播放传 [INITIAL_GAIN_DB]。
     *   超出 [-衰减上限, +提升上限] 的值会被限幅。
     */
    @JvmOverloads
    fun reset(startGainDb: Double = defaultInitialGainDb) {
        currentGainDb = clampGainDb(startGainDb, maxAttenuationDb, maxLiftDb)
        isCalibrated = false
    }

    /** 当前增益对应的线性系数。 */
    fun gainFactor(): Float = dBToFactor(currentGainDb)
}

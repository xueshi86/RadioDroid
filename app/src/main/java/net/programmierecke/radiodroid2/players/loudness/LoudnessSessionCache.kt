package net.programmierecke.radiodroid2.players.loudness

/**
 * 本次运行（进程生命周期）内的响度记忆：**不落盘、不导出、不参与备份**。
 *
 * 记下本次运行已测电台的积分响度与峰值，回到听过的电台时直接到位，不用重测那 1 秒。
 * 峰值也要一起记：提升量受峰值余量约束，若只知道响度而不知道峰值，
 * 回到轻台时就只能保守地不提升（或者盲目提升到顶）。
 *
 * 为什么不留持久化：
 * - 测量值属于「那一路流」，uuid 不变也可能换流（换码率/换服务器），落盘就得处理
 *   指纹、过期、条数上限、导入合并这一整套边界，收益只是省下每次约 1 秒的校准。
 *
 * 因此进程重启即全部遗忘，行为等同于「每次启动重新校准一次」——简单、可预期。
 *
 * 线程安全：只在播放服务的 handler 线程读写，仍加 synchronized 以防御后续复用。
 */
class LoudnessSessionCache(private val maxEntries: Int = MAX_ENTRIES) {

    /** 一次测量的结论：积分响度 + 峰值（两者都可能暂时不可用）。 */
    private class Measurement(val lufs: Float, val peakDbfs: Float)

    /** 键 = uuid + 分隔符 + 流地址：同一 uuid 换流后旧测量不再命中。 */
    private val measurements = LinkedHashMap<String, Measurement>()

    /**
     * 记录一次实测结果。测量时长不足 [MIN_MEASURED_SECONDS] 或响度非法时忽略，
     * 避免把开头几秒的静音/淡入当成结论。
     *
     * @param peakDbfs 实测峰值（dBFS），非法值表示峰值未知（此时不允许提升）
     * @return 是否写入
     */
    @JvmOverloads
    @Synchronized
    fun putLufs(
        stationUuid: String?,
        streamUrl: String?,
        lufs: Float,
        measuredSeconds: Float,
        peakDbfs: Float = Float.NaN,
    ): Boolean {
        if (stationUuid.isNullOrEmpty()) {
            return false
        }
        if (!lufs.isFinite() || lufs > 0f || lufs < MIN_LUFS) {
            return false
        }
        if (!measuredSeconds.isFinite() || measuredSeconds < MIN_MEASURED_SECONDS) {
            return false
        }
        val key = streamKey(stationUuid, streamUrl)
        if (!measurements.containsKey(key) && measurements.size >= maxEntries) {
            trimToSize(measurements, maxEntries * 4 / 5)
        }
        measurements[key] = Measurement(lufs, peakDbfs)
        return true
    }

    /** 读取已测响度；未曾测得（或流地址不同）返回 null。 */
    @Synchronized
    fun lufs(stationUuid: String?, streamUrl: String?): Float? {
        if (stationUuid.isNullOrEmpty()) {
            return null
        }
        return measurements[streamKey(stationUuid, streamUrl)]?.lufs
    }

    /** 读取已测峰值（dBFS）；未知返回 null。 */
    @Synchronized
    fun peakDbfs(stationUuid: String?, streamUrl: String?): Float? {
        if (stationUuid.isNullOrEmpty()) {
            return null
        }
        val peak = measurements[streamKey(stationUuid, streamUrl)]?.peakDbfs
        return if (peak != null && peak.isFinite()) peak else null
    }

    /** 已记忆的电台数量（诊断/测试用）。 */
    @Synchronized
    fun size(): Int = measurements.size

    /** 清空全部记忆。 */
    @Synchronized
    fun clear() {
        measurements.clear()
    }

    private fun streamKey(stationUuid: String, streamUrl: String?): String =
        stationUuid + SEPARATOR + (streamUrl?.trim().orEmpty())

    /** 只增不减的集合必须有界：超限时按插入顺序丢掉最旧的，直到降到 [target]。 */
    private fun trimToSize(map: LinkedHashMap<String, *>, target: Int) {
        val iterator = map.keys.iterator()
        while (map.size > target && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    companion object {
        /** 至少测到这么多音频（秒）才认为可信，与原来的落盘门限一致。 */
        const val MIN_MEASURED_SECONDS = 10f

        /** 记忆条数上限：超过即按插入顺序淘汰最旧的 20%。 */
        const val MAX_ENTRIES = 500

        /** LUFS 下限，与测量端门限一致。 */
        private const val MIN_LUFS = -70f

        /** uuid 与流地址之间的分隔符：uuid 里不会出现该字符。 */
        private const val SEPARATOR = '\u0000'
    }
}

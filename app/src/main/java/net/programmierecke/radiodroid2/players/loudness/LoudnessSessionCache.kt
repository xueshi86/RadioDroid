package net.programmierecke.radiodroid2.players.loudness

/**
 * 本次运行（进程生命周期）内的响度记忆：**不落盘、不导出、不参与备份**。
 *
 * 两件事：
 * 1. 已测电台的积分响度——回到听过一次的电台时直接到位，不用重测那 1 秒；
 * 2. 用户对某个电台的手动微调（dB）——叠加在实测增益上。
 *
 * 为什么不留持久化：
 * - 测量值属于「那一路流」，uuid 不变也可能换流（换码率/换服务器），落盘就得处理
 *   指纹、过期、条数上限、导入合并这一整套边界，收益只是省下每次约 1 秒的校准；
 * - 微调是用户口味，但它的参照是「本次的实测结果」，脱离测量单独持久化意义有限。
 *
 * 因此进程重启即全部遗忘，行为等同于「每次启动重新校准一次」——简单、可预期，
 * 也不会出现「导入旧备份把响度带回来」这类数据问题。
 *
 * 线程安全：测量在播放服务的 handler 线程写、设置界面在主线程读写，全部 synchronized。
 */
class LoudnessSessionCache(private val maxEntries: Int = MAX_ENTRIES) {

    /** 键 = uuid + 分隔符 + 流地址：同一 uuid 换流后旧测量不再命中。 */
    private val lufsByStream = LinkedHashMap<String, Float>()

    /** 键 = uuid：微调属于「电台」而不是「那一路流」，换流后依然适用。 */
    private val trimByStation = LinkedHashMap<String, Float>()

    /**
     * 记录一次实测响度。测量时长不足 [MIN_MEASURED_SECONDS] 或取值非法时忽略，
     * 避免把开头几秒的静音/淡入当成结论。
     *
     * @return 是否写入
     */
    @Synchronized
    fun putLufs(
        stationUuid: String?,
        streamUrl: String?,
        lufs: Float,
        measuredSeconds: Float,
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
        if (!lufsByStream.containsKey(key) && lufsByStream.size >= maxEntries) {
            trimToSize(lufsByStream, maxEntries * 4 / 5)
        }
        lufsByStream[key] = lufs
        return true
    }

    /** 读取已测响度；未曾测得（或流地址不同）返回 null。 */
    @Synchronized
    fun lufs(stationUuid: String?, streamUrl: String?): Float? {
        if (stationUuid.isNullOrEmpty()) {
            return null
        }
        return lufsByStream[streamKey(stationUuid, streamUrl)]
    }

    /**
     * 设置某电台的手动微调。
     *
     * @param db 微调量（dB）。会被限制在 ±[LoudnessGainController.MAX_TRIM_DB]；
     *   传 0 等于清除。
     * @return 实际生效的微调量
     */
    @Synchronized
    fun setTrim(stationUuid: String?, db: Float): Float {
        if (stationUuid.isNullOrEmpty() || !db.isFinite()) {
            return 0f
        }
        val clamped = db.coerceIn(
            -LoudnessGainController.MAX_TRIM_DB.toFloat(),
            LoudnessGainController.MAX_TRIM_DB.toFloat(),
        )
        if (clamped == 0f) {
            trimByStation.remove(stationUuid)
            return 0f
        }
        if (!trimByStation.containsKey(stationUuid) && trimByStation.size >= maxEntries) {
            trimToSize(trimByStation, maxEntries * 4 / 5)
        }
        trimByStation[stationUuid] = clamped
        return clamped
    }

    /** 读取某电台的手动微调（dB）；未设置返回 0。 */
    @Synchronized
    fun trim(stationUuid: String?): Float {
        if (stationUuid.isNullOrEmpty()) {
            return 0f
        }
        return trimByStation[stationUuid] ?: 0f
    }

    /** 已记忆的电台数量（诊断/测试用）。 */
    @Synchronized
    fun size(): Int = lufsByStream.size

    /** 清空全部记忆（关闭响度均衡时调用）。 */
    @Synchronized
    fun clear() {
        lufsByStream.clear()
        trimByStation.clear()
    }

    private fun streamKey(stationUuid: String, streamUrl: String?): String =
        stationUuid + SEPARATOR + (streamUrl?.trim().orEmpty())

    /** 只增不减的集合必须有界：超限时按插入顺序丢掉最旧的，直到降到 [target]。 */
    private fun trimToSize(map: LinkedHashMap<String, Float>, target: Int) {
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

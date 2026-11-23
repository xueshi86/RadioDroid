package net.programmierecke.radiodroid2.players.loudness

/**
 * 「本台微调」的进程内共享状态。
 *
 * 设置界面（[net.programmierecke.radiodroid2.FragmentPlayerSmall] 的对话框）与播放服务
 * （[net.programmierecke.radiodroid2.service.PlayerService]）同处一个进程，直接共享一个
 * 对象即可，比跨进程 AIDL 少一层时序与绑定故障面：界面读写不依赖服务是否已绑定，
 * 服务侧通过 [listener] 即时收到变更并重新下发增益。
 *
 * **不持久化**：只活在本次运行内，进程退出即遗忘——这是「响度均衡不落盘」的一部分。
 */
class LoudnessTrimStore {

    private val trims = LinkedHashMap<String, Float>()

    /**
     * 变更回调：播放服务注册，用于立即把新微调下发到播放器（不依赖 250ms 轮询）。
     * 用 [Runnable] 而不是函数类型，便于 Java 侧直接传 lambda。
     */
    @Volatile
    var listener: Runnable? = null

    /**
     * 设置某电台的微调。
     *
     * @param db 微调量（dB），限幅在 ±[LoudnessGainController.MAX_TRIM_DB]；
     *   传 0（或非有限值）等于清除
     * @return 实际生效的微调量
     */
    @Synchronized
    fun set(stationUuid: String?, db: Float): Float {
        if (stationUuid.isNullOrEmpty()) {
            return 0f
        }
        val max = LoudnessGainController.MAX_TRIM_DB.toFloat()
        val clamped = if (db.isFinite()) db.coerceIn(-max, max) else 0f
        val previous = trims[stationUuid]
        if (clamped == 0f) {
            trims.remove(stationUuid)
        } else {
            if (trims.size >= MAX_ENTRIES && !trims.containsKey(stationUuid)) {
                // 只增不减的集合必须有界
                val iterator = trims.keys.iterator()
                while (trims.size > MAX_ENTRIES * 4 / 5 && iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            trims[stationUuid] = clamped
        }
        if (previous != clamped) {
            listener?.run()
        }
        return clamped
    }

    /** 读取某电台的微调（dB）；未设置返回 0。 */
    @Synchronized
    fun get(stationUuid: String?): Float {
        if (stationUuid.isNullOrEmpty()) {
            return 0f
        }
        return trims[stationUuid] ?: 0f
    }

    /** 已设置微调的电台数量（诊断/测试用）。 */
    @Synchronized
    fun size(): Int = trims.size

    /** 清空全部微调（不触发回调）。 */
    @Synchronized
    fun clear() {
        trims.clear()
    }

    companion object {
        /** 微调条数上限：超过即按插入顺序淘汰最旧的 20%。 */
        const val MAX_ENTRIES = 500

        /** 全进程共用的实例（@JvmField：Java 侧直接 `LoudnessTrimStore.shared`）。 */
        @JvmField
        val shared = LoudnessTrimStore()
    }
}

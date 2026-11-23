package net.programmierecke.radiodroid2.players.loudness

import android.annotation.SuppressLint
import android.content.SharedPreferences

/**
 * 按电台持久化实测响度。
 *
 * 存在默认 SharedPreferences 中（键 `loudness_profile_<uuid>`），因此「导出设置」
 * 与 WebDAV 备份会自动带上——换机后不必重新测量。
 *
 * 记录格式：`lufs;measuredSeconds;updatedAtMs;streamFingerprint` 四段。
 *
 * ## 为什么带流地址指纹
 * 电台的身份是 uuid，而响度属于「那一路流」。radio-browser 上同一 uuid 换流地址
 * （换码率、换服务器、改协议）并不会换 uuid；此时旧测量值属于另一路音频，套用会
 * 安静地给出错误的衰减量（最坏 -12dB），而且永远不会自愈。因此测量时把流地址的
 * 指纹一并存下，读取时指纹不符即视为无档案，重新测一次（约 1 秒）。
 *
 * ## 边界处理
 * - **uuid 为空**（老数据/手工流）：不读不写，播放时不做均衡。
 * - **旧格式/损坏值**：读取时识别失败即删除该键，避免每次开台重复解析。
 * - **过期**：超过 [MAX_AGE_MS] 未更新的档案视为失效（流内容会变），自动清掉。
 * - **无限增长**：每条播放过的电台一条记录，且 uuid 变更会留下孤儿。超过
 *   [MAX_ENTRIES] 时按更新时间淘汰最旧的 20%，与收听统计的条数上限同一思路。
 * - **导入导出**：导出走通用 String 分支；导入按更新时间取较新者（见
 *   [mergeImported]），旧备份不会覆盖本机更新的测量值。
 */
class LoudnessProfileStore(private val prefs: SharedPreferences) {

    /** 一条电台的响度档案。 */
    data class Profile(
        val lufs: Float,
        val measuredSeconds: Float,
        val updatedAtMs: Long,
        val streamFingerprint: String,
    )

    /**
     * 读取某电台的档案；从未测过、指纹不符或已过期返回 null。
     *
     * @param streamUrl 当前播放地址，与记录时的地址指纹比对
     */
    @JvmOverloads
    fun get(
        stationUuid: String?,
        streamUrl: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Profile? {
        if (stationUuid.isNullOrEmpty()) {
            return null
        }
        val key = key(stationUuid)
        val raw = readRaw(key) ?: return null
        val profile = parse(raw)
        if (profile == null) {
            // 旧格式（一期未发布时的三段格式）或损坏值：清掉，省得每次开台重复解析
            prefs.edit().remove(key).apply()
            return null
        }
        // 同一 uuid 换了流：旧测量属于另一路音频，不能套用
        if (profile.streamFingerprint != fingerprintOf(streamUrl)) {
            prefs.edit().remove(key).apply()
            return null
        }
        if (nowMs - profile.updatedAtMs > MAX_AGE_MS) {
            prefs.edit().remove(key).apply()
            return null
        }
        return profile
    }

    /** 写入/更新档案。测量时长不足 [MIN_MEASURED_SECONDS] 时忽略，避免把噪声当结论。 */
    @JvmOverloads
    fun put(
        stationUuid: String?,
        streamUrl: String?,
        lufs: Float,
        measuredSeconds: Float,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (stationUuid.isNullOrEmpty() || !lufs.isFinite() || !measuredSeconds.isFinite()) {
            return false
        }
        if (measuredSeconds < MIN_MEASURED_SECONDS || lufs > 0f || lufs < MIN_LUFS) {
            return false
        }
        val key = key(stationUuid)
        // 只在新增电台时检查容量：容量检查要遍历全部键，不该每 5 秒做一次
        if (!prefs.contains(key)) {
            ensureCapacity()
        }
        prefs.edit()
            .putString(key, encode(Profile(lufs, measuredSeconds, nowMs, fingerprintOf(streamUrl))))
            .apply()
        return true
    }

    /** 删除某电台的档案（手动微调「恢复默认」时用）。 */
    fun remove(stationUuid: String?) {
        if (stationUuid.isNullOrEmpty()) {
            return
        }
        prefs.edit().remove(key(stationUuid)).apply()
    }

    /**
     * 合并导入的档案（设置导入 / WebDAV 恢复共用）。
     *
     * 规则：键必须是 `loudness_profile_<uuid>`，值必须能解析且未过期；同一 uuid
     * 已有记录时保留更新时间较新的一条。因此重复导入、导入旧备份都不会让测量值倒退。
     *
     * 用 `commit()` 而不是 `apply()`：导入完成后应用会立即重启，异步落盘可能来不及
     * 写完就被进程退出打断。
     *
     * @param rawByKey 备份文件中以 `loudness_profile_` 开头的键值对（键含前缀）
     * @return 实际合并的条数
     */
    @JvmOverloads
    @SuppressLint("ApplySharedPref") // 导入后应用会立即重启，必须同步落盘（见方法说明）
    fun mergeImported(rawByKey: Map<String, String>, nowMs: Long = System.currentTimeMillis()): Int {
        if (rawByKey.isEmpty()) {
            return 0
        }
        val editor = prefs.edit()
        var merged = 0
        for ((key, raw) in rawByKey) {
            if (!key.startsWith(KEY_PREFIX) || key.length <= KEY_PREFIX.length) {
                continue
            }
            val incoming = parse(raw) ?: continue
            if (nowMs - incoming.updatedAtMs > MAX_AGE_MS) {
                continue
            }
            val existing = readRaw(key)?.let { parse(it) }
            if (existing != null && existing.updatedAtMs >= incoming.updatedAtMs) {
                continue
            }
            editor.putString(key, encode(incoming))
            merged++
        }
        if (merged > 0) {
            editor.commit()
            // 备份文件可能来自长期使用的设备（档案条数远超上限），导入后同样收敛
            if (size() > MAX_ENTRIES) {
                ensureCapacity()
            }
        }
        return merged
    }

    /** 当前已保存的档案条数（诊断/测试用）。 */
    fun size(): Int = profileKeys().size

    /**
     * 超过上限时按更新时间淘汰最旧的记录，直到降到 [LOW_WATER_ENTRIES]。
     * 收听时长统计有同样的条数上限：只增不减的数据必须有界。
     */
    private fun ensureCapacity() {
        val keys = profileKeys()
        if (keys.size < MAX_ENTRIES) {
            return
        }
        val editor = prefs.edit()
        var remaining = keys.size
        val valid = ArrayList<Pair<Long, String>>(keys.size)
        for (key in keys) {
            val profile = parse(readRaw(key))
            if (profile == null) {
                // 顺带清掉解析不了的记录，否则它们永远占着名额、每次新增都要重扫
                editor.remove(key)
                remaining--
            } else {
                valid.add(profile.updatedAtMs to key)
            }
        }
        for ((_, key) in valid.sortedBy { it.first }) {
            if (remaining <= LOW_WATER_ENTRIES) {
                break
            }
            editor.remove(key)
            remaining--
        }
        editor.apply()
    }

    /** 读原始值。类型被写坏（非 String）时按无记录处理，不让设置导入的边角数据拖垮播放。 */
    private fun readRaw(key: String): String? =
        try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            null
        }

    private fun profileKeys(): List<String> =
        prefs.all.keys.filter { it.startsWith(KEY_PREFIX) && it.length > KEY_PREFIX.length }

    private fun encode(profile: Profile): String =
        "${profile.lufs};${profile.measuredSeconds};${profile.updatedAtMs};${profile.streamFingerprint}"

    companion object {
        /** 至少测到这么多音频（秒）才认为可信。 */
        const val MIN_MEASURED_SECONDS = 10f

        /** SharedPreferences 键前缀；导入/导出/计数都靠它识别档案键。 */
        const val KEY_PREFIX = "loudness_profile_"

        /** 档案条数上限；超过即按更新时间淘汰。 */
        const val MAX_ENTRIES = 500

        /** 淘汰后的目标条数（一次淘汰 20%，避免每加一条都触发全量扫描）。 */
        private const val LOW_WATER_ENTRIES = MAX_ENTRIES * 4 / 5

        /** 档案有效期：超过 90 天未重新测量即失效（电台换流、改版都会让旧值失真）。 */
        const val MAX_AGE_MS = 90L * 24 * 60 * 60 * 1000

        /** LUFS 下限，与测量端门限一致。 */
        private const val MIN_LUFS = -70f

        private fun key(stationUuid: String) = KEY_PREFIX + stationUuid

        /**
         * 流地址指纹。只用 `hashCode` 的十六进制表示：它只需区分同一 uuid 下的
         * 两个地址，不作为跨台身份标识，32 位足够。
         */
        @JvmStatic
        fun fingerprintOf(streamUrl: String?): String {
            val url = streamUrl?.trim().orEmpty()
            return if (url.isEmpty()) "" else Integer.toHexString(url.hashCode())
        }

        private fun parse(raw: String?): Profile? {
            if (raw.isNullOrEmpty()) {
                return null
            }
            val parts = raw.split(';')
            // 只认四段格式：一期未发布时的三段格式没有指纹，按无效处理（重测约 1 秒）
            if (parts.size != 4) {
                return null
            }
            val lufs = parts[0].toFloatOrNull() ?: return null
            val seconds = parts[1].toFloatOrNull() ?: return null
            val updated = parts[2].toLongOrNull() ?: return null
            if (!lufs.isFinite() || lufs < MIN_LUFS || lufs > 0f) {
                return null
            }
            if (!seconds.isFinite() || seconds < 0f) {
                return null
            }
            if (updated <= 0L) {
                return null
            }
            return Profile(lufs, seconds, updated, parts[3])
        }
    }
}

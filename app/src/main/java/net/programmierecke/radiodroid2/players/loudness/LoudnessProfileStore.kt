package net.programmierecke.radiodroid2.players.loudness

import android.content.SharedPreferences

/**
 * 按电台持久化实测响度。
 *
 * 存在默认 SharedPreferences 中（键 `loudness_profile_<uuid>`），因此「导出设置」
 * 与 WebDAV 备份会自动带上——换机后不必重新测量。
 *
 * 值为 `lufs;measuredSeconds;updatedAtMs` 三段，解析失败一律当作无记录。
 */
class LoudnessProfileStore(private val prefs: SharedPreferences) {

    /** 一条电台的响度档案。 */
    data class Profile(
        val lufs: Float,
        val measuredSeconds: Float,
        val updatedAtMs: Long,
    )

    /** 读取某电台的档案；从未测过返回 null。 */
    fun get(stationUuid: String?): Profile? {
        if (stationUuid.isNullOrEmpty()) {
            return null
        }
        val raw = prefs.getString(key(stationUuid), null) ?: return null
        val parts = raw.split(';')
        if (parts.size < 3) {
            return null
        }
        val lufs = parts[0].toFloatOrNull() ?: return null
        if (!lufs.isFinite() || lufs < -70f || lufs > 0f) {
            return null
        }
        return Profile(
            lufs = lufs,
            measuredSeconds = parts[1].toFloatOrNull() ?: 0f,
            updatedAtMs = parts[2].toLongOrNull() ?: 0L,
        )
    }

    /** 写入/更新档案。测量时长不足 [MIN_MEASURED_SECONDS] 时忽略，避免把噪声当结论。 */
    @JvmOverloads
    fun put(stationUuid: String?, lufs: Float, measuredSeconds: Float, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (stationUuid.isNullOrEmpty() || !lufs.isFinite()) {
            return false
        }
        if (measuredSeconds < MIN_MEASURED_SECONDS || lufs > 0f) {
            return false
        }
        prefs.edit()
            .putString(key(stationUuid), "$lufs;$measuredSeconds;$nowMs")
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

    companion object {
        /** 至少测到这么多音频（秒）才认为可信。 */
        const val MIN_MEASURED_SECONDS = 10f

        private const val KEY_PREFIX = "loudness_profile_"

        private fun key(stationUuid: String) = KEY_PREFIX + stationUuid
    }
}

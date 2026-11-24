package net.programmierecke.radiodroid2.players

import kotlin.math.log10
import kotlin.math.pow

/**
 * 应用内音量滑杆 → 播放器线性增益（纯函数，可单测）。
 *
 * 曲线按 **dB 线性**分布：滑杆 100% = 0dB（满功率）、0 = 静音，
 * db = [MAX_DIGITAL_ATTENUATION_DB] × (v/100 − 1)。
 * 人耳对响度是对数感知，所以 dB 线性等于"每推一格听感变化差不多"，
 * 同时天然满足单调性（不会出现推上去反而变轻的档位）。
 *
 * 为什么不是旧的对称指数曲线：旧曲线 `2^(2r−1)` 值域是 [0.5, 2.0]，与用户音量
 * 相乘后交给 ExoPlayer，而对方把参数硬限幅在 [0,1]——50% 以上全部撞顶，
 * 滑杆后半段是死的；且它与响度补偿共用一个乘数，会把补偿量一起吞掉。
 * 现在曲线值域收敛到 [0,1]，乘数只表达"用户想多大声"，互不侵占。
 */
object VolumeCurve {

    /** 滑杆最低非零档对应的数字衰减（dB）。34dB ≈ 主线系统媒体音量的全量程。 */
    const val MAX_DIGITAL_ATTENUATION_DB = 34f

    /** 滑杆满格对应的音量值（0-100）。 */
    const val FULL_VOLUME = 100f

    /**
     * @param volume 应用内音量（0-100），超出范围会被夹取
     * @return 线性增益（0~1），0 表示静音
     */
    @JvmStatic
    fun gainForVolume(volume: Float): Float {
        if (!volume.isFinite()) {
            return 0f
        }
        val ratio = (volume / FULL_VOLUME).coerceIn(0f, 1f)
        if (ratio <= 0f) {
            return 0f
        }
        val db = MAX_DIGITAL_ATTENUATION_DB * (ratio - 1f)
        return 10.0.pow((db / 20.0).toDouble()).toFloat()
    }

    /** 线性增益对应的 dB 值（测试与日志用）。 */
    @JvmStatic
    fun volumeToDb(volume: Float): Float {
        val gain = gainForVolume(volume)
        return if (gain <= 0f) Float.NEGATIVE_INFINITY else (20.0 * log10(gain.toDouble())).toFloat()
    }
}

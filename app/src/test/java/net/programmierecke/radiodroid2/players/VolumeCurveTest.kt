package net.programmierecke.radiodroid2.players

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 音量曲线测试。
 *
 * 三条硬要求：端点正确（0 静音 / 100 满功率）、全程单调递增、
 * 满格不再超过 1.0（旧的 maxGain×指数曲线乘出来是 2.0，会被 ExoPlayer 截断）。
 */
class VolumeCurveTest {

    @Test
    fun `零点静音满格为单位增益`() {
        assertEquals(0f, VolumeCurve.gainForVolume(0f), 0f)
        assertEquals(1f, VolumeCurve.gainForVolume(100f), 1e-6f)
    }

    @Test
    fun `全程单调递增且不超过1`() {
        var previous = -1f
        for (v in 0..100) {
            val gain = VolumeCurve.gainForVolume(v.toFloat())
            assertTrue("v=$v 增益应大于前一档", gain > previous)
            assertTrue("v=$v 增益不得超过 1.0", gain <= 1.0f)
            previous = gain
        }
    }

    @Test
    fun `每档衰减步进相等`() {
        // 34dB / 100 档 = 每档 0.34dB
        val step = VolumeCurve.volumeToDb(80f) - VolumeCurve.volumeToDb(70f)
        assertEquals(3.4f, step, 0.05f)
    }

    @Test
    fun `半格约负十七分贝`() {
        assertEquals(-17f, VolumeCurve.volumeToDb(50f), 0.1f)
    }

    @Test
    fun `超出范围被夹取`() {
        assertEquals(0f, VolumeCurve.gainForVolume(-10f), 0f)
        assertEquals(1f, VolumeCurve.gainForVolume(250f), 1e-6f)
    }

    @Test
    fun `非有限值按静音处理`() {
        assertEquals(0f, VolumeCurve.gainForVolume(Float.NaN), 0f)
        assertEquals(0f, VolumeCurve.gainForVolume(Float.NEGATIVE_INFINITY), 0f)
    }
}

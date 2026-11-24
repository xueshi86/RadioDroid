package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [LoudnessGainController] 的决策逻辑校验。
 *
 * 硬约束：衰减上限 -12dB、提升上限 +6dB、提升受峰值余量约束、死区 ±1.5LU、
 * 首次校准快速到位（8dB/s）、校准后慢速跟踪（1dB/s）、切台直接到位。
 */
class LoudnessGainControllerTest {

    @Test
    fun `比目标更响的电台按差值衰减`() {
        val controller = LoudnessGainController()
        // 目标 -16，实测 -10 → 需要 -6dB
        assertEquals(-6.0, controller.targetGainDb(-10.0, -1.0), 0.001)
    }

    @Test
    fun `比目标更轻的电台按峰值余量提升`() {
        val controller = LoudnessGainController()
        // 实测 -22，需要 +6；峰值 -3dBFS 只允许提 1.5dB（天花板 -1.5）
        assertEquals(1.5, controller.targetGainDb(-22.0, -3.0), 0.001)
    }

    @Test
    fun `提升受上限六分贝约束`() {
        val controller = LoudnessGainController()
        // 峰值 -10dBFS 余量 8.5dB，但提升上限是 6dB
        assertEquals(6.0, controller.targetGainDb(-30.0, -10.0), 0.001)
    }

    @Test
    fun `峰值未知时不提升`() {
        val controller = LoudnessGainController()
        // 不知道有多高就提升，等于赌不会削波
        assertEquals(0.0, controller.targetGainDb(-22.0, null), 0.001)
    }

    @Test
    fun `峰值越高可用提升越小`() {
        val controller = LoudnessGainController()
        val lowPeak = controller.targetGainDb(-22.0, -12.0)
        val highPeak = controller.targetGainDb(-22.0, -2.0)
        assertTrue("峰值低时应提得更多", lowPeak > highPeak)
        assertEquals(0.5, highPeak, 0.001)
    }

    @Test
    fun `死区内不调整`() {
        val controller = LoudnessGainController()
        assertEquals(0.0, controller.targetGainDb(-16.5), 0.001)
        assertEquals(0.0, controller.targetGainDb(-15.0), 0.001)
        assertEquals(0.0, controller.targetGainDb(-14.5), 0.001)
    }

    @Test
    fun `衰减有上限`() {
        val controller = LoudnessGainController()
        // 实测 -2，需要 -14dB，但上限 12dB
        assertEquals(-12.0, controller.targetGainDb(-2.0), 0.001)
    }

    @Test
    fun `无测量时目标为零增益`() {
        val controller = LoudnessGainController()
        assertEquals(0.0, controller.targetGainDb(null), 0.001)
        assertEquals(0.0, controller.targetGainDb(Float.NaN.toDouble()), 0.001)
        assertEquals(0.0, controller.targetGainDb(Double.NEGATIVE_INFINITY), 0.001)
    }

    @Test
    fun `首次校准一秒内到位`() {
        val controller = LoudnessGainController()
        // 首听 -4dB，实测 -12 → 目标 -4dB；8dB/s、250ms 一步即 2dB，需 4 步（1 秒）
        repeat(4) { controller.update(-12.0, -5.0, 0.25) }
        assertEquals(-4.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)
    }

    @Test
    fun `首次校准最坏情况也在一秒半内完成`() {
        val controller = LoudnessGainController()
        // 首听 -4dB 到衰减上限 -12dB：8dB 差，8dB/s → 1.0 秒
        repeat(6) { controller.update(-2.0, -1.0, 0.25) }
        assertEquals(-12.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)
    }

    @Test
    fun `校准后降为每秒一 dB 慢速跟踪`() {
        val controller = LoudnessGainController()
        controller.snapTo(-10.0, -1.0)
        assertEquals(-6.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)

        // 台内漂移到 -3（目标 -12）：0.25 秒最多走 0.25dB
        controller.update(-3.0, -1.0, 0.25)
        assertEquals(-6.25, controller.currentGainDb, 0.001)

        controller.update(-3.0, -1.0, 1.0)
        assertEquals(-7.25, controller.currentGainDb, 0.001)
    }

    @Test
    fun `校准状态在重置后清除`() {
        val controller = LoudnessGainController()
        controller.snapTo(-8.0)
        assertTrue(controller.isCalibrated)
        controller.reset()
        assertFalse(controller.isCalibrated)
    }

    @Test
    fun `切台时直接到位不渐变`() {
        val controller = LoudnessGainController()
        controller.update(-10.0, -1.0, 1.0)
        assertTrue(abs(controller.currentGainDb - (-4.0)) > 0.4)

        controller.snapTo(-13.0, -4.0)
        assertEquals(-3.0, controller.currentGainDb, 0.001)
    }

    @Test
    fun `reset 回到首听默认值`() {
        val controller = LoudnessGainController()
        controller.snapTo(-8.0)
        controller.reset()
        assertEquals(LoudnessGainController.INITIAL_GAIN_DB, controller.currentGainDb, 0.001)
    }

    @Test
    fun `切台可用上一台增益起步`() {
        val controller = LoudnessGainController()
        // 上一台实际生效 -9dB：新台从 -9 起步，而不是固定 -4
        controller.reset(-9.0)
        assertEquals(-9.0, controller.currentGainDb, 0.001)
        assertFalse(controller.isCalibrated)
        // 起步值同样受 [-12, +6] 约束
        controller.reset(-30.0)
        assertEquals(-12.0, controller.currentGainDb, 0.001)
        controller.reset(20.0)
        assertEquals(6.0, controller.currentGainDb, 0.001)
    }

    @Test
    fun `无有效测量时增益保持不动`() {
        val controller = LoudnessGainController()
        val before = controller.currentGainDb
        controller.update(null, null, 10.0)
        // 若照 0dB 的 targetGainDb 收敛，开台瞬间会先变响；必须原地不动
        assertEquals(before, controller.currentGainDb, 0.001)
        controller.update(Float.NaN.toDouble(), null, 10.0)
        assertEquals(before, controller.currentGainDb, 0.001)
    }

    @Test
    fun `增益系数换算正确`() {
        // 0dB → 1.0，-6.02dB → 0.5，-12dB → 0.251，-4dB → 0.631
        assertEquals(1.0f, LoudnessGainController.dBToFactor(0.0), 0.001f)
        assertEquals(0.5f, LoudnessGainController.dBToFactor(-6.0206), 0.001f)
        assertEquals(0.251f, LoudnessGainController.dBToFactor(-12.0), 0.002f)
        assertEquals(0.631f, LoudnessGainController.dBToFactor(-4.0), 0.002f)
        // +6dB 允许放大到约 2 倍，但不允许更多
        assertEquals(1.995f, LoudnessGainController.dBToFactor(6.0), 0.01f)
        assertEquals(1.995f, LoudnessGainController.dBToFactor(20.0), 0.01f)
    }

    // ---- 未测电台的起步增益：只继承衰减，不继承提升 ----

    @Test
    fun `首播没有上一台时用保守默认值`() {
        assertEquals(-4.0, LoudnessGainController.startGainForNewStation(Double.NaN), 0.001)
        assertEquals(-4.0, LoudnessGainController.startGainForNewStation(Double.POSITIVE_INFINITY), 0.001)
    }

    @Test
    fun `衰减量会被继承`() {
        // 上一台压了 9dB，切到未测台就从 -9dB 起步（宁可先偏轻，也不先偏响）
        assertEquals(-9.0, LoudnessGainController.startGainForNewStation(-9.0), 0.001)
        assertEquals(-12.0, LoudnessGainController.startGainForNewStation(-20.0), 0.001)
    }

    @Test
    fun `提升量不被继承`() {
        // 上一台是 +3.9dB 的轻台，切到偏响的台若照带 +3.9dB 会先过响再压回来；
        // 上限取 0dB，即"不增不减"起步，剩下的交给一秒校准
        assertEquals(0.0, LoudnessGainController.startGainForNewStation(3.92), 0.001)
        assertEquals(0.0, LoudnessGainController.startGainForNewStation(6.0), 0.001)
        assertEquals(0.0, LoudnessGainController.startGainForNewStation(0.0), 0.001)
    }
}

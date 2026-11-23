package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [LoudnessGainController] 的决策逻辑校验。
 *
 * 覆盖方案 B' v2 的硬约束：只衰减不提升、死区 ±1.5LU、最大衰减 12dB、
 * 首次校准快速到位（8dB/s）、校准后慢速跟踪（1dB/s）、切台直接到位。
 */
class LoudnessGainControllerTest {

    @Test
    fun `比目标更响的电台按差值衰减`() {
        val controller = LoudnessGainController()
        // 目标 -16，实测 -10 → 需要 -6dB
        assertEquals(-6.0, controller.targetGainDb(-10.0), 0.001)
    }

    @Test
    fun `比目标更轻的电台不提升`() {
        val controller = LoudnessGainController()
        // 实测 -22，比目标轻 6LU；只衰减策略下应保持 0dB
        assertEquals(0.0, controller.targetGainDb(-22.0), 0.001)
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
        repeat(4) { controller.update(-12.0, 0.25) }
        assertEquals(-4.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)
    }

    @Test
    fun `首次校准最坏情况也在一点五秒内完成`() {
        val controller = LoudnessGainController()
        // 首听 -4dB 到衰减上限 -12dB：8dB 差，8dB/s → 1.0 秒
        repeat(6) { controller.update(-2.0, 0.25) }
        assertEquals(-12.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)
    }

    @Test
    fun `校准后降为每秒一 dB 慢速跟踪`() {
        val controller = LoudnessGainController()
        controller.snapTo(-10.0)
        assertEquals(-6.0, controller.currentGainDb, 0.001)
        assertTrue(controller.isCalibrated)

        // 台内漂移到 -3（目标 -12）：0.25 秒最多走 0.25dB
        controller.update(-3.0, 0.25)
        assertEquals(-6.25, controller.currentGainDb, 0.001)

        controller.update(-3.0, 1.0)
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
        controller.update(-10.0, 1.0)
        assertTrue(abs(controller.currentGainDb - (-4.0)) > 0.4)

        controller.snapTo(-13.0)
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
        // 起步值同样受 [-12, 0] 约束
        controller.reset(-30.0)
        assertEquals(-12.0, controller.currentGainDb, 0.001)
        controller.reset(3.0)
        assertEquals(0.0, controller.currentGainDb, 0.001)
    }

    @Test
    fun `微调叠加在实测增益上并整体限幅`() {
        // 基准 -6，微调 -3 → -9
        assertEquals(-9.0, LoudnessGainController.effectiveGainDb(-6.0, -3.0), 0.001)
        // 基准 -6，微调 +6 → 0（可以抵消衰减，但不能超过 0dB）
        assertEquals(0.0, LoudnessGainController.effectiveGainDb(-6.0, 6.0), 0.001)
        // 基准 0（电台本来就比目标轻），微调 +4 → 仍是 0：绝不放大
        assertEquals(0.0, LoudnessGainController.effectiveGainDb(0.0, 4.0), 0.001)
        // 基准 -11，微调 -3 → 撞 -12 下限
        assertEquals(-12.0, LoudnessGainController.effectiveGainDb(-11.0, -3.0), 0.001)
        // 微调本身先限幅到 ±6，再叠加
        assertEquals(-12.0, LoudnessGainController.effectiveGainDb(-6.0, -30.0), 0.001)
        // 非法微调按 0 处理
        assertEquals(-6.0, LoudnessGainController.effectiveGainDb(-6.0, Double.NaN), 0.001)
    }

    @Test
    fun `无有效测量时增益保持不动`() {
        val controller = LoudnessGainController()
        val before = controller.currentGainDb
        controller.update(null, 10.0)
        // 若照 to 0dB 的 targetGainDb 收敛，开台瞬间会先变响；必须原地不动
        assertEquals(before, controller.currentGainDb, 0.001)
        controller.update(Float.NaN.toDouble(), 10.0)
        assertEquals(before, controller.currentGainDb, 0.001)
    }

    @Test
    fun `增益系数换算正确`() {
        // 0dB → 1.0，-6.02dB → 0.5，-12dB → 0.251，-4dB → 0.631
        assertEquals(1.0f, LoudnessGainController.dBToFactor(0.0), 0.001f)
        assertEquals(0.5f, LoudnessGainController.dBToFactor(-6.0206), 0.001f)
        assertEquals(0.251f, LoudnessGainController.dBToFactor(-12.0), 0.002f)
        assertEquals(0.631f, LoudnessGainController.dBToFactor(-4.0), 0.002f)
        // 不允许超过 1.0
        assertEquals(1.0f, LoudnessGainController.dBToFactor(6.0), 0.001f)
    }
}

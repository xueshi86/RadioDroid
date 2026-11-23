package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [LoudnessGainController] 的决策逻辑校验。
 *
 * 覆盖方案 B' v2 的硬约束：只衰减不提升、死区 ±1.5LU、最大衰减 12dB、
 * 收敛限速 1dB/s、切台直接到位。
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
    fun `收敛受每秒一 dB 限制`() {
        val controller = LoudnessGainController()
        // 首听 -4dB，目标 -12dB：0.5 秒最多走 0.5dB
        controller.update(-4.0, 0.5)
        assertEquals(-4.5, controller.currentGainDb, 0.001)

        // 再 1 秒，继续走 1dB
        controller.update(-4.0, 1.0)
        assertEquals(-5.5, controller.currentGainDb, 0.001)
    }

    @Test
    fun `足够时间后收敛到目标`() {
        val controller = LoudnessGainController()
        repeat(30) {
            controller.update(-10.0, 1.0)
        }
        assertEquals(-6.0, controller.currentGainDb, 0.001)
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
    fun `增益系数换算正确`() {
        // 0dB → 1.0，-6.02dB → 0.5，-12dB → 0.251，-4dB → 0.631
        assertEquals(1.0f, LoudnessGainController.dBToFactor(0.0), 0.001f)
        assertEquals(0.5f, LoudnessGainController.dBToFactor(-6.0206), 0.001f)
        assertEquals(0.251f, LoudnessGainController.dBToFactor(-12.0), 0.002f)
        assertEquals(0.631f, LoudnessGainController.dBToFactor(-4.0), 0.002f)
        // 不允许超过 1.0
        assertEquals(1.0f, LoudnessGainController.dBToFactor(6.0), 0.001f)
    }

    @Test
    fun `静音电台不会触发增益变化`() {
        val controller = LoudnessGainController()
        val before = controller.currentGainDb
        controller.update(null, 10.0)
        // 无测量时目标 0dB，会按限速向上走，但不会超过 0
        assertTrue(controller.currentGainDb <= 0.0)
        assertTrue(controller.currentGainDb >= before)
    }
}

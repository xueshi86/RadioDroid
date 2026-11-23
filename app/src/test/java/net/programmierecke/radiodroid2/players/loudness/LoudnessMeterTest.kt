package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * [LoudnessMeter] 的数值校验。
 *
 * 期望值由 pyloudnorm 0.2.0（BS.1770-4 参考实现，K-weighting + 双门限）离线算出，
 * 生成脚本见 `tools/loudness_reference.py`。信号全部用正弦/静音等确定性波形，
 * 保证 Java 侧能用 [sin] 精确复现同一条曲线。
 */
class LoudnessMeterTest {

    private fun sine(freq: Double, amp: Double, rate: Int, seconds: Double, channels: Int): FloatArray {
        val frames = (rate * seconds).toInt()
        val out = FloatArray(frames * channels)
        for (frame in 0 until frames) {
            val value = (amp * sin(2.0 * PI * freq * frame / rate)).toFloat()
            for (channel in 0 until channels) {
                out[frame * channels + channel] = value
            }
        }
        return out
    }

    private fun mixed(rate: Int, seconds: Double): FloatArray {
        val frames = (rate * seconds).toInt()
        val out = FloatArray(frames * 2)
        for (frame in 0 until frames) {
            val t = frame.toDouble() / rate
            val value = (0.05 * sin(2.0 * PI * 100.0 * t)
                    + 0.05 * sin(2.0 * PI * 1000.0 * t)
                    + 0.05 * sin(2.0 * PI * 10000.0 * t)).toFloat()
            out[frame * 2] = value
            out[frame * 2 + 1] = value
        }
        return out
    }

    /** 模拟真实音频回调：按固定帧数分块喂入，顺带验证跨块累积。 */
    private fun feedAll(meter: LoudnessMeter, pcm: FloatArray, channels: Int, chunkFrames: Int = 1024) {
        val chunkSamples = chunkFrames * channels
        var offset = 0
        while (offset < pcm.size) {
            val size = minOf(chunkSamples, pcm.size - offset)
            meter.process(pcm, offset, size)
            offset += size
        }
    }

    private fun assertLufs(expected: Double, actual: Float?, tolerance: Double, label: String) {
        assertNotNull("$label: 读数不应为空", actual)
        val value = actual?.toDouble() ?: return
        assertEquals("$label: 期望 $expected LUFS，实际 $value LUFS", expected, value, tolerance)
    }

    @Test
    fun `立体声 1kHz 正弦与参考实现一致`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(1000.0, 0.1, 48000, 5.0, 2), 2)
        assertLufs(-20.0347, meter.getIntegratedLufs(), 0.1, "stereo 1kHz")
    }

    @Test
    fun `单声道 1kHz 正弦比立体声低 3LU`() {
        val meter = LoudnessMeter(48000, 1)
        feedAll(meter, sine(1000.0, 0.1, 48000, 5.0, 1), 1)
        assertLufs(-23.0450, meter.getIntegratedLufs(), 0.1, "mono 1kHz")
    }

    @Test
    fun `低频被 K 加权高通衰减`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(100.0, 0.1, 48000, 5.0, 2), 2)
        assertLufs(-21.8630, meter.getIntegratedLufs(), 0.1, "stereo 100Hz")
    }

    @Test
    fun `高频被 K 加权高架提升`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(10000.0, 0.1, 48000, 5.0, 2), 2)
        assertLufs(-16.6922, meter.getIntegratedLufs(), 0.1, "stereo 10kHz")
    }

    @Test
    fun `44_1kHz 与 48kHz 读数一致`() {
        val meter = LoudnessMeter(44100, 2)
        feedAll(meter, sine(1000.0, 0.1, 44100, 5.0, 2), 2)
        assertLufs(-20.0354, meter.getIntegratedLufs(), 0.1, "stereo 1kHz @44.1k")
    }

    @Test
    fun `多频混合信号与参考一致`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, mixed(48000, 5.0), 2)
        assertLufs(-20.2400, meter.getIntegratedLufs(), 0.1, "mixed")
    }

    @Test
    fun `静音不产生读数`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, FloatArray(48000 * 5 * 2), 2)
        assertNull("静音不应有积分读数", meter.getIntegratedLufs())
        assertTrue("静音时短时不应是有限值", meter.getShortTermLufs()?.isFinite() != true)
    }

    @Test
    fun `静音段不拉低积分响度`() {
        // 3s 幅度 0.1 + 3s 幅度 0.01：相对门限应把轻段基本剔除，读数贴近响段
        val loud = sine(1000.0, 0.1, 48000, 3.0, 2)
        val quiet = sine(1000.0, 0.01, 48000, 3.0, 2)
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, loud + quiet, 2)
        assertLufs(-20.2552, meter.getIntegratedLufs(), 0.15, "stepped")
    }

    @Test
    fun `短时读数在 3s 内收敛到积分值`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(1000.0, 0.1, 48000, 5.0, 2), 2)
        assertLufs(-20.0347, meter.getShortTermLufs(), 0.1, "short-term")
    }

    @Test
    fun `不足一个 400ms 块时没有读数`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(1000.0, 0.1, 48000, 0.3, 2), 2)
        assertNull("0.3s 不足以结算一个积分块", meter.getIntegratedLufs())
        assertNull("0.3s 不足以结算一个短时块", meter.getShortTermLufs())
    }

    @Test
    fun `reset 后重新开始测量`() {
        val meter = LoudnessMeter(48000, 2)
        feedAll(meter, sine(1000.0, 0.1, 48000, 3.0, 2), 2)
        assertNotNull(meter.getIntegratedLufs())

        meter.reset()
        assertNull(meter.getIntegratedLufs())
        assertNull(meter.getShortTermLufs())
        assertEquals(0f, meter.getMeasuredSeconds(), 0.001f)

        feedAll(meter, sine(1000.0, 0.1, 48000, 3.0, 2), 2)
        assertLufs(-20.0347, meter.getIntegratedLufs(), 0.1, "reset 后重测")
    }

    @Test
    fun `静音开头不影响后续积分`() {
        // 1s 静音 + 4s 1kHz。参考值由同一段信号离线算出（含滑窗跨边界的过渡块），
        // 关键在于静音块被绝对门限剔除，读数不会被拉低到 -23 量级
        val meter = LoudnessMeter(48000, 2)
        val pcm = FloatArray(48000 * 2) + sine(1000.0, 0.1, 48000, 4.0, 2)
        feedAll(meter, pcm, 2)
        assertLufs(-20.2007, meter.getIntegratedLufs(), 0.1, "静音前缀 + 1kHz")
    }
}

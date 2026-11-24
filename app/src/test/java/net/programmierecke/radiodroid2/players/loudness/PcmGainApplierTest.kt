package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PcmGainApplier] 的纯运算测试。
 *
 * 重点覆盖"增益 >1 时 16bit 溢出"这条：漏掉夹取会在走 16bit 通路的机型上
 * 输出一声巨响（30000×1.5=45000 溢出成负数）。
 */
class PcmGainApplierTest {

    /** 小端 16bit 编码辅助。 */
    private fun encode16(values: IntArray): ByteArray {
        val bytes = ByteArray(values.size * 2)
        values.forEachIndexed { index, value ->
            bytes[index * 2] = (value and 0xFF).toByte()
            bytes[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun decode16(bytes: ByteArray): IntArray {
        val result = IntArray(bytes.size / 2)
        for (i in result.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt() shl 8
            result[i] = (hi or lo).toShort().toInt()
        }
        return result
    }

    @Test
    fun `增益大于1时正峰被夹在32767而不是溢出为负`() {
        val values = intArrayOf(30000)
        val bytes = encode16(values)
        val samples = FloatArray(1)
        val count = PcmGainApplier.decode16Bit(bytes, bytes.size, samples)
        assertEquals(1, count)

        PcmGainApplier.applyGain16Bit(bytes, samples, count, 1f, 1.5f, 1f)

        val out = decode16(bytes)[0]
        assertEquals(32767, out)
        assertTrue("溢出会变成负数，绝不能出现", out > 0)
    }

    @Test
    fun `增益大于1时负峰被夹在负32768而不是溢出为正`() {
        val bytes = encode16(intArrayOf(-30000))
        val samples = FloatArray(1)
        val count = PcmGainApplier.decode16Bit(bytes, bytes.size, samples)

        PcmGainApplier.applyGain16Bit(bytes, samples, count, 1f, 1.5f, 1f)

        assertEquals(-32768, decode16(bytes)[0])
    }

    @Test
    fun `衰减后数值等比例下降`() {
        val bytes = encode16(intArrayOf(16384, -16384))
        val samples = FloatArray(2)
        val count = PcmGainApplier.decode16Bit(bytes, bytes.size, samples)

        PcmGainApplier.applyGain16Bit(bytes, samples, count, 1f, 0.5f, 1f)

        val out = decode16(bytes)
        assertEquals(8192, out[0])
        assertEquals(-8192, out[1])
    }

    @Test
    fun `逐样本平滑最终逼近目标增益`() {
        val bytes = encode16(intArrayOf(16384, 16384, 16384, 16384))
        val samples = FloatArray(4)
        val count = PcmGainApplier.decode16Bit(bytes, bytes.size, samples)

        val finalGain = PcmGainApplier.applyGain16Bit(bytes, samples, count, 0.5f, 0.5f, 1f)

        // 1 → 0.75 → 0.625 → 0.5625 → 0.53125
        assertEquals(0.53125f, finalGain, 1e-6f)
        val out = decode16(bytes)
        assertEquals(12288, out[0]) // 16384 × 0.75
        assertEquals(10240, out[1]) // 16384 × 0.625
    }

    @Test
    fun `单位增益时输出与输入一致`() {
        val values = intArrayOf(1234, -5678, 32767, -32768)
        val bytes = encode16(values)
        val samples = FloatArray(values.size)
        val count = PcmGainApplier.decode16Bit(bytes, bytes.size, samples)

        PcmGainApplier.applyGain16Bit(bytes, samples, count, 1f, 1f, 1f)

        val out = decode16(bytes)
        values.forEachIndexed { index, expected ->
            assertTrue(
                "单位增益应近似恒等，实际 ${out[index]} vs $expected",
                kotlin.math.abs(out[index] - expected) <= 1
            )
        }
    }

    @Test
    fun `float路径按增益缩放且位精确`() {
        val bytes = ByteArray(4)
        val bits = 0.5f.toRawBits()
        bytes[0] = (bits and 0xFF).toByte()
        bytes[1] = ((bits shr 8) and 0xFF).toByte()
        bytes[2] = ((bits shr 16) and 0xFF).toByte()
        bytes[3] = ((bits shr 24) and 0xFF).toByte()

        val samples = FloatArray(1)
        val count = PcmGainApplier.decodeFloat(bytes, bytes.size, samples)
        assertEquals(0.5f, samples[0], 0f)

        PcmGainApplier.applyGainFloat(bytes, samples, count, 1f, 0.5f, 1f)

        val outSamples = FloatArray(1)
        PcmGainApplier.decodeFloat(bytes, bytes.size, outSamples)
        assertEquals(0.25f, outSamples[0], 0f)
    }

    @Test
    fun `样本数不足一帧时不处理`() {
        val bytes = byteArrayOf(0x01)
        val samples = FloatArray(1)
        assertEquals(0, PcmGainApplier.decode16Bit(bytes, bytes.size, samples))
        assertEquals(0, PcmGainApplier.decodeFloat(bytes, bytes.size, samples))
    }
}

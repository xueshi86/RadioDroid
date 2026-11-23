package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LoudnessSessionCache] 的边界校验。
 *
 * 这份缓存是「不持久化」方案的测量记忆，重点验证：测量门限、换流后失效、条数上限。
 */
class LoudnessSessionCacheTest {

    @Test
    fun `测量时长不足时忽略`() {
        val cache = LoudnessSessionCache()
        assertFalse(cache.putLufs("uuid-1", "http://a", -12f, 5f))
        assertNull(cache.lufs("uuid-1", "http://a"))
        assertTrue(cache.putLufs("uuid-1", "http://a", -12f, 10f))
        assertEquals(-12f, cache.lufs("uuid-1", "http://a")!!, 0.001f)
    }

    @Test
    fun `非法值不写入`() {
        val cache = LoudnessSessionCache()
        assertFalse(cache.putLufs("uuid-1", "http://a", Float.NaN, 30f))
        assertFalse(cache.putLufs("uuid-1", "http://a", 3f, 30f))
        assertFalse(cache.putLufs("uuid-1", "http://a", -80f, 30f))
        assertNull(cache.lufs("uuid-1", "http://a"))
    }

    @Test
    fun `uuid 为空不读不写`() {
        val cache = LoudnessSessionCache()
        assertFalse(cache.putLufs("", "http://a", -12f, 30f))
        assertFalse(cache.putLufs(null, "http://a", -12f, 30f))
        assertNull(cache.lufs(null, "http://a"))
    }

    @Test
    fun `同一 uuid 换流后旧测量不再命中`() {
        val cache = LoudnessSessionCache()
        cache.putLufs("uuid-1", "http://a", -12f, 30f)
        assertNull(cache.lufs("uuid-1", "http://b"))
        // 换回去仍然记得
        assertEquals(-12f, cache.lufs("uuid-1", "http://a")!!, 0.001f)
    }




    @Test
    fun `条数超过上限时淘汰最旧的`() {
        val cache = LoudnessSessionCache(maxEntries = 4)
        for (i in 1..4) {
            cache.putLufs("uuid-$i", "http://a", -10f - i, 30f)
        }
        assertEquals(4, cache.size())
        // 第 5 条触发淘汰到 4*4/5 = 3 条，再放入第 5 条
        cache.putLufs("uuid-5", "http://a", -20f, 30f)
        assertEquals(4, cache.size())
        assertNull(cache.lufs("uuid-1", "http://a"))
        assertEquals(-20f, cache.lufs("uuid-5", "http://a")!!, 0.001f)
    }

    @Test
    fun `清空后全部遗忘`() {
        val cache = LoudnessSessionCache()
        cache.putLufs("uuid-1", "http://a", -12f, 30f)
        cache.clear()
        assertNull(cache.lufs("uuid-1", "http://a"))
        assertEquals(0, cache.size())
    }
}

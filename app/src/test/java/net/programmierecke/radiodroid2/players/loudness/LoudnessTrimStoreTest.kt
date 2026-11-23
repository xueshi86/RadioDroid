package net.programmierecke.radiodroid2.players.loudness

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [LoudnessTrimStore] 的边界校验：限幅、清除、按台隔离、条数上限、变更回调。
 */
class LoudnessTrimStoreTest {

    @Test
    fun `限幅在正负六分贝`() {
        val store = LoudnessTrimStore()
        assertEquals(-6f, store.set("uuid-1", -30f), 0.001f)
        assertEquals(6f, store.set("uuid-1", 30f), 0.001f)
        assertEquals(1.5f, store.set("uuid-1", 1.5f), 0.001f)
        assertEquals(1.5f, store.get("uuid-1"), 0.001f)
    }

    @Test
    fun `设为零或非法值等于清除`() {
        val store = LoudnessTrimStore()
        store.set("uuid-1", -3f)
        store.set("uuid-1", 0f)
        assertEquals(0f, store.get("uuid-1"), 0.001f)
        store.set("uuid-1", -3f)
        store.set("uuid-1", Float.NaN)
        assertEquals(0f, store.get("uuid-1"), 0.001f)
    }

    @Test
    fun `uuid 为空不读不写`() {
        val store = LoudnessTrimStore()
        assertEquals(0f, store.set("", -3f), 0.001f)
        assertEquals(0f, store.set(null, -3f), 0.001f)
        assertEquals(0f, store.get(null), 0.001f)
        assertEquals(0, store.size())
    }

    @Test
    fun `按电台隔离`() {
        val store = LoudnessTrimStore()
        store.set("uuid-1", -3f)
        assertEquals(-3f, store.get("uuid-1"), 0.001f)
        assertEquals(0f, store.get("uuid-2"), 0.001f)
    }

    @Test
    fun `条数超过上限时淘汰最旧的`() {
        val store = LoudnessTrimStore()
        // 直接塞满上限：用不同 uuid 逐条写入
        for (i in 0 until LoudnessTrimStore.MAX_ENTRIES) {
            store.set("uuid-$i", -1f)
        }
        assertEquals(LoudnessTrimStore.MAX_ENTRIES, store.size())
        store.set("uuid-new", -2f)
        assertEquals(LoudnessTrimStore.MAX_ENTRIES * 4 / 5 + 1, store.size())
        assertEquals(0f, store.get("uuid-0"), 0.001f)
        assertEquals(-2f, store.get("uuid-new"), 0.001f)
    }

    @Test
    fun `值变化才触发回调`() {
        val store = LoudnessTrimStore()
        var calls = 0
        store.listener = Runnable { calls++ }

        store.set("uuid-1", -3f)
        assertEquals(1, calls)
        // 同值重复设置不回调，避免播放器重复下发增益
        store.set("uuid-1", -3f)
        assertEquals(1, calls)
        store.set("uuid-1", -4f)
        assertEquals(2, calls)
    }

    @Test
    fun `清空不触发回调且全部遗忘`() {
        val store = LoudnessTrimStore()
        var calls = 0
        store.listener = Runnable { calls++ }
        store.set("uuid-1", -3f)
        store.clear()
        assertEquals(0f, store.get("uuid-1"), 0.001f)
        assertEquals(1, calls)
    }
}

package net.programmierecke.radiodroid2.players.loudness

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LoudnessProfileStore] 的持久化边界校验。
 *
 * 覆盖与收听统计同类的边界：uuid 缺失、流地址变更（同一 uuid 换流）、
 * 旧格式/损坏值、过期、无上限增长、导入合并（旧备份不覆盖新测量）。
 */
class LoudnessProfileStoreTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_700_000_000_000L

    private fun prefs() = FakePreferences()

    @Test
    fun `写入后可读回`() {
        val store = LoudnessProfileStore(prefs())
        assertTrue(store.put("uuid-1", "http://a/stream", -18.5f, 30f, now))

        val profile = store.get("uuid-1", "http://a/stream", now)
        assertNotNull(profile)
        assertEquals(-18.5f, profile!!.lufs, 0.001f)
        assertEquals(30f, profile.measuredSeconds, 0.001f)
        assertEquals(now, profile.updatedAtMs)
    }

    @Test
    fun `uuid 为空时不读不写`() {
        val store = LoudnessProfileStore(prefs())
        assertTrue(!store.put(null, "http://a/stream", -18f, 30f, now))
        assertTrue(!store.put("", "http://a/stream", -18f, 30f, now))
        assertNull(store.get(null, "http://a/stream", now))
        assertNull(store.get("", "http://a/stream", now))
    }

    @Test
    fun `流地址变化后旧档案失效并清除`() {
        val p = prefs()
        val store = LoudnessProfileStore(p)
        store.put("uuid-1", "http://a/stream", -18f, 30f, now)

        // 同一 uuid 换流：旧测量属于另一路音频，不能套用
        assertNull(store.get("uuid-1", "http://b/stream", now))
        assertNull(p.getString("loudness_profile_uuid-1", null))
        assertEquals(0, store.size())
    }

    @Test
    fun `流地址相同则不受指纹影响`() {
        val store = LoudnessProfileStore(prefs())
        store.put("uuid-1", " http://a/stream ", -18f, 30f, now)
        assertNotNull(store.get("uuid-1", "http://a/stream", now))
    }

    @Test
    fun `旧三段格式按无效处理`() {
        val p = prefs()
        // 一期未发布时的格式没有流地址指纹，无法判断是否仍适用
        p.edit().putString("loudness_profile_uuid-1", "-18.0;30.0;$now").commit()
        val store = LoudnessProfileStore(p)
        assertNull(store.get("uuid-1", "http://a/stream", now))
        assertNull(p.getString("loudness_profile_uuid-1", null))
    }

    @Test
    fun `损坏的值不会导致崩溃`() {
        val p = prefs()
        p.edit().putString("loudness_profile_uuid-1", "not-a-profile").commit()
        val store = LoudnessProfileStore(p)
        assertNull(store.get("uuid-1", "http://a/stream", now))
        assertNull(p.getString("loudness_profile_uuid-1", null))
    }

    @Test
    fun `超过有效期后失效`() {
        val p = prefs()
        val store = LoudnessProfileStore(p)
        val measuredAt = now - LoudnessProfileStore.MAX_AGE_MS - day
        store.put("uuid-1", "http://a/stream", -18f, 30f, measuredAt)

        assertNull(store.get("uuid-1", "http://a/stream", now))
        assertNull(p.getString("loudness_profile_uuid-1", null))
    }

    @Test
    fun `有效期边界内仍有效`() {
        val store = LoudnessProfileStore(prefs())
        val measuredAt = now - LoudnessProfileStore.MAX_AGE_MS + day
        store.put("uuid-1", "http://a/stream", -18f, 30f, measuredAt)
        assertNotNull(store.get("uuid-1", "http://a/stream", now))
    }

    @Test
    fun `非法测量值被拒绝`() {
        val store = LoudnessProfileStore(prefs())
        assertTrue(!store.put("uuid-1", "http://a/stream", Float.NaN, 30f, now))
        assertTrue(!store.put("uuid-1", "http://a/stream", -18f, Float.NaN, now))
        assertTrue(!store.put("uuid-1", "http://a/stream", 3f, 30f, now))
        assertTrue(!store.put("uuid-1", "http://a/stream", -18f, 5f, now))
        assertEquals(0, store.size())
    }

    @Test
    fun `档案条数有上限且保留最新的`() {
        val store = LoudnessProfileStore(prefs())
        val total = LoudnessProfileStore.MAX_ENTRIES + 50
        for (i in 0 until total) {
            store.put("uuid-$i", "http://a/stream", -18f, 30f, now + i * 1000L)
        }

        assertTrue("档案条数应被限制在上限内，实际 ${store.size()}", store.size() <= LoudnessProfileStore.MAX_ENTRIES)
        // 最新写入的必须保留，最旧的应被淘汰
        assertNotNull(store.get("uuid-${total - 1}", "http://a/stream", now + total * 1000L))
        assertNull(store.get("uuid-0", "http://a/stream", now + total * 1000L))
    }

    @Test
    fun `导入合并保留较新的测量值`() {
        val p = prefs()
        val store = LoudnessProfileStore(p)
        store.put("uuid-1", "http://a/stream", -18f, 30f, now)

        // 旧备份：不该覆盖本机较新的测量
        val older = mapOf("loudness_profile_uuid-1" to "-22.0;40.0;${now - day};${LoudnessProfileStore.fingerprintOf("http://a/stream")}")
        assertEquals(0, store.mergeImported(older, now))
        assertEquals(-18f, store.get("uuid-1", "http://a/stream", now)!!.lufs, 0.001f)

        // 较新备份：应覆盖
        val newer = mapOf("loudness_profile_uuid-1" to "-14.0;50.0;${now + day};${LoudnessProfileStore.fingerprintOf("http://a/stream")}")
        assertEquals(1, store.mergeImported(newer, now))
        assertEquals(-14f, store.get("uuid-1", "http://a/stream", now)!!.lufs, 0.001f)
    }

    @Test
    fun `导入时跳过非法、过期与非档案键`() {
        val store = LoudnessProfileStore(prefs())
        val fp = LoudnessProfileStore.fingerprintOf("http://a/stream")
        val imported = mapOf(
            "loudness_profile_bad" to "garbage",
            "loudness_profile_old" to "-18.0;30.0;${now - LoudnessProfileStore.MAX_AGE_MS - day};$fp",
            "some_other_setting" to "-18.0;30.0;$now;$fp",
            "loudness_profile_ok" to "-16.0;30.0;$now;$fp",
        )

        assertEquals(1, store.mergeImported(imported, now))
        assertEquals(1, store.size())
        assertNotNull(store.get("ok", "http://a/stream", now))
    }
}

/** 内存版 SharedPreferences：本类只依赖 getString/contains/all/edit。 */
private class FakePreferences : SharedPreferences {
    private val values = HashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(values)

    override fun getString(key: String?, defValue: String?): String? =
        values[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        values[key] as? MutableSet<String> ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor(values)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

private class FakeEditor(private val values: HashMap<String, Any?>) : SharedPreferences.Editor {
    private val pending = LinkedHashMap<String, Any?>()
    private val removals = HashSet<String>()
    private var clearRequested = false

    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { pending[key!!] = value }

    override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { pending[key!!] = values }

    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { pending[key!!] = value }

    override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { pending[key!!] = value }

    override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { pending[key!!] = value }

    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { pending[key!!] = value }

    override fun remove(key: String?): SharedPreferences.Editor = apply { removals.add(key!!) }

    override fun clear(): SharedPreferences.Editor = apply { clearRequested = true }

    override fun commit(): Boolean {
        if (clearRequested) values.clear()
        removals.forEach { values.remove(it) }
        values.putAll(pending)
        return true
    }

    override fun apply() = Unit.also { commit() }
}

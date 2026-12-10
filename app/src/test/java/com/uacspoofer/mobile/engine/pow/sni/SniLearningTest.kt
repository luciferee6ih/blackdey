package com.uacspoofer.mobile.engine.pow.sni

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SniLearningTest {

    @Test
    fun tracksPerNetworkCountsAndGlobalPrior() {
        var now = 1_700_000_000_000L
        val prefs = FakeSharedPreferences()
        val learning = SniLearning(prefs = prefs, clockMs = { now })

        learning.recordSuccess("wifi_home", "chatgpt.com")
        learning.recordSuccess("wifi_home", "chatgpt.com")
        learning.recordFailure("wifi_home", "discord.com")
        learning.recordSuccess("cell_mci", "claude.ai")
        learning.recordSuccess("cell_mci", "claude.ai")
        learning.recordSuccess("cell_mci", "claude.ai")

        val homeStats = learning.statsForNetwork("wifi_home", nowMs = now).associateBy { it.sni }
        assertEquals(2.0, homeStats.getValue("chatgpt.com").successes, 1e-9)
        assertEquals(1.0, homeStats.getValue("discord.com").failures, 1e-9)
        assertEquals(false, homeStats.containsKey("claude.ai"))

        val globalForHome = learning.globalStats(excludeNetKey = "wifi_home", nowMs = now).associateBy { it.sni }
        assertEquals(3.0, globalForHome.getValue("claude.ai").successes, 1e-9)
        assertEquals(false, globalForHome.containsKey("chatgpt.com"))
    }

    @Test
    fun appliesThreeDayHalfLifeDecayAcrossUpdatesAndPersistence() {
        var now = 1_700_000_000_000L
        val prefs = FakeSharedPreferences()
        val first = SniLearning(prefs = prefs, clockMs = { now })

        repeat(4) { first.recordSuccess("net_1", "chatgpt.com") }
        now += SniLearning.HALF_LIFE_MS // 3 days later: 4.0 decays to 2.0
        first.recordFailure("net_1", "chatgpt.com") // 2.0 successes, 1.0 failure

        // Reload from SharedPreferences JSON in a fresh instance
        val reloaded = SniLearning(prefs = prefs, clockMs = { now })
        val stats = reloaded.statsForNetwork("net_1", nowMs = now).single()
        assertEquals("chatgpt.com", stats.sni)
        assertEquals(2.0, stats.successes, 1e-9)
        assertEquals(1.0, stats.failures, 1e-9)

        // Advance another 3 days on read
        val later = now + SniLearning.HALF_LIFE_MS
        val decayedLater = reloaded.statsForNetwork("net_1", nowMs = later).single()
        assertEquals(1.0, decayedLater.successes, 1e-9)
        assertEquals(0.5, decayedLater.failures, 1e-9)
    }

    @Test
    fun capsEntriesAtTwoHundredEvictingOldest() {
        var now = 1_700_000_000_000L
        val prefs = FakeSharedPreferences()
        val learning = SniLearning(prefs = prefs, clockMs = { now })

        for (i in 0 until 250) {
            now += 1_000L
            learning.recordSuccess("net_${i % 10}", "host$i.example.com")
        }

        assertEquals(SniLearning.MAX_ENTRIES, learning.entryCount())

        val reloaded = SniLearning(prefs = prefs, clockMs = { now })
        assertEquals(SniLearning.MAX_ENTRIES, reloaded.entryCount())

        val allRemaining = (0 until 10).flatMap { n ->
            reloaded.statsForNetwork("net_$n", nowMs = now).map { it.sni }
        }.toSet()
        // Oldest 50 (host0..host49) evicted; newest 200 (host50..host249) retained.
        assertEquals(false, "host0.example.com" in allRemaining)
        assertEquals(false, "host49.example.com" in allRemaining)
        assertTrue("host50.example.com" in allRemaining)
        assertTrue("host249.example.com" in allRemaining)
    }

    @Test
    fun recoversGracefullyFromCorruptPersistedJson() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("learning_json", "{not valid json!!!").apply()
        val learning = SniLearning(prefs = prefs, clockMs = { 1_700_000_000_000L })

        assertEquals(0, learning.entryCount())
        learning.recordSuccess("net_1", "chatgpt.com")
        assertEquals(1, learning.entryCount())
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}

package com.uacspoofer.mobile.simorgh.auto

import com.uacspoofer.mobile.engine.EngineMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SmartAutoTest {
    private val a = EngineMode.XRAY_CF
    private val b = EngineMode.LANTERN
    private val c = EngineMode.DNSTT
    private val d = EngineMode.SNOWFLAKE

    @Test fun untriedEnginesKeepTheirSlot() {
        val stats = mapOf(b to EngineStats(ok = 5), c to EngineStats(fail = 5))
        assertEquals(listOf(a, b, c), SmartAutoOrder.learned(listOf(a, b, c), stats))
        // c is worse than b but holds a later slot: unchanged. Swap them in the user order: learned.
        assertEquals(listOf(a, b, c), SmartAutoOrder.learned(listOf(a, c, b), stats))
    }

    @Test fun lowLatencyBreaksEqualSuccess() {
        val stats = mapOf(a to EngineStats(5, 0, 2_800), b to EngineStats(5, 0, 200))
        assertEquals(listOf(b, a), SmartAutoOrder.learned(listOf(a, b), stats))
    }

    @Test fun planUsesLearnedOrderOnlyWhenOn() {
        val stats = mapOf(a to EngineStats(fail = 4), b to EngineStats(ok = 4))
        val off = AutoEngineSettings(order = listOf(a, b), included = setOf(a, b), stats = stats)
        assertEquals(listOf(a, b), off.plan(null))
        assertEquals(listOf(b, a), off.copy(learnOrder = true).plan(null))
        // The network's remembered engine still goes first.
        val mem = off.copy(learnOrder = true, memory = mapOf("wifi:home" to a))
        assertEquals(listOf(a, b), mem.plan("wifi:home"))
    }

    @Test fun statsRoundTripAndSkipUnknown() {
        val stats = mapOf(a to EngineStats(3, 1, 420), c to EngineStats(0, 2, null))
        val raw = SmartAutoOrder.encode(stats)
        assertEquals(stats, SmartAutoOrder.decode(raw))
        assertEquals(mapOf(a to EngineStats(3, 1, 420)), SmartAutoOrder.decode("$raw;gone:1:1:1;bad"))
        assertTrue(SmartAutoOrder.decode(null).isEmpty())
    }

    @Test fun countsFadeAndLatencySmooths() {
        var s = EngineStats()
        repeat(EngineStats.MAX_COUNT + 1) { s = s.record(true, 1_000) }
        assertTrue(s.attempts <= EngineStats.MAX_COUNT)
        val t = EngineStats(1, 0, 1_000).record(true, 0)
        assertEquals(700L, t.latencyMs)
        assertEquals(1_000L, EngineStats(1, 0, 1_000).record(false, 50).latencyMs)
    }

    @Test fun optInEnginesAreOffByDefault() {
        val defaults = AutoEngineSettings()
        assertTrue(AutoEngineSettings.OPT_IN.none { it in defaults.included })
        assertEquals(8, AutoEngineSettings.OPT_IN.size)
    }

    @Test fun raceReturnsFirstPassAndCancelsRest() = runTest {
        val started = AtomicInteger()
        val race = SmartAutoRace({ mode ->
            started.incrementAndGet()
            when (mode) {
                b -> { delay(100); RaceWin(b, 100, "DE") }
                c -> { delay(10); null }
                else -> { delay(10_000); RaceWin(mode, 1, "NL") }
            }
        }, concurrency = 3)
        assertEquals(b, race.race(listOf(a, b, c))?.mode)
        assertEquals(3, started.get())
    }

    @Test fun raceBoundsConcurrencyAndGroups() = runTest {
        val running = AtomicInteger()
        var peak = 0
        val tor = mutableListOf<EngineMode>()
        val race = SmartAutoRace({ mode ->
            val now = running.incrementAndGet()
            peak = maxOf(peak, now)
            if (mode == d || mode == EngineMode.DIRECT_TOR) synchronized(tor) { tor += mode }
            delay(50)
            running.decrementAndGet()
            null
        }, concurrency = 2, group = ChainEngineProber::group)
        assertNull(race.race(listOf(d, EngineMode.DIRECT_TOR, b, c)))
        assertTrue(peak <= 2)
        assertEquals(2, tor.size)
    }

    @Test fun torEnginesShareAGroup() {
        assertEquals(ChainEngineProber.group(d), ChainEngineProber.group(EngineMode.DIRECT_TOR))
        assertFalse(ChainEngineProber.group(b) == ChainEngineProber.group(EngineMode.DONATED_QUIC))
    }
}

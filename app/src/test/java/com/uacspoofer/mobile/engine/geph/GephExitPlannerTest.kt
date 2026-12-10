package com.uacspoofer.mobile.engine.geph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GephExitPlannerTest {

    private val t0 = 1_700_000_000_000L

    private fun sampleExits(): List<GephExit> = listOf(
        GephExit("k1", "DE", "Frankfurt", 0.2, "core", setOf("Free", "Plus")),
        GephExit("k2", "NL", "Amsterdam", 0.3, "core", setOf("Free", "Plus")),
        GephExit("k3", "CH", "Zurich", 0.1, "core", setOf("Plus")),
    )

    @Test
    fun memoryPicksFastestHealthyExitPerNetwork() {
        var mem = emptyMap<String, Map<String, GephNetworkExitEntry>>()
        mem = GephExitMemory.record(mem, "wifi:home", "DE", "Frankfurt", ok = true, ms = 180L, nowMs = t0)
        mem = GephExitMemory.record(mem, "wifi:home", "NL", "Amsterdam", ok = true, ms = 95L, nowMs = t0 + 1_000L)
        mem = GephExitMemory.record(mem, "cell:mci", "DE", "Frankfurt", ok = true, ms = 110L, nowMs = t0 + 2_000L)

        val wifiBest = GephExitMemory.fastestForNetwork(mem, "wifi:home", allowed = null, nowMs = t0 + 5_000L)
        val cellBest = GephExitMemory.fastestForNetwork(mem, "cell:mci", allowed = null, nowMs = t0 + 5_000L)

        assertEquals("NL", wifiBest?.country)
        assertEquals(95L, wifiBest?.ms)
        assertEquals("DE", cellBest?.country)
    }

    @Test
    fun memoryExpiresAfter12HourTtl() {
        val mem = GephExitMemory.record(emptyMap(), "wifi:home", "NL", ok = true, ms = 90L, nowMs = t0)
        val ttl = GephExitPlanner.EXIT_MEMORY_TTL_MS
        assertEquals(12L * 3600L * 1000L, ttl)

        assertNotNull(GephExitMemory.fastestForNetwork(mem, "wifi:home", null, nowMs = t0 + ttl))
        assertNull(GephExitMemory.fastestForNetwork(mem, "wifi:home", null, nowMs = t0 + ttl + 1L))
    }

    @Test
    fun failureInvalidatesCountryOnlyOnThatNetwork() {
        var mem = emptyMap<String, Map<String, GephNetworkExitEntry>>()
        mem = GephExitMemory.record(mem, "wifi:home", "NL", ok = true, ms = 80L, nowMs = t0)
        mem = GephExitMemory.record(mem, "wifi:home", "DE", ok = true, ms = 140L, nowMs = t0)
        mem = GephExitMemory.record(mem, "cell:irancell", "NL", ok = true, ms = 90L, nowMs = t0)

        mem = GephExitMemory.record(mem, "wifi:home", "NL", ok = false, ms = null, nowMs = t0 + 10_000L)

        val wifiBest = GephExitMemory.fastestForNetwork(mem, "wifi:home", null, nowMs = t0 + 20_000L)
        val cellBest = GephExitMemory.fastestForNetwork(mem, "cell:irancell", null, nowMs = t0 + 20_000L)
        assertEquals("DE", wifiBest?.country)
        assertEquals("NL", cellBest?.country)
        assertTrue("NL" in GephExitMemory.failedCountries(mem, "wifi:home", nowMs = t0 + 20_000L))
    }

    @Test
    fun memoryCapsNumberOfTrackedNetworks() {
        var mem = emptyMap<String, Map<String, GephNetworkExitEntry>>()
        for (i in 0 until 40) {
            mem = GephExitMemory.record(mem, "net:$i", "DE", ok = true, ms = 100L + i, nowMs = t0 + i * 1_000L)
        }
        assertEquals(GephExitPlanner.MAX_MEMORY_NETWORKS, mem.size)
        assertFalse("net:0" in mem)
        assertTrue("net:39" in mem)
    }

    @Test
    fun buildNetworkKeyIsDeterministicAcrossDnsOrder() {
        val k1 = GephExitMemory.buildNetworkKey("wifi", "wlan0", listOf("1.1.1.1", "8.8.8.8"))
        val k2 = GephExitMemory.buildNetworkKey("WIFI", "wlan0", listOf("8.8.8.8", "1.1.1.1"))
        val k3 = GephExitMemory.buildNetworkKey("cell", "rmnet0", listOf("1.1.1.1", "8.8.8.8"))

        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
        assertTrue(k1.startsWith("wifi:"))
    }

    @Test
    fun planUserSelectedCountryUsesFullBudgetAlone() {
        val attempts = GephExitPlanner.plan(
            prefs = GephSettings(countryCode = "de", city = "Frankfurt"),
            networkKey = "wifi:home",
            networkMemory = emptyMap(),
            globalPings = emptyMap(),
            exits = sampleExits(),
            level = GephLevel.FREE,
            nowMs = t0,
        )

        assertEquals(1, attempts.size)
        assertEquals("DE", attempts[0].exit.country)
        assertEquals("Frankfurt", attempts[0].exit.city)
        assertEquals(GephExitPlanner.DEFAULT_CONNECT_BUDGET_MS, attempts[0].budgetMs)
        assertEquals(GephExitPlanner.Source.USER_SELECTED, attempts[0].source)
    }

    @Test
    fun planAutoPrefersNetworkMemoryWithFastFailAndAutoFallback() {
        val mem = GephExitMemory.record(emptyMap(), "wifi:home", "NL", "Amsterdam", ok = true, ms = 95L, nowMs = t0)
        val attempts = GephExitPlanner.plan(
            prefs = GephSettings(),
            networkKey = "wifi:home",
            networkMemory = mem,
            globalPings = mapOf("DE" to GephPing(ok = true, ms = 150L, atMs = t0)),
            exits = sampleExits(),
            level = GephLevel.FREE,
            nowMs = t0 + 60_000L,
        )

        assertEquals(2, attempts.size)
        assertEquals("NL", attempts[0].exit.country)
        assertEquals(GephExitPlanner.FAST_EXIT_BUDGET_MS, attempts[0].budgetMs)
        assertEquals(GephExitPlanner.Source.NETWORK_MEMORY, attempts[0].source)
        assertTrue(attempts[1].exit.isAuto)
        assertEquals(GephExitPlanner.DEFAULT_CONNECT_BUDGET_MS, attempts[1].budgetMs)
        assertEquals(GephExitPlanner.Source.AUTO_FALLBACK, attempts[1].source)
    }

    @Test
    fun planAutoSkipsFailedNetworkExitWhenFallingBackToGlobalPings() {
        val mem = GephExitMemory.record(emptyMap(), "cell:mci", "NL", ok = false, ms = null, nowMs = t0)
        val pings = mapOf(
            "NL" to GephPing(ok = true, ms = 75L, atMs = t0 - 10_000L),
            "DE" to GephPing(ok = true, ms = 140L, atMs = t0 - 10_000L),
        )
        val attempts = GephExitPlanner.plan(
            prefs = GephSettings(),
            networkKey = "cell:mci",
            networkMemory = mem,
            globalPings = pings,
            exits = sampleExits(),
            level = GephLevel.FREE,
            nowMs = t0 + 10_000L,
        )

        assertEquals(2, attempts.size)
        assertEquals("DE", attempts[0].exit.country)
        assertEquals(GephExitPlanner.Source.GLOBAL_MEASURED, attempts[0].source)
        assertEquals(GephExitPlanner.Source.AUTO_FALLBACK, attempts[1].source)
    }

    @Test
    fun planAutoRespectsFreeAccountExitPermissions() {
        val mem = GephExitMemory.record(emptyMap(), "wifi:home", "CH", ok = true, ms = 55L, nowMs = t0)
        val attempts = GephExitPlanner.plan(
            prefs = GephSettings(),
            networkKey = "wifi:home",
            networkMemory = mem,
            globalPings = emptyMap(),
            exits = sampleExits(),
            level = GephLevel.FREE,
            nowMs = t0 + 1_000L,
        )

        assertEquals(1, attempts.size)
        assertTrue(attempts[0].exit.isAuto)
        assertEquals(GephExitPlanner.Source.AUTO_PRIMARY, attempts[0].source)
    }

    @Test
    fun planSplitDefaultsDirectSplitOnAndUpstreamTodoOff() {
        val defaultSettings = GephSettings()
        assertTrue(defaultSettings.directSplit)
        assertFalse(defaultSettings.directUpstream)

        val splitOn = GephExitPlanner.planSplit(
            directSplitPref = true,
            guardIranDirect = false,
            directUpstreamPref = true,
            proxyMode = false,
        )
        assertTrue(splitOn.domesticDirectEnabled)
        assertTrue(splitOn.directUpstreamRequested)
        assertFalse(splitOn.directUpstreamActive)

        val splitOff = GephExitPlanner.planSplit(
            directSplitPref = false,
            guardIranDirect = false,
            directUpstreamPref = false,
            proxyMode = false,
        )
        assertFalse(splitOff.domesticDirectEnabled)

        val guardForcesSplit = GephExitPlanner.planSplit(
            directSplitPref = false,
            guardIranDirect = true,
            directUpstreamPref = false,
            proxyMode = false,
        )
        assertTrue(guardForcesSplit.domesticDirectEnabled)
    }

    @Test
    fun directSplitMatchesIrDomainsCaseInsensitively() {
        assertTrue(GephDirectSplit.isIranianDomain("shaparak.ir"))
        assertTrue(GephDirectSplit.isIranianDomain("BANK.IR."))
        assertTrue(GephDirectSplit.isIranianDomain("ir"))
        assertFalse(GephDirectSplit.isIranianDomain("google.com"))
        assertFalse(GephDirectSplit.isIranianDomain("ir.example.com"))
        assertFalse(GephDirectSplit.isIranianDomain(""))
    }
}

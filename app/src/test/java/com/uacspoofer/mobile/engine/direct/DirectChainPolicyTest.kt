package com.uacspoofer.mobile.engine.direct

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DirectChainPolicyTest {
    @Test
    fun combinedRouteGetsTheLongerProbeTimeout() {
        assertEquals(8_000, DirectChainPolicy.probeTimeoutMs(chained = true))
        assertEquals(4_000, DirectChainPolicy.probeTimeoutMs(chained = false))
    }

    @Test
    fun onlyTheCombinedRouteFallsBackAndNeverOnCancel() {
        assertTrue(DirectChainPolicy.fallsBackToPlain(true, IllegalStateException("no carrier")))
        assertFalse(DirectChainPolicy.fallsBackToPlain(false, IllegalStateException("no carrier")))
        assertFalse(DirectChainPolicy.fallsBackToPlain(true, CancellationException("stop")))
    }

    @Test
    fun warpLegFailureRunsDirectAlone() = runBlocking {
        var plainRan = false
        var seen: Throwable? = null
        val failure = IllegalStateException("No usable Direct WireGuard path")
        connectWithLegFallback(
            chained = true,
            connectChained = { throw failure },
            connectPlain = { plainRan = true; seen = it },
        )
        assertTrue(plainRan)
        assertSame(failure, seen)
    }

    @Test
    fun workingCombinedRouteDoesNotTouchPlain() = runBlocking {
        var plainRan = false
        connectWithLegFallback(chained = true, connectChained = {}, connectPlain = { plainRan = true })
        assertFalse(plainRan)
    }

    @Test
    fun plainConnectIsNotRetried() = runBlocking {
        var plainRan = false
        try {
            connectWithLegFallback(
                chained = false,
                connectChained = { throw IllegalStateException("check failed") },
                connectPlain = { plainRan = true },
            )
            fail("expected the failure")
        } catch (e: IllegalStateException) {
            assertEquals("check failed", e.message)
        }
        assertFalse(plainRan)
    }

    @Test
    fun bothLegsFailingKeepsBothReasons() = runBlocking {
        val chained = IllegalStateException("warp")
        try {
            connectWithLegFallback(
                chained = true,
                connectChained = { throw chained },
                connectPlain = { throw IllegalStateException("plain") },
            )
            fail("expected the failure")
        } catch (e: IllegalStateException) {
            assertEquals("plain", e.message)
            assertSame(chained, e.suppressed.single())
        }
    }
}

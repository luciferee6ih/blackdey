package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PsiphonNetworkGateTest {
    @Test
    fun ownMonitorIsGatedWheneverOurTunOrWarpIsInvolved() {
        assertTrue(PsiphonNetworkGate.suppressOwnMonitor(hasUpstreamProxy = true, servesDeviceTun = false))
        assertTrue(PsiphonNetworkGate.suppressOwnMonitor(hasUpstreamProxy = false, servesDeviceTun = true))
        assertTrue(PsiphonNetworkGate.suppressOwnMonitor(hasUpstreamProxy = true, servesDeviceTun = true))
        // Proxy mode without WARP: no TUN of ours, Psiphon keeps reacting by itself.
        assertFalse(PsiphonNetworkGate.suppressOwnMonitor(hasUpstreamProxy = false, servesDeviceTun = false))
    }

    @Test
    fun onlyTheLossOfTheNetworkInUseIsForwarded() {
        val tracker = UnderlyingNetworkTracker()
        tracker.baseline(100L)
        // Registering the callback reports every existing network; that is not a change.
        tracker.onAvailable(200L)
        assertEquals(100L, tracker.current())
        assertFalse(tracker.onLost(200L))
        assertTrue(tracker.onLost(100L))
        assertNull(tracker.current())
        // The next network to appear is the one Psiphon re-dials on.
        tracker.onAvailable(300L)
        assertEquals(300L, tracker.current())
        assertFalse(tracker.onLost(100L))
        assertTrue(tracker.onLost(300L))
    }

    @Test
    fun unknownBaselineAdoptsTheFirstRealNetwork() {
        val tracker = UnderlyingNetworkTracker()
        tracker.baseline(null)
        assertFalse(tracker.onLost(5L))
        tracker.onAvailable(5L)
        assertTrue(tracker.onLost(5L))
    }
}

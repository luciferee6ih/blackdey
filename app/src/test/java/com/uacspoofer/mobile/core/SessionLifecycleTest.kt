package com.uacspoofer.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLifecycleTest {
    // ---- network change: our own VPN appearing is not a change (log 2026-12-11 19:24:51)

    @Test fun ownVpnBecomingDefaultIsNotANetworkChange() {
        val t = UnderlyingNetworkTracker()
        assertFalse(t.onDefaultNetwork("101", isVpn = false)) // first sighting: cellular
        assertFalse(t.onDefaultNetwork("102", isVpn = true)) // our TUN comes up
        assertFalse(t.onDefaultNetwork("101", isVpn = false)) // back to the same cellular
    }

    @Test fun realSwitchOfTheUnderlyingNetworkCounts() {
        val t = UnderlyingNetworkTracker()
        t.onDefaultNetwork("101", isVpn = false)
        t.onDefaultNetwork("102", isVpn = true)
        assertTrue(t.onDefaultNetwork("205", isVpn = false)) // Wi-Fi replaced cellular
        assertFalse(t.onDefaultNetwork("205", isVpn = false)) // same network, capabilities update
    }

    // ---- watchdog ends "connecting"

    @Test fun silentConnectIsStoppedByTheStallBound() {
        val w = ConnectWatchdog(hardCapMs = 600_000L, stallMs = 75_000L)
        // Connect requested at 0, nothing reported since (19:25:11 -> 19:25:35 in the log, but forever).
        assertEquals(ConnectWatchdog.Verdict.OK, w.verdict(0L, 0L, 74_000L))
        assertEquals(ConnectWatchdog.Verdict.STALLED, w.verdict(0L, 0L, 75_000L))
    }

    @Test fun progressKeepsALongConnectAlive() {
        val w = ConnectWatchdog(hardCapMs = 600_000L, stallMs = 75_000L)
        // Psiphon logging every few seconds for five minutes: still allowed.
        assertEquals(ConnectWatchdog.Verdict.OK, w.verdict(0L, 299_000L, 300_000L))
        // Progress before the connect started does not count as progress of this connect.
        assertEquals(ConnectWatchdog.Verdict.STALLED, w.verdict(100_000L, 50_000L, 176_000L))
    }

    @Test fun hardCapEndsEvenABusyConnect() {
        val w = ConnectWatchdog(hardCapMs = 600_000L, stallMs = 75_000L)
        assertEquals(ConnectWatchdog.Verdict.OVER_TIME, w.verdict(0L, 599_999L, 600_000L))
    }

    @Test fun defaultBoundsLeaveRoomForTheSlowestEngine() {
        val w = ConnectWatchdog()
        assertTrue(w.hardCapMs >= 10 * 60_000L)
        assertTrue(w.stallMs in 60_000L..120_000L)
    }

    // ---- stale callbacks

    @Test fun staleSessionTokenIsIgnored() {
        val epoch = SessionEpoch()
        val first = epoch.next()
        var touched = 0
        assertEquals(1, epoch.ifCurrent(first) { ++touched })
        val second = epoch.next() // forced stop / new connect
        assertNull(epoch.ifCurrent(first) { ++touched }) // late callback of the old session
        assertEquals(1, touched)
        assertTrue(epoch.isCurrent(second))
    }

    // ---- no restart loop

    @Test fun reconnectRightAfterConnectIsRefused() {
        val p = ReconnectPolicy()
        assertEquals(ReconnectPolicy.Verdict.TOO_SOON_AFTER_CONNECT, p.check(nowMs = 1_015_000L, connectedSinceMs = 1_000_000L))
        assertEquals(ReconnectPolicy.Verdict.ALLOW, p.check(nowMs = 1_031_000L, connectedSinceMs = 1_000_000L))
    }

    @Test fun failedReconnectsBackOffAndCap() {
        val p = ReconnectPolicy(maxPerWindow = 3, windowMs = 15 * 60_000L, connectGraceMs = 0L, baseGapMs = 20_000L)
        var now = 10_000_000L
        assertEquals(ReconnectPolicy.Verdict.ALLOW, p.check(now, 0L))
        p.recordAttempt(now); p.recordOutcome(connected = false)
        // A dead network: the next try within the gap is held back.
        assertEquals(ReconnectPolicy.Verdict.BACKOFF, p.check(now + 5_000L, 0L))
        now += 20_000L
        assertEquals(ReconnectPolicy.Verdict.ALLOW, p.check(now, 0L))
        p.recordAttempt(now); p.recordOutcome(connected = false)
        assertEquals(40_000L, p.gapMs())
        assertEquals(ReconnectPolicy.Verdict.BACKOFF, p.check(now + 39_000L, 0L))
        now += 40_000L
        p.recordAttempt(now); p.recordOutcome(connected = false)
        // Three in the window: no fourth however long we wait inside it.
        assertEquals(ReconnectPolicy.Verdict.LIMIT, p.check(now + 5 * 60_000L, 0L))
        // Simulated tight loop: a thousand checks in a minute allow nothing.
        var allowed = 0
        for (i in 0 until 1_000) if (p.check(now + i * 60L, 0L) == ReconnectPolicy.Verdict.ALLOW) allowed++
        assertEquals(0, allowed)
    }

    @Test fun successResetsTheBackoff() {
        val p = ReconnectPolicy(connectGraceMs = 0L)
        p.recordAttempt(0L); p.recordOutcome(false)
        p.recordOutcome(true)
        assertEquals(0L, p.gapMs())
        assertEquals(ReconnectPolicy.Verdict.ALLOW, p.check(1_000L, 0L))
    }

    // ---- warm-up probe

    @Test fun onlyTimeoutsGetASlowerRetry() {
        val log = "Google: SocketTimeoutException: Read timed out | YouTube: SocketTimeoutException: Read timed out | Telegram: SocketTimeoutException: Read timed out"
        assertTrue(ProbeWarmup.onlyTimeouts(false, 0, log))
        assertTrue(ProbeWarmup.onlyTimeouts(false, 0, "probe timed out after 8000 ms"))
    }

    @Test fun realAnswersAreNotRetried() {
        assertFalse(ProbeWarmup.onlyTimeouts(false, 0, "Google: IOException: HTTP 403 from x | YouTube: SocketTimeoutException: Read timed out"))
        assertFalse(ProbeWarmup.onlyTimeouts(false, 0, "Google: ConnectException: Connection refused"))
        assertFalse(ProbeWarmup.onlyTimeouts(true, 2, "targets=Google+YouTube"))
        assertFalse(ProbeWarmup.onlyTimeouts(false, 1, "YouTube: SocketTimeoutException: Read timed out"))
        assertFalse(ProbeWarmup.onlyTimeouts(false, 0, ""))
    }
}

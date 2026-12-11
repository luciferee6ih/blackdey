package com.uacspoofer.mobile.simorgh.auto

import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ReconnectPolicy
import com.uacspoofer.mobile.engine.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkEngineBoardTest {
    private val now = 1_800_000_000_000L
    private val xray = EngineMode.XRAY_CF
    private val foxy = EngineMode.FOXY_FIREFOX
    private val pow = EngineMode.UAC_POW

    private fun wins(n: Int, ms: Long?, at: Long = now) =
        (1..n).fold(NetEngineStat()) { s, _ -> s.success(ms, at) }

    @Test
    fun bestIsTheSteadyFastEngineNotTheLastOneThatConnected() {
        val board = mapOf(
            xray to wins(6, 300),
            // Connected last, once, slowly (a fallback after a bad minute).
            pow to wins(1, 2_500, now + 1),
        )
        assertEquals(xray, NetworkEngineBoard.best(board, listOf(xray, pow), now))
    }

    @Test
    fun twoFailuresInARowLoseTheLeadAndGoLast() {
        val failing = wins(5, 200).failure(now).failure(now)
        val board = mapOf(xray to failing, foxy to wins(2, 600))
        assertEquals(foxy, NetworkEngineBoard.best(board, listOf(xray, foxy), now))
        assertEquals(listOf(foxy, pow, xray), NetworkEngineBoard.reorder(listOf(xray, pow, foxy), board, now))
        // One success clears the streak.
        assertEquals(0, failing.success(200, now).failStreak)
    }

    @Test
    fun staleWinsAndExcludedEnginesAreNotCandidates() {
        val old = wins(5, 200, at = now - 15L * 24 * 3600_000L)
        assertNull(NetworkEngineBoard.score(old, now))
        val board = mapOf(xray to wins(3, 200))
        assertNull(NetworkEngineBoard.best(board, listOf(foxy), now))
        assertEquals(listOf(foxy, pow), NetworkEngineBoard.reorder(listOf(foxy, pow), board, now))
    }

    @Test
    fun codecRoundTripsAndDropsUnknownEngines() {
        val all = mapOf("cell:irancell" to mapOf(xray to wins(2, 300).failure(now)))
        val back = NetworkEngineBoard.decode(NetworkEngineBoard.encode(all))
        assertEquals(all, back)
        assertTrue(NetworkEngineBoard.decode("""{"wifi:x":{"no_such_engine":{"ok":1}}}""").isEmpty())
        assertTrue(NetworkEngineBoard.decode("junk").isEmpty())
    }

    @Test
    fun keepsOnlyTheNewestNetworks() {
        val many = (0 until 30).associate { i -> "wifi:n$i" to mapOf(xray to wins(1, 100, at = now + i)) }
        val kept = NetworkEngineBoard.trim(many)
        assertEquals(NetworkEngineBoard.MAX_NETWORKS, kept.size)
        assertTrue("wifi:n29" in kept)
        assertFalse("wifi:n0" in kept)
    }
}

class FailoverTest {
    @Test
    fun deathAfterAConnectedSessionTriggers() {
        val t = FailoverTracker()
        assertFalse(t.onState(ConnectionState.CONNECTED, autoRunning = false, ownRecovery = false))
        // Service's in-place recovery goes back to connecting first, then fails.
        assertFalse(t.onState(ConnectionState.CONNECTING, false, false))
        assertTrue(t.onState(ConnectionState.ERROR, false, false))
        // Once only.
        assertFalse(t.onState(ConnectionState.ERROR, false, false))
    }

    @Test
    fun userStopFirstConnectFailureAutoAndOwnReconnectDoNot() {
        val t = FailoverTracker()
        assertFalse(t.onState(ConnectionState.ERROR, false, false)) // never connected
        t.onState(ConnectionState.CONNECTED, false, false)
        t.onState(ConnectionState.DISCONNECTING, false, false)
        assertFalse(t.onState(ConnectionState.ERROR, false, false))
        t.onState(ConnectionState.CONNECTED, false, false)
        assertFalse(t.onState(ConnectionState.ERROR, autoRunning = true, ownRecovery = false))
        t.onState(ConnectionState.CONNECTED, false, false)
        assertFalse(t.onState(ConnectionState.ERROR, autoRunning = false, ownRecovery = true))
    }

    @Test
    fun policyGates() {
        assertTrue(FailoverPolicy.shouldFailover(enabled = true, autoRunning = false, underLimit = true, vpnPermission = true))
        assertFalse(FailoverPolicy.shouldFailover(false, false, true, true))
        assertFalse(FailoverPolicy.shouldFailover(true, true, true, true))
        assertFalse(FailoverPolicy.shouldFailover(true, false, false, true))
        assertFalse(FailoverPolicy.shouldFailover(true, false, true, false))
    }

    @Test
    fun failoverRespectsTheReconnectWindowCapButNotTheGap() {
        val p = ReconnectPolicy(maxPerWindow = 3, windowMs = 15 * 60_000L)
        val t0 = 10_000_000L
        p.recordAttempt(t0)
        p.recordOutcome(false)
        // Right after a failed reconnect: backoff says wait, the cap still allows the failover.
        assertEquals(ReconnectPolicy.Verdict.BACKOFF, p.check(t0 + 1_000L, 0L))
        assertTrue(p.underLimit(t0 + 1_000L))
        p.recordAttempt(t0 + 1_000L)
        p.recordAttempt(t0 + 2_000L)
        assertFalse(p.underLimit(t0 + 3_000L))
        assertTrue(p.underLimit(t0 + 16 * 60_000L))
    }
}

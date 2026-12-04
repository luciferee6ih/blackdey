package com.uacspoofer.mobile.engine.chain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitRotationTest {
    private val a = InnerAttempt("k:a", "a")
    private val b = InnerAttempt("k:b", "b")
    private val c = InnerAttempt("k:c", "c")

    @Test
    fun deciderNeedsSeveralLowChecksInARow() {
        val d = RotationDecider(lowKbps = 100, lowChecks = 3, cooldownMs = 0, maxPerSession = 5)
        assertFalse(d.observe(50, 1))
        assertFalse(d.observe(50, 2))
        assertFalse(d.observe(500, 3)) // a good check resets the run
        assertFalse(d.observe(null, 4))
        assertFalse(d.observe(10, 5))
        assertTrue(d.observe(10, 6))
    }

    @Test
    fun deciderHonoursCooldownAndSessionCap() {
        val d = RotationDecider(lowKbps = 100, lowChecks = 1, cooldownMs = 1_000, maxPerSession = 2)
        assertTrue(d.observe(0, 10_000))
        d.rotated(10_000)
        assertFalse(d.observe(0, 10_500))
        assertTrue(d.observe(0, 11_500))
        d.rotated(11_500)
        assertFalse(d.observe(0, 50_000))
        assertEquals(2, d.rotations)
    }

    @Test
    fun poolRanksFastRecentExitsFirstAndBadOnesLast() {
        val now = 10_000_000L
        val pool = ExitPool()
            .recordCheck("k:b", 300, 2_000, now)
            .recordCheck("k:c", 900, 80, now)
        val order = pool.ranked(listOf(a, b, c), bad = setOf("k:b"), current = "k:a", nowMs = now)
        assertEquals(listOf("k:c", "k:b"), order.map { it.key })
        val noBad = pool.ranked(listOf(a, b, c), bad = emptySet(), current = "k:a", nowMs = now)
        assertEquals(listOf("k:b", "k:c"), noBad.map { it.key })
    }

    @Test
    fun failuresPushAnExitDown() {
        val now = 5_000_000L
        val pool = ExitPool().recordCheck("k:b", 300, 2_000, now).recordFailure("k:b").recordFailure("k:b")
        assertEquals(listOf("k:c", "k:b"), pool.ranked(listOf(a, b, c), emptySet(), "k:a", now).map { it.key })
    }

    @Test
    fun poolRoundTrips() {
        val pool = ExitPool().recordCheck("tor:x+y", 120, 900, 42).recordFailure("psiphon:F")
        val back = ExitPool.decode(pool.encode())
        assertEquals(pool, back)
        assertEquals(ExitPool(), ExitPool.decode("garbage"))
    }

    private object Log : ChainLog {
        val lines = mutableListOf<String>()
        override fun info(message: String) { lines += message }
        override fun warn(message: String) { lines += message }
        override fun ok(message: String) { lines += message }
    }

    private class Outer : OuterLeg {
        override val name = "WARP"
        var alive = true
        var stops = 0
        override suspend fun start(port: Int) { alive = true }
        override fun isAlive() = alive
        override suspend fun stop() { stops++; alive = false }
    }

    private class Inner(val fail: Set<String>) : InnerLeg {
        override val name = "Psiphon"
        val started = mutableListOf<Pair<String, Int>>()
        override fun attempts() = emptyList<InnerAttempt>()
        override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
            started += attempt.key to port
            if (attempt.key in fail) error("no")
            return port
        }
        override fun isAlive() = true
        override suspend fun stop() = Unit
    }

    private class Probe(val exit: String) : ChainProbe {
        override fun socksGreets(port: Int) = true
        override suspend fun realRequestMs(port: Int): Long? = 99
        override suspend fun exit(port: Int): ChainExit? = ChainExit(exit, "t")
    }

    private fun session() = ChainSession(ChainSpecs.WARP_PSIPHON, 41_000, 41_001, a, "DE", 100, 1)

    @Test
    fun swapKeepsHopOneAndTheInnerPort() = runBlocking {
        val outer = Outer()
        val inner = Inner(fail = setOf("k:b"))
        val runner = ChainRunner(ChainSpecs.WARP_PSIPHON, outer, inner, Probe("NL"), Log, freePort = { error("no new port") })
        val next = runner.swapInner(session(), listOf(b, c, a))
        assertNotNull(next)
        assertEquals("k:c", next!!.attempt.key)
        assertEquals(41_001, next.innerPort)
        assertEquals(41_000, next.outerPort)
        assertEquals(listOf("k:b" to 41_001, "k:c" to 41_001), inner.started)
        assertEquals(0, outer.stops)
    }

    @Test
    fun swapFallsBackToTheCurrentExitAndGivesUpWhenHopOneIsDown() = runBlocking {
        val inner = Inner(fail = setOf("k:b", "k:c"))
        val runner = ChainRunner(ChainSpecs.WARP_PSIPHON, Outer(), inner, Probe("NL"), Log, freePort = { 1 })
        assertEquals("k:a", runner.swapInner(session(), listOf(b, c, a))!!.attempt.key)
        val down = Outer().apply { alive = false }
        assertNull(ChainRunner(ChainSpecs.WARP_PSIPHON, down, Inner(emptySet()), Probe("NL"), Log, freePort = { 1 }).swapInner(session(), listOf(b)))
    }

    @Test
    fun swapRefusesAnIranianExit() = runBlocking {
        val runner = ChainRunner(ChainSpecs.WARP_PSIPHON, Outer(), Inner(emptySet()), Probe("IR"), Log, freePort = { 1 })
        assertNull(runner.swapInner(session(), listOf(b)))
    }
}

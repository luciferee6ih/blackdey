package com.uacspoofer.mobile.engine.chain

import com.uacspoofer.mobile.engine.EngineMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ChainRunnerTest {
    private class Rec : ChainLog {
        val lines = mutableListOf<String>()
        override fun info(message: String) { lines += "I $message" }
        override fun warn(message: String) { lines += "W $message" }
        override fun ok(message: String) { lines += "O $message" }
    }

    private class FakeOuter(var failStart: Boolean = false) : OuterLeg {
        override val name = "WARP"
        var starts = 0
        var stops = 0
        var alive = false
        var port = 0
        override suspend fun start(port: Int) {
            starts++
            if (failStart) error("no MASQUE endpoint answered")
            alive = true
            this.port = port
        }
        override fun isAlive() = alive
        override suspend fun stop() { stops++; alive = false }
    }

    private class FakeInner(val list: List<InnerAttempt>, val failKeys: Set<String> = emptySet()) : InnerLeg {
        override val name = "Psiphon"
        val started = mutableListOf<Pair<String, Int>>()
        var stops = 0
        override fun attempts() = list
        override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
            started += attempt.key to upstreamPort
            if (attempt.key in failKeys) error("establish timeout")
            return port
        }
        override fun isAlive() = true
        override suspend fun stop() { stops++ }
    }

    /** Exit per inner port, in the order ports are handed out. */
    private class FakeProbe(val exits: ArrayDeque<String?>) : ChainProbe {
        var greetFails = mutableSetOf<Int>()
        override fun socksGreets(port: Int) = port !in greetFails
        override suspend fun realRequestMs(port: Int): Long? = 120L
        override suspend fun exit(port: Int): ChainExit? = exits.removeFirstOrNull()?.let { ChainExit(it, "test") }
    }

    private val a = InnerAttempt("psiphon:F", "light")
    private val b = InnerAttempt("psiphon:A", "heavy")
    private val c = InnerAttempt("psiphon:X", "third")

    private fun ports(): () -> Int { var p = 40_000; return { p++ } }

    @Test
    fun outerThenInnerThroughItsPort() = runBlocking {
        val outer = FakeOuter()
        val inner = FakeInner(listOf(a, b))
        val log = Rec()
        val s = ChainRunner(ChainSpecs.WARP_PSIPHON, outer, inner, FakeProbe(ArrayDeque(listOf("DE"))), log, ports()).run(ChainMemory())
        assertEquals(40_000, s.outerPort)
        assertEquals(40_001, s.innerPort)
        assertEquals("DE", s.exitCountry)
        assertEquals(listOf("psiphon:F" to 40_000), inner.started)
        assertEquals(0, outer.stops)
        assertTrue(log.lines.all { it.substring(2).startsWith("[WARP>PSIPHON]") })
        assertTrue(log.lines.any { "hop 1 WARP up" in it })
        assertTrue(log.lines.any { "first real request" in it })
        assertTrue(log.lines.any { "exit check: DE" in it })
    }

    @Test
    fun iranianExitIsMarkedBadAndTheNextIsTried() = runBlocking {
        val inner = FakeInner(listOf(a, b))
        val results = mutableListOf<Pair<String, ChainAttemptResult>>()
        val log = Rec()
        val s = ChainRunner(ChainSpecs.WARP_PSIPHON, FakeOuter(), inner, FakeProbe(ArrayDeque(listOf("IR", "NL"))), log, ports())
            .run(ChainMemory()) { at, r -> results += at.key to r }
        assertEquals("psiphon:A", s.attempt.key)
        assertEquals("NL", s.exitCountry)
        assertTrue(results[0].second.badExit)
        assertEquals("IR", results[0].second.exitCountry)
        assertTrue(results[1].second.ok)
        assertEquals(1, inner.stops)
        assertTrue(log.lines.any { "exit is in Iran; marked bad" in it })
    }

    @Test
    fun unknownExitIsAccepted() = runBlocking {
        val s = ChainRunner(ChainSpecs.DIRECT_TOR, FakeOuter(), FakeInner(listOf(a)), FakeProbe(ArrayDeque(listOf<String?>(null))), Rec(), ports())
            .run(ChainMemory())
        assertEquals("", s.exitCountry)
    }

    @Test
    fun outerFailureStopsBeforeAnyInnerAttempt() = runBlocking {
        val outer = FakeOuter(failStart = true)
        val inner = FakeInner(listOf(a))
        try {
            ChainRunner(ChainSpecs.WARP_PSIPHON, outer, inner, FakeProbe(ArrayDeque()), Rec(), ports()).run(ChainMemory())
            fail("expected failure")
        } catch (e: ChainException) {
            assertEquals(ChainPhase.OUTER, e.stage)
            assertTrue(e.message!!.contains("no MASQUE endpoint answered"))
        }
        assertTrue(inner.started.isEmpty())
        assertEquals(1, outer.stops)
    }

    @Test
    fun outerSocksThatDoesNotAnswerFailsHopOne() = runBlocking {
        val probe = FakeProbe(ArrayDeque()).apply { greetFails += 40_000 }
        try {
            ChainRunner(ChainSpecs.DIRECT_PSIPHON, FakeOuter(), FakeInner(listOf(a)), probe, Rec(), ports()).run(ChainMemory())
            fail("expected failure")
        } catch (e: ChainException) {
            assertEquals(ChainPhase.OUTER, e.stage)
        }
    }

    @Test
    fun allAttemptsFailingStopsBothLegs() = runBlocking {
        val outer = FakeOuter()
        val inner = FakeInner(listOf(a, b), failKeys = setOf("psiphon:F", "psiphon:A"))
        try {
            ChainRunner(ChainSpecs.WARP_PSIPHON, outer, inner, FakeProbe(ArrayDeque()), Rec(), ports()).run(ChainMemory())
            fail("expected failure")
        } catch (e: ChainException) {
            assertEquals(ChainPhase.INNER, e.stage)
            assertTrue(e.message!!.contains("establish timeout"))
        }
        assertFalse(outer.alive)
        assertEquals(2, inner.started.size)
    }

    @Test
    fun deadOuterIsRestartedOnceBetweenAttempts() = runBlocking {
        val outer = FakeOuter()
        val inner = object : InnerLeg {
            override val name = "Psiphon"
            val upstreams = mutableListOf<Int>()
            override fun attempts() = listOf(a, b)
            override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
                upstreams += upstreamPort
                if (attempt == a) { outer.alive = false; error("upstream closed") }
                return port
            }
            override fun isAlive() = true
            override suspend fun stop() {}
        }
        val s = ChainRunner(ChainSpecs.WARP_PSIPHON, outer, inner, FakeProbe(ArrayDeque(listOf("DE"))), Rec(), ports()).run(ChainMemory())
        assertEquals(2, outer.starts)
        assertEquals(listOf(40_000, 40_002), inner.upstreams)
        assertEquals(40_002, s.outerPort)
    }

    @Test
    fun rememberedGoodGoesFirstAndBadLast() = runBlocking {
        val inner = FakeInner(listOf(a, b, c))
        val now = 1_000_000L
        val memory = ChainMemory().markBad("psiphon:F", now).markGood("psiphon:X", now)
        ChainRunner(ChainSpecs.WARP_PSIPHON, FakeOuter(), inner, FakeProbe(ArrayDeque(listOf("DE"))), Rec(), ports(), clock = { now })
            .run(memory)
        assertEquals("psiphon:X", inner.started.single().first)
    }

    @Test
    fun attemptsAreCapped() = runBlocking {
        val many = (1..10).map { InnerAttempt("k$it", "b$it") }
        val inner = FakeInner(many, failKeys = many.map { it.key }.toSet())
        runCatching {
            ChainRunner(ChainSpecs.DIRECT_TOR, FakeOuter(), inner, FakeProbe(ArrayDeque()), Rec(), ports(), maxAttempts = 3).run(ChainMemory())
        }
        assertEquals(3, inner.started.size)
    }

    @Test
    fun specsMapToTheirEngines() {
        assertEquals(ChainOuter.WARP, ChainSpecs.of(EngineMode.WARP_PSIPHON)?.outer)
        assertEquals(ChainInner.TOR, ChainSpecs.of(EngineMode.DIRECT_TOR)?.inner)
        assertEquals(ChainOuter.DIRECT, ChainSpecs.of(EngineMode.DIRECT_PSIPHON)?.outer)
        assertEquals(null, ChainSpecs.of(EngineMode.OPENVPN))
        assertTrue(ChainSpecs.chains.all { it.mode.isChain && it.mode.number >= 11 })
        assertTrue(ChainSpecs.chains.all { ChainSpecs.innerAcceptsUpstream(it.inner) })
        assertFalse(ChainSpecs.innerAcceptsUpstream(ChainInner.GEPH))
        assertEquals("[DIRECT>TOR]", ChainSpecs.DIRECT_TOR.tag)
    }

    @Test
    fun innerOnItsOwnFixedPortIsProbedThere() = runBlocking {
        val probe = FakeProbe(ArrayDeque(listOf("FR")))
        val inner = object : InnerLeg {
            override val name = "Tor"
            override fun attempts() = listOf(a)
            override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = 9_150
            override fun isAlive() = true
            override suspend fun stop() {}
        }
        val s = ChainRunner(ChainSpecs.DIRECT_TOR, FakeOuter(), inner, probe, Rec(), ports()).run(ChainMemory())
        assertEquals(9_150, s.innerPort)
    }
}

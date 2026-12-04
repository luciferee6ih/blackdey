package com.uacspoofer.mobile.engine.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainMemoryTest {
    private val a = InnerAttempt("a", "A")
    private val b = InnerAttempt("b", "B")
    private val c = InnerAttempt("c", "C")

    @Test
    fun badExpiresAfterTtl() {
        val m = ChainMemory().markBad("a", 1_000L)
        assertEquals(setOf("a"), m.bad(1_000L + ChainMemory.BAD_TTL_MS - 1))
        assertTrue(m.bad(1_000L + ChainMemory.BAD_TTL_MS).isEmpty())
    }

    @Test
    fun goodClearsBadAndBadClearsGood() {
        val m = ChainMemory().markBad("a", 5L).markGood("a", 6L)
        assertTrue(m.bad(7L).isEmpty())
        assertEquals("a", m.lastGood)
        assertEquals("", m.markBad("a", 8L).lastGood)
    }

    @Test
    fun encodeRoundTrips() {
        val m = ChainMemory().markBad("tor:bridge.example.net", 10L).markBad("psiphon:F", 11L).markGood("psiphon:A", 12L)
        assertEquals(m, ChainMemory.decode(m.encode()))
        assertEquals(ChainMemory(), ChainMemory.decode(null))
        assertEquals(ChainMemory(), ChainMemory.decode("garbage"))
    }

    @Test
    fun orderPutsGoodFirstBadLastAndCaps() {
        assertEquals(listOf(c, b, a), ChainOrder.order(listOf(a, b, c), bad = setOf("a"), lastGood = "c", max = 5))
        assertEquals(listOf(a, b), ChainOrder.order(listOf(a, b, c, a), bad = emptySet(), lastGood = "", max = 2))
        // A remembered winner that has since exited in Iran is not put first.
        assertEquals(listOf(b, a), ChainOrder.order(listOf(a, b), bad = setOf("a"), lastGood = "a", max = 5))
    }
}

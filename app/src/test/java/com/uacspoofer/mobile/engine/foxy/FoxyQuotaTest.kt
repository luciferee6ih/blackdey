package com.uacspoofer.mobile.engine.foxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoxyQuotaTest {
    private val gb = 1024L * 1024 * 1024
    private val now = 1_800_000_000_000L

    private fun headers(vararg pairs: Pair<String, String>): (String) -> String? {
        val map = pairs.associate { it.first.lowercase() to it.second }
        return { name -> map[name.lowercase()] }
    }

    @Test
    fun readsMozillasHeadersWithAnIsoReset() {
        val q = FoxyQuota.fromHeaders(
            headers("X-Quota-Limit" to "${50 * gb}", "X-Quota-Remaining" to "${38 * gb}", "X-Quota-Reset" to "2026-12-31T00:00:00Z"),
            now,
        )!!
        assertEquals(50 * gb, q.maxBytes)
        assertEquals(38 * gb, q.remainingBytes)
        assertEquals(1_798_675_200L, q.resetEpochSeconds)
        assertEquals(0.76f, q.fraction!!, 0.001f)
        assertFalse(q.low)
        assertEquals("38.0 GB / 50.0 GB · 76%", q.amountText())
    }

    @Test
    fun noHeadersKeepsTheEarlierReading() {
        assertNull(FoxyQuota.fromHeaders(headers(), now))
    }

    @Test
    fun unlimitedAndClamped() {
        assertTrue(FoxyQuota.fromHeaders(headers("X-Quota-Unlimited" to "true"), now)!!.unlimited)
        val clamped = FoxyQuota.fromHeaders(headers("X-Quota-Limit" to "100", "X-Quota-Remaining" to "500"), now)!!
        assertEquals(100L, clamped.remainingBytes)
    }

    @Test
    fun warnsUnderTenPercentAndWhenExhausted() {
        val low = FoxyQuota(remainingBytes = 4 * gb, maxBytes = 50 * gb, atMs = now)
        assertTrue(low.low)
        assertFalse(low.exhausted)
        val empty = FoxyQuota(remainingBytes = 0, maxBytes = 50 * gb, atMs = now)
        assertTrue(empty.exhausted && empty.low)
        val fine = FoxyQuota(remainingBytes = 6 * gb, maxBytes = 50 * gb, atMs = now)
        assertTrue(FoxyQuota.crossedIntoLow(fine, low))
        assertFalse(FoxyQuota.crossedIntoLow(low, low))
    }

    @Test
    fun resetParsesSecondsMillisAndRejectsJunk() {
        assertEquals(1_798_675_200L, FoxyQuota.parseReset("1798675200"))
        assertEquals(1_798_675_200L, FoxyQuota.parseReset("1798675200000"))
        assertNull(FoxyQuota.parseReset("soon"))
        assertNull(FoxyQuota.parseReset(null))
    }

    @Test
    fun persistsAcrossRestarts() {
        val q = FoxyQuota(remainingBytes = 4 * gb, maxBytes = 50 * gb, resetEpochSeconds = 1_798_675_200L, atMs = now)
        assertEquals(q, FoxyQuota.decode(q.encode()))
        assertFalse(FoxyQuota.decode("junk").known)
    }
}

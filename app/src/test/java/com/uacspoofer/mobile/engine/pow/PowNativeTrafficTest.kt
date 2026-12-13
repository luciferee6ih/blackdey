package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Test

class PowNativeTrafficTest {
    @Test
    fun runningTotalsPassThrough() {
        val traffic = PowNativeTraffic()
        assertEquals(10L to 20L, traffic.update(10L, 20L))
        assertEquals(15L to 50L, traffic.update(15L, 50L))
    }

    @Test
    fun aCoreReconnectStartingFromZeroKeepsTheSessionTotal() {
        val traffic = PowNativeTraffic()
        traffic.update(100L, 400L)
        assertEquals(103L to 405L, traffic.update(3L, 5L))
        assertEquals(110L to 420L, traffic.update(10L, 20L))
    }

    @Test
    fun negativeOrMissingValuesAreIgnored() {
        val traffic = PowNativeTraffic()
        traffic.update(7L, 9L)
        assertEquals(7L to 9L, traffic.update(-1L, -1L))
    }

    @Test
    fun resetStartsANewSession() {
        val traffic = PowNativeTraffic()
        traffic.update(7L, 9L)
        traffic.reset()
        assertEquals(1L to 2L, traffic.update(1L, 2L))
    }
}

package com.uacspoofer.mobile.vpn

import com.uacspoofer.mobile.settings.TunBackend
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A HEV stop that never returns (2026-12-11 19:25:06) must not hang the caller, the next
 * connect, or a second stop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HevGateTest {
    private class FakeHev : HevGate.Native {
        val release = CountDownLatch(1)
        val stops = AtomicInteger(0)
        val starts = AtomicInteger(0)
        @Volatile var running = true
        @Volatile var stopBlocks = true
        override fun start(configPath: String, fd: Int): Boolean { starts.incrementAndGet(); running = true; return true }
        override fun stop(): Boolean {
            stops.incrementAndGet()
            if (stopBlocks) release.await(30, TimeUnit.SECONDS)
            running = false
            return true
        }
        override fun isRunning(): Boolean = running
        override fun stats(): LongArray? = longArrayOf(1, 2, 3, 4)
    }

    private val fake = FakeHev()

    @Before fun install() {
        HevGate.resetForTest()
        HevGate.native = fake
    }

    @After fun restore() {
        fake.release.countDown()
        HevGate.awaitIdle(2_000L)
        HevGate.resetForTest()
    }

    @Test fun stuckStopReturnsWithinItsBound() {
        val t0 = System.nanoTime()
        assertFalse(HevGate.stop(waitMs = 300L))
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("stop waited ${ms}ms", ms < 2_000L)
        assertTrue(HevGate.busy)
    }

    @Test fun nextConnectDoesNotWaitOnAStuckStop() {
        HevGate.stop(waitMs = 200L)
        // The relay picks the other backend instead of calling into the locked core.
        assertEquals(TunBackend.ZEPTUN, SocksTunRelay.effectiveBackend(TunBackend.HEV, hevBusy = !HevGate.awaitIdle(200L)))
        // Asking the core anything while it is stuck answers at once.
        val t0 = System.nanoTime()
        assertFalse(HevGate.isRunning())
        assertEquals(null, HevGate.stats())
        assertTrue((System.nanoTime() - t0) / 1_000_000L < 500L)
        try {
            HevGate.start("/x", 3, waitMs = 200L)
            fail("start must refuse while the old stop holds the core")
        } catch (expected: IllegalStateException) {
            assertEquals(0, fake.starts.get())
        }
    }

    @Test fun repeatedStopsDoNotPileUpNativeStops() {
        HevGate.stop(waitMs = 100L)
        HevGate.stop(waitMs = 100L)
        HevGate.stop(waitMs = 100L)
        assertEquals(1, fake.stops.get())
    }

    @Test fun onceTheOldStopReturnsHevWorksAgain() {
        HevGate.stop(waitMs = 100L)
        fake.release.countDown()
        assertTrue(HevGate.awaitIdle(2_000L))
        assertFalse(HevGate.busy)
        assertEquals(TunBackend.HEV, SocksTunRelay.effectiveBackend(TunBackend.HEV, hevBusy = false))
        assertTrue(HevGate.start("/x", 3))
        assertEquals(1, fake.starts.get())
        assertTrue(HevGate.isRunning())
    }

    @Test fun normalStopIsUnchanged() {
        fake.stopBlocks = false
        assertTrue(HevGate.stop())
        assertFalse(HevGate.busy)
        assertEquals(1, fake.stops.get())
    }

    @Test fun zeptunChoiceIsNeverChanged() {
        assertEquals(TunBackend.ZEPTUN, SocksTunRelay.effectiveBackend(TunBackend.ZEPTUN, hevBusy = true))
        assertEquals(TunBackend.ZEPTUN, SocksTunRelay.effectiveBackend(TunBackend.ZEPTUN, hevBusy = false))
    }
}

package com.uacspoofer.mobile.vpn

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeRaceTest {
    private fun task(ms: Long, value: Int): suspend () -> Int = { delay(ms); value }

    @Test
    fun returnsShortlyAfterFirstSuccessAndDropsStragglers() = runTest {
        val results = raceTargets(
            listOf(task(4_000, 0), task(1_000, 1), task(4_000, 0)),
            isSuccess = { it > 0 },
            graceMs = 700,
        )
        assertEquals(1_700L, currentTime)
        assertEquals(listOf(null, 1, null), results)
    }

    @Test
    fun graceLetsANearlyDoneTargetCount() = runTest {
        val results = raceTargets(
            listOf(task(1_000, 1), task(1_500, 2), task(5_000, 3)),
            isSuccess = { it > 0 },
            graceMs = 700,
        )
        assertEquals(1_700L, currentTime)
        assertEquals(listOf(1, 2, null), results)
    }

    @Test
    fun allDoneBeforeGraceEndsReturnsAtOnce() = runTest {
        val results = raceTargets(listOf(task(1_000, 1), task(1_200, 2)), { it > 0 }, graceMs = 5_000)
        assertEquals(1_200L, currentTime)
        assertEquals(listOf(1, 2), results)
    }

    @Test
    fun withoutAnySuccessEveryTargetIsAwaited() = runTest {
        val results = raceTargets(listOf(task(1_000, 0), task(4_000, 0)), { it > 0 }, graceMs = 700)
        assertEquals(4_000L, currentTime)
        assertEquals(listOf(0, 0), results)
    }

    @Test
    fun zeroGraceStopsAtTheFirstSuccess() = runTest {
        val results = raceTargets(listOf(task(3_000, 0), task(500, 7), task(900, 8)), { it > 0 }, graceMs = 0)
        assertEquals(500L, currentTime)
        assertEquals(listOf(null, 7, null), results)
    }

    @Test
    fun aThrowingTaskIsFinishedWithoutResult() = runTest {
        val boom: suspend () -> Int = { delay(100); error("boom") }
        val results = raceTargets(listOf(boom, task(300, 2)), { it > 0 }, graceMs = 0)
        assertEquals(listOf(null, 2), results)
    }

    @Test
    fun strictModeNeverExitsEarly() = runTest {
        val results = raceTargets(listOf(task(100, 1), task(2_000, 2)), isSuccess = { false }, graceMs = 0)
        assertEquals(2_000L, currentTime)
        assertEquals(listOf(1, 2), results)
    }

    @Test
    fun abortableBlockingReturnsTheValue() = runBlocking {
        assertEquals(42, abortableBlocking { _ -> 42 })
    }

    @Test
    fun abortableBlockingCancelsWithoutWaitingForTheBlockedCall() = runBlocking {
        val release = CountDownLatch(1)
        val aborted = AtomicBoolean(false)
        val started = CountDownLatch(1)
        // Off the runBlocking thread: the test thread blocks on latches below.
        val job = async(kotlinx.coroutines.Dispatchers.Default) {
            abortableBlocking { register ->
                register { aborted.set(true); release.countDown() }
                started.countDown()
                // Stands in for a socket read that ignores interrupts until the socket closes.
                while (!release.await(10, TimeUnit.SECONDS)) Unit
                -1
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val t0 = System.nanoTime()
        job.cancel()
        val cancelled = runCatching { withTimeout(2_000) { job.await() } }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertTrue((System.nanoTime() - t0) / 1_000_000L < 1_500L)
        assertTrue(aborted.get())
    }

    @Test
    fun abortableBlockingPassesErrorsThrough() = runBlocking {
        val error = runCatching { abortableBlocking<Int> { _ -> throw IllegalStateException("x") } }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }
}

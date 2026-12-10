package com.uacspoofer.mobile.engine.direct

import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectStrategyLearnerTest {

    @Test
    fun defaultOrderingWhenNothingIsLearned() {
        val learner = DirectStrategyLearner(
            persistence = InMemoryStrategyStatsPersistence(),
            random = Random(1),
        )
        val ranked = learner.rankedStrategyIds("wifi")
        assertEquals(
            listOf("fragment-random", "mixed", "tcp-only", "noise"),
            ranked.take(4),
        )
        assertEquals(DirectStrategyKind.FRAGMENT_RANDOM, learner.selectStrategyKind("wifi"))
    }

    @Test
    fun picksHighestScoringStrategyAndUsesEpsilonGreedyExploration() {
        var now = 1_000L
        val learner = DirectStrategyLearner(
            persistence = InMemoryStrategyStatsPersistence(),
            random = Random(123),
            clockMs = { now },
            epsilon = 0.1,
        )
        // Record evaluations for all strategies on "cellular"; make "tcp-only" clearly fastest.
        learner.recordEvaluation("cellular", "fragment-random", handshakeSuccess = true, bytesDownloaded = 100_000L, elapsedMs = 2_000L)
        learner.recordEvaluation("cellular", "mixed", handshakeSuccess = true, bytesDownloaded = 200_000L, elapsedMs = 2_000L)
        learner.recordEvaluation("cellular", "tcp-only", handshakeSuccess = true, bytesDownloaded = 1_048_576L, elapsedMs = 500L)
        learner.recordEvaluation("cellular", "noise", handshakeSuccess = true, bytesDownloaded = 50_000L, elapsedMs = 2_000L)
        learner.recordEvaluation("cellular", "record-split", handshakeSuccess = true, bytesDownloaded = 50_000L, elapsedMs = 2_000L)

        assertEquals("tcp-only", learner.rankedStrategyIds("cellular").first())

        var bestCount = 0
        var exploreCount = 0
        val trials = 1_000
        repeat(trials) {
            if (learner.selectStrategyKind("cellular") == DirectStrategyKind.TCP_ONLY) {
                bestCount++
            } else {
                exploreCount++
            }
        }
        val exploreRatio = exploreCount.toDouble() / trials
        assertTrue("Expected ~0.1 exploration, got $exploreRatio", exploreRatio in 0.06..0.15)
        assertTrue("Expected ~0.9 exploitation, got $bestCount/$trials", bestCount > 800)

        // Different network key stays at default ordering.
        assertEquals(DirectStrategyKind.FRAGMENT_RANDOM, learner.selectStrategyKind("wifi"))
    }

    @Test
    fun persistsScoresAcrossLearnerInstances() {
        val tmpDir = Files.createTempDirectory("learner-persist").toFile()
        try {
            val statsFile = tmpDir.resolve("stats.dat")
            val persistence = FileStrategyStatsPersistence(statsFile)
            val first = DirectStrategyLearner(persistence = persistence, random = Random(7))
            first.recordEvaluation("wifi:home", "noise", handshakeSuccess = true, bytesDownloaded = 1_048_576L, elapsedMs = 400L)
            first.recordEvaluation("wifi:home", "fragment-random", handshakeSuccess = false, bytesDownloaded = 0L, elapsedMs = 1_000L)
            first.recordUsage("wifi:home", "noise", 120_000L)

            val reloaded = DirectStrategyLearner(persistence = FileStrategyStatsPersistence(statsFile), random = Random(7))
            assertEquals("noise", reloaded.rankedStrategyIds("wifi:home").first())
            val record = reloaded.recordsFor("wifi:home")["noise"]!!
            assertEquals(1, record.successes)
            assertEquals(120_000L, record.totalUsageMs)
            assertFalse(reloaded.needsReevaluation("wifi:home", "noise"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun reevaluatesAfterThirtyMinutesOfUseOrOnFailure() {
        val learner = DirectStrategyLearner(
            persistence = InMemoryStrategyStatsPersistence(),
            random = Random(5),
        )
        learner.recordEvaluation("wifi", "mixed", handshakeSuccess = true, bytesDownloaded = 500_000L, elapsedMs = 1_000L)
        assertFalse(learner.needsReevaluation("wifi", "mixed"))

        learner.recordUsage("wifi", "mixed", 29L * 60L * 1000L)
        assertFalse(learner.needsReevaluation("wifi", "mixed"))

        learner.recordUsage("wifi", "mixed", 1L * 60L * 1000L)
        assertTrue(learner.needsReevaluation("wifi", "mixed"))

        // Evaluation resets usageSinceEvalMs
        learner.recordEvaluation("wifi", "mixed", handshakeSuccess = true, bytesDownloaded = 500_000L, elapsedMs = 1_000L)
        assertFalse(learner.needsReevaluation("wifi", "mixed"))

        // Failure immediately triggers re-evaluation and drops rank
        learner.recordFailure("wifi", "mixed")
        assertTrue(learner.needsReevaluation("wifi", "mixed"))
    }

    @Test
    fun throughputProberCapsAtOneMegabyte() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 2097152\r\nConnection: close\r\n\r\n".toByteArray())
                    val chunk = ByteArray(65_536) { 0x5A }
                    repeat(32) { out.write(chunk) }
                    out.flush()
                }
            }
        }
        try {
            val url = "http://127.0.0.1:${server.localPort}/payload"
            val result = DirectThroughputProber.measure(
                proxy = Proxy.NO_PROXY,
                probeUrls = listOf(url),
                targetBytes = DirectThroughputProber.TARGET_BYTES,
                timeoutCapMs = DirectThroughputProber.TIMEOUT_CAP_MS,
            )
            assertTrue(result.handshakeSuccess)
            assertEquals(DirectThroughputProber.TARGET_BYTES, result.bytesDownloaded)
            assertTrue(result.throughputBps > 0.0)
        } finally {
            runCatching { server.close() }
            serverThread.join(1_000L)
        }
    }
}

package com.uacspoofer.mobile.engine.pow.sni

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SniScannerRankTest {
    @Test
    fun prefersIpv6PathOverFasterIpv4() = runBlocking {
        val prober = SniProber { ip, port, sni, _, _ ->
            if (ip == "2606:4700::1" && sni == SmartSniCandidates.DEFAULT_SNI) {
                SniProbeResult(ip, port, sni, ok = true, latencyMs = 120L, negotiatedAlpn = "h2")
            } else if (ip == "104.16.1.1" && sni == "chatgpt.com") {
                SniProbeResult(ip, port, sni, ok = true, latencyMs = 25L, negotiatedAlpn = "h2")
            } else {
                SniProbeResult(ip, port, sni, ok = false, latencyMs = 500L, failure = SniFailureKind.RESET)
            }
        }
        val scanner = SniScanner(prober = prober)
        val result = scanner.scan(
            snis = listOf("chatgpt.com"),
            ipv4Edges = listOf("104.16.1.1"),
            ipv6Edges = listOf("2606:4700::1"),
        )

        assertNotNull(result.best)
        assertTrue(result.bestIsIpv6)
        assertEquals("2606:4700::1", result.best!!.ip)
        assertEquals(SmartSniCandidates.DEFAULT_SNI, result.best!!.sni)
        assertEquals(2, result.ranked.size)
    }

    @Test
    fun ranksIpv4BySuccessThenLowestLatencyWhenIpv6Fails() = runBlocking {
        val prober = SniProber { ip, port, sni, _, _ ->
            when {
                ip.contains(':') -> SniProbeResult(ip, port, sni, ok = false, latencyMs = 10L, failure = SniFailureKind.TIMEOUT)
                sni == "chatgpt.com" && ip == "104.16.1.1" ->
                    SniProbeResult(ip, port, sni, ok = true, latencyMs = 140L, negotiatedAlpn = "h2")
                sni == "discord.com" && ip == "104.16.1.2" ->
                    SniProbeResult(ip, port, sni, ok = true, latencyMs = 45L, negotiatedAlpn = "h2")
                else ->
                    SniProbeResult(ip, port, sni, ok = false, latencyMs = 30L, failure = SniFailureKind.TLS_ALERT)
            }
        }
        val scanner = SniScanner(prober = prober)
        val result = scanner.scan(
            snis = listOf("chatgpt.com", "discord.com"),
            ipv4Edges = listOf("104.16.1.1", "104.16.1.2"),
            ipv6Edges = listOf("2606:4700::1"),
            earlyStopCount = 10,
        )

        assertNotNull(result.best)
        assertFalse(result.bestIsIpv6)
        assertEquals("discord.com", result.best!!.sni)
        assertEquals("104.16.1.2", result.best!!.ip)
        assertEquals(45L, result.best!!.latencyMs)
        assertEquals(2, result.ranked.size)
        assertEquals("chatgpt.com", result.ranked[1].sni)
    }

    @Test
    fun stopsEarlyWhenTwoGoodPairsFound() = runBlocking {
        val probeCalls = AtomicInteger(0)
        val prober = SniProber { ip, port, sni, _, _ ->
            probeCalls.incrementAndGet()
            delay(15L)
            SniProbeResult(ip, port, sni, ok = true, latencyMs = 15L, negotiatedAlpn = "h2")
        }
        val scanner = SniScanner(prober = prober)
        val result = scanner.scan(
            snis = (1..10).map { "host$it.example.com" },
            ipv4Edges = (1..5).map { "104.16.1.$it" },
            earlyStopCount = 2,
            maxConcurrency = 2,
            budgetMs = 5_000L,
        )

        assertTrue(result.ranked.size >= 2)
        assertTrue("Expected early stop well below 50 probes, got ${probeCalls.get()}", probeCalls.get() < 15)
    }

    @Test
    fun returnsEmptyBestWhenAllProbesFail() = runBlocking {
        val prober = SniProber { ip, port, sni, _, _ ->
            SniProbeResult(ip, port, sni, ok = false, latencyMs = 20L, failure = SniFailureKind.RESET)
        }
        val result = SniScanner(prober = prober).scan(
            snis = listOf("chatgpt.com"),
            ipv4Edges = listOf("104.16.1.1"),
        )
        assertNull(result.best)
        assertTrue(result.ranked.isEmpty())
        assertEquals(1, result.allResults.size)
    }
}

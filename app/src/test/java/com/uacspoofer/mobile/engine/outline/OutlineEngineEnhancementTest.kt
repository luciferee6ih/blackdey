package com.uacspoofer.mobile.engine.outline

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineEngineEnhancementTest {

    private fun sampleKey(
        id: String = "outline:1",
        method: String = "chacha20-ietf-poly1305",
        prefix: String? = null,
    ) = OutlineKey(
        id = id,
        name = "Test",
        host = "203.0.113.10",
        port = 8388,
        method = method,
        secret = "secret-password",
        prefix = prefix,
    )

    @Test
    fun allPrefixPresetsAreClientInitiatedAndFitSmallestCipherSalt() {
        val minSalt = OutlineKeyParser.CIPHERS.values.min()
        assertFalse(OutlinePrefixPreset.ALL.any { it.raw.startsWith("HTTP/1.") })
        OutlinePrefixPreset.ALL.forEach { preset ->
            assertTrue(
                "preset ${preset.id} too long (${preset.raw.length})",
                preset.raw.length <= minSalt - OutlinePrefixPolicy.MIN_RANDOM_SALT_BYTES,
            )
            assertTrue(preset.raw.all { it.code in 0..0xFF })
        }
    }

    @Test
    fun explicitKeyPrefixIsNeverOverridden() {
        val memory = OutlinePrefixMemory().remember("wifi:home", OutlinePrefixPreset.POST.id, nowMs = 1_000L)
        val key = sampleKey(prefix = "CUSTOM")
        val plan = OutlinePrefixPolicy.planFor(key, "wifi:home", memory, nowMs = 2_000L)
        assertEquals(1, plan.size)
        assertEquals(OutlinePrefixPolicy.EXPLICIT_ID, plan.first().id)
        assertEquals("CUSTOM", plan.first().prefix)
        assertFalse(plan.first().rememberable)
    }

    @Test
    fun unverifiedUserKeyDoesNotRunMultiPrefixFallback() {
        val memory = OutlinePrefixMemory().remember("mci:4g", OutlinePrefixPreset.TLS_HELLO.id, nowMs = 10_000L)
        val unverified = sampleKey(id = "outline:untested")
        val failedBefore = OutlineResult(ok = false, latencyMs = null, atMs = 9_000L, error = "wrong secret")

        val planUntested = OutlinePrefixPolicy.planFor(unverified, "mci:4g", memory, priorResult = null, nowMs = 11_000L)
        assertEquals(1, planUntested.size)
        assertEquals(OutlinePrefixPreset.TLS_HELLO.id, planUntested.first().id)

        val planFailed = OutlinePrefixPolicy.planFor(unverified, "mci:4g", memory, priorResult = failedBefore, nowMs = 11_000L)
        assertEquals(1, planFailed.size)
        assertEquals(OutlinePrefixPreset.TLS_HELLO.id, planFailed.first().id)
    }

    @Test
    fun poolKeyAndPreviouslyWorkingKeyGetFullAutoPrefixFallback() {
        val now = 10_000L
        val memory = OutlinePrefixMemory().remember("mci:4g", OutlinePrefixPreset.TLS_HELLO.id, nowMs = now)
        val poolKey = sampleKey(id = "${OutlinePool.ID_PREFIX}123", method = "aes-128-gcm")
        val poolPlan = OutlinePrefixPolicy.planFor(poolKey, "mci:4g", memory, priorResult = null, nowMs = now + 5_000L)
        assertEquals(OutlinePrefixPreset.TLS_HELLO.id, poolPlan.first().id)
        assertEquals(OutlinePrefixPreset.ALL.size, poolPlan.size)

        val provenUserKey = sampleKey(id = "outline:proven")
        val priorOk = OutlineResult(ok = true, latencyMs = 120L, atMs = now - 1_000L)
        val provenPlan = OutlinePrefixPolicy.planFor(provenUserKey, "mci:4g", memory, priorResult = priorOk, nowMs = now + 5_000L)
        assertEquals(OutlinePrefixPreset.ALL.size, provenPlan.size)
    }

    @Test
    fun expiredNetworkPrefixMemoryFallsBackToDefaultOrder() {
        val t0 = 1_000L
        val memory = OutlinePrefixMemory().remember("irancell", OutlinePrefixPreset.POST.id, nowMs = t0)
        val expiredNow = t0 + OutlinePrefixMemory.TTL_MS + 1L
        assertNull(memory.winnerFor("irancell", expiredNow))
        val plan = OutlinePrefixPolicy.planFor(
            sampleKey(id = "${OutlinePool.ID_PREFIX}1"),
            "irancell",
            memory,
            nowMs = expiredNow,
        )
        assertEquals(OutlinePrefixPreset.NONE.id, plan.first().id)
    }

    @Test
    fun prefixMemoryRoundTripAndForget() {
        val now = 1_700_000_000_000L
        val mem = OutlinePrefixMemory()
            .remember("net1", OutlinePrefixPreset.POST.id, now)
            .remember("net2", OutlinePrefixPreset.TLS_HELLO.id, now + 10)
        val decoded = OutlinePrefixMemory.decode(mem.encode())
        assertEquals(OutlinePrefixPreset.POST, decoded.winnerFor("net1", now + 20))
        assertEquals(OutlinePrefixPreset.TLS_HELLO, decoded.winnerFor("net2", now + 20))
        val afterForget = decoded.forget("net1")
        assertNull(afterForget.winnerFor("net1", now + 20))
        assertEquals(OutlinePrefixPreset.TLS_HELLO, afterForget.winnerFor("net2", now + 20))
    }

    @Test
    fun sharedSemaphoreCapsTotalConcurrentCoresAcrossNestedRaces() = runTest {
        val activeCores = AtomicInteger(0)
        val maxActiveCores = AtomicInteger(0)
        val sharedGate = Semaphore(4)

        val winner = OutlineRace.raceFirst(
            items = (1..6).toList(),
            concurrency = 4,
            slots = null,
            probe = { server ->
                // Simulate primary + fallback probes sharing the same 4-permit core gate.
                OutlineRace.raceFirst(
                    items = listOf("none", "tls", "post"),
                    concurrency = 4,
                    slots = sharedGate,
                    probe = { prefix ->
                        val cur = activeCores.incrementAndGet()
                        maxActiveCores.updateAndGet { prev -> maxOf(prev, cur) }
                        try {
                            delay(30)
                            if (server == 3 && prefix == "tls") "ok" else null
                        } finally {
                            activeCores.decrementAndGet()
                        }
                    },
                )
            },
        )

        assertEquals("ok", winner)
        assertTrue("total concurrent cores exceeded 4: ${maxActiveCores.get()}", maxActiveCores.get() <= 4)
        assertEquals(0, activeCores.get())
    }

    @Test
    fun storeRoundTripPreservesAppliedPrefixAndReadsLegacyJson() {
        val key = sampleKey(id = "outline:abc")
        val lib = OutlineLibrary(
            keys = listOf(key),
            selectedId = key.id,
            results = mapOf(
                key.id to OutlineResult(
                    ok = true,
                    latencyMs = 142L,
                    atMs = 999L,
                    exitCountry = "DE",
                    appliedPrefix = "TLS ClientHello",
                ),
            ),
        )
        val decoded = OutlineStore.decode(OutlineStore.encode(lib))
        assertEquals("TLS ClientHello", decoded.results[key.id]?.appliedPrefix)
        assertEquals("DE", decoded.results[key.id]?.exitCountry)

        val legacyJson = """{"v":1,"keys":[],"selected":"","results":{"pool:1":{"ok":true,"ms":88,"at":1,"err":"","exit":"NL","bad":false}}}"""
        val legacy = OutlineStore.decode(legacyJson)
        assertEquals("", legacy.results["pool:1"]?.appliedPrefix)
        assertEquals(88L, legacy.results["pool:1"]?.latencyMs)
    }
}


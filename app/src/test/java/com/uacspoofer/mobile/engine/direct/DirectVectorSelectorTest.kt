package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.dpi.BypassVector
import com.uacspoofer.mobile.engine.direct.dpi.VectorCatalog
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectVectorSelectorTest {

    private class FakeVectorMemoryStore(
        initialRemembered: Map<String, List<String>> = emptyMap(),
    ) : VectorMemoryStore {
        private val remembered = initialRemembered.mapValues { it.value.toMutableList() }.toMutableMap()
        val badVectors = mutableSetOf<Pair<String, String>>()
        val successes = mutableListOf<Triple<String, String, Int>>()
        val failures = mutableListOf<Pair<String, String>>()

        override fun rememberedVectors(carrier: String): List<String> =
            remembered[carrier]?.filter { !isMarkedBad(carrier, it) }.orEmpty()

        override fun isMarkedBad(carrier: String, vectorId: String): Boolean =
            (carrier to vectorId) in badVectors

        override fun recordSuccess(carrier: String, vectorId: String, latencyMs: Int) {
            successes += Triple(carrier, vectorId, latencyMs)
            badVectors.remove(carrier to vectorId)
            val list = remembered.getOrPut(carrier) { mutableListOf() }
            if (vectorId !in list) list.add(0, vectorId)
        }

        override fun recordFailure(carrier: String, vectorId: String) {
            failures += carrier to vectorId
        }

        override fun markBad(carrier: String, vectorId: String) {
            badVectors += carrier to vectorId
        }
    }

    @Test
    fun rememberedVectorWorking_isSelectedImmediatelyWithoutScanningCatalog() = runBlocking {
        val memory = FakeVectorMemoryStore(mapOf("MCI" to listOf("VEC-27", "VEC-28")))
        val probed = mutableListOf<String>()
        val timeouts = mutableListOf<Long>()

        val result = DirectVectorSelector.selectVector(
            carrier = "MCI",
            carrierLabel = "همراه اول (MCI)",
            prober = TlsVectorProber { vector, timeoutMs ->
                probed += vector.vectorId
                timeouts += timeoutMs
                VectorProbeOutcome(success = true, latencyMs = 120)
            },
            memory = memory,
            random = Random(42),
        )

        assertEquals("VEC-27", result.vector.vectorId)
        assertTrue(result.fromMemory)
        assertTrue(result.verifiedByProbe)
        assertEquals(listOf("VEC-27"), probed)
        assertEquals(listOf(5_000L), timeouts)
        assertEquals(listOf(Triple("MCI", "VEC-27", 120)), memory.successes)
        assertTrue(memory.badVectors.isEmpty())
        assertTrue(result.events.any { it.vectorId == "VEC-27" && !it.isWarning })
    }

    @Test
    fun rememberedVectorFailsOnceThenSucceeds_isNotMarkedBad() = runBlocking {
        val memory = FakeVectorMemoryStore(mapOf("IRANCELL" to listOf("VEC-24")))
        var calls = 0

        val result = DirectVectorSelector.selectVector(
            carrier = "IRANCELL",
            carrierLabel = "ایرانسل (MTN)",
            prober = TlsVectorProber { _, _ ->
                calls++
                if (calls == 1) VectorProbeOutcome(success = false, detail = "timeout")
                else VectorProbeOutcome(success = true, latencyMs = 180)
            },
            memory = memory,
            random = Random(1),
        )

        assertEquals(2, calls)
        assertEquals("VEC-24", result.vector.vectorId)
        assertTrue(result.fromMemory)
        assertFalse(memory.isMarkedBad("IRANCELL", "VEC-24"))
        assertEquals(1, memory.failures.size)
        assertEquals(1, memory.successes.size)
    }

    @Test
    fun rememberedVectorFailsTwice_markedBadAndFallsBackToRandomCatalog() = runBlocking {
        val memory = FakeVectorMemoryStore(mapOf("MCI" to listOf("VEC-27")))
        val probed = mutableListOf<String>()

        val result = DirectVectorSelector.selectVector(
            carrier = "MCI",
            carrierLabel = "همراه اول (MCI)",
            prober = TlsVectorProber { vector, _ ->
                probed += vector.vectorId
                if (vector.vectorId == "VEC-27") {
                    VectorProbeOutcome(success = false, detail = "RST")
                } else {
                    VectorProbeOutcome(success = true, latencyMs = 95)
                }
            },
            memory = memory,
            random = Random(7),
        )

        assertTrue(memory.isMarkedBad("MCI", "VEC-27"))
        assertEquals(2, memory.failures.count { it == ("MCI" to "VEC-27") })
        assertNotEquals("VEC-27", result.vector.vectorId)
        assertFalse(result.fromMemory)
        assertTrue(result.verifiedByProbe)
        assertNotNull(result.switchReasonFa)
        assertEquals(listOf("VEC-27", "VEC-27", result.vector.vectorId), probed)
        assertTrue(memory.successes.any { it.first == "MCI" && it.second == result.vector.vectorId })
        assertTrue(result.events.any { it.vectorId == "VEC-27" && it.isWarning })
    }

    @Test
    fun noRememberedVector_triesUpTo4RandomVectorsAndSavesWinner() = runBlocking {
        val memory = FakeVectorMemoryStore()
        val probed = mutableListOf<String>()

        val result = DirectVectorSelector.selectVector(
            carrier = "WIFI",
            carrierLabel = "وای‌فای (Wi-Fi)",
            prober = TlsVectorProber { vector, timeoutMs ->
                assertEquals(5_000L, timeoutMs)
                probed += vector.vectorId
                VectorProbeOutcome(success = probed.size == 3, latencyMs = 140, detail = "test")
            },
            memory = memory,
            random = Random(99),
        )

        assertEquals(3, probed.size)
        assertEquals(3, probed.distinct().size)
        assertFalse("VEC-00" in probed)
        assertEquals(probed[2], result.vector.vectorId)
        assertFalse(result.fromMemory)
        assertTrue(result.verifiedByProbe)
        assertEquals(listOf(Triple("WIFI", probed[2], 140)), memory.successes)
    }

    @Test
    fun all4RandomVectorsFail_stopsAt4AndReturnsFallback() = runBlocking {
        val memory = FakeVectorMemoryStore()
        val probed = mutableListOf<String>()

        val result = DirectVectorSelector.selectVector(
            carrier = "RIGHTEL",
            carrierLabel = "رایتل (Rightel)",
            prober = TlsVectorProber { vector, _ ->
                probed += vector.vectorId
                VectorProbeOutcome(success = false, detail = "handshake failed")
            },
            memory = memory,
            random = Random(123),
        )

        assertEquals(4, probed.size)
        assertEquals(4, probed.distinct().size)
        assertFalse(result.verifiedByProbe)
        assertTrue(memory.successes.isEmpty())
        assertTrue(result.events.any { it.isWarning })
    }

    @Test
    fun runtimeFailureTwiceOrDrop_marksVectorBadAndTriggersSwitch() {
        val memory = FakeVectorMemoryStore(mapOf("MCI" to listOf("VEC-28")))
        val vec = VectorCatalog.findById("VEC-28")

        val firstFail = DirectVectorSelector.evaluateRuntimeFailure(
            carrier = "MCI",
            carrierLabel = "همراه اول (MCI)",
            currentVector = vec,
            consecutiveFailures = 0,
            isDrop = false,
            detail = "HTTPS timeout",
            memory = memory,
        )
        assertFalse(firstFail.shouldSwitch)
        assertEquals(1, firstFail.updatedFailures)
        assertFalse(memory.isMarkedBad("MCI", "VEC-28"))

        val secondFail = DirectVectorSelector.evaluateRuntimeFailure(
            carrier = "MCI",
            carrierLabel = "همراه اول (MCI)",
            currentVector = vec,
            consecutiveFailures = firstFail.updatedFailures,
            isDrop = false,
            detail = "HTTPS timeout",
            memory = memory,
        )
        assertTrue(secondFail.shouldSwitch)
        assertTrue(memory.isMarkedBad("MCI", "VEC-28"))
        assertNotNull(secondFail.event)
        assertTrue(secondFail.event!!.isWarning)

        val memoryForDrop = FakeVectorMemoryStore(mapOf("MCI" to listOf("VEC-25")))
        val dropVec = VectorCatalog.findById("VEC-25")
        val dropDecision = DirectVectorSelector.evaluateRuntimeFailure(
            carrier = "MCI",
            carrierLabel = "همراه اول (MCI)",
            currentVector = dropVec,
            consecutiveFailures = 0,
            isDrop = true,
            detail = "core stopped",
            memory = memoryForDrop,
        )
        assertTrue(dropDecision.shouldSwitch)
        assertTrue(memoryForDrop.isMarkedBad("MCI", "VEC-25"))
        assertTrue(dropDecision.reasonFa!!.contains("قطع اتصال"))
    }

    @Test
    fun allActiveCatalogVectorsProduceValidFinalmaskJson() {
        val active = DirectVectorSelector.activeCatalog()
        assertTrue(active.isNotEmpty())
        for (vec: BypassVector in active) {
            val json = DirectVectorFinalMask.toFinalmaskJson(vec)
            assertTrue("Expected fragment json for ${vec.vectorId}", json.contains("\"type\":\"fragment\""))
        }
        assertEquals("", DirectVectorFinalMask.toFinalmaskJson(VectorCatalog.findById("VEC-00")))
    }
}

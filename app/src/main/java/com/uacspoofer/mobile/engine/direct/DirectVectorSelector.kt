package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.dpi.BypassVector
import com.uacspoofer.mobile.engine.direct.dpi.VectorCatalog
import kotlin.random.Random

data class VectorProbeOutcome(
    val success: Boolean,
    val latencyMs: Int = 0,
    val detail: String = "",
)

interface VectorMemoryStore {
    fun rememberedVectors(carrier: String): List<String>
    fun isMarkedBad(carrier: String, vectorId: String): Boolean
    fun recordSuccess(carrier: String, vectorId: String, latencyMs: Int)
    fun recordFailure(carrier: String, vectorId: String)
    fun markBad(carrier: String, vectorId: String)
}

fun interface TlsVectorProber {
    suspend fun probe(vector: BypassVector, timeoutMs: Long): VectorProbeOutcome
}

data class VectorSelectionEvent(
    val vectorId: String,
    val codeName: String,
    val messageFa: String,
    val isWarning: Boolean = false,
)

data class VectorSelectionResult(
    val vector: BypassVector,
    val fromMemory: Boolean,
    val verifiedByProbe: Boolean,
    val latencyMs: Int = 0,
    val switchReasonFa: String? = null,
    val events: List<VectorSelectionEvent> = emptyList(),
)

data class RuntimeFailureDecision(
    val shouldSwitch: Boolean,
    val updatedFailures: Int,
    val reasonFa: String? = null,
    val event: VectorSelectionEvent? = null,
)

object DirectVectorSelector {
    const val DEFAULT_PROBE_TIMEOUT_MS = 5_000L
    const val DEFAULT_MAX_RANDOM_ATTEMPTS = 4
    const val FAILURES_TO_MARK_BAD = 2

    fun activeCatalog(all: List<BypassVector> = VectorCatalog.VECTOR_REGISTRY): List<BypassVector> =
        all.filter { !it.family.equals("DIRECT", ignoreCase = true) }

    suspend fun selectVector(
        carrier: String,
        carrierLabel: String = carrier,
        excludedVectorIds: Set<String> = emptySet(),
        prober: TlsVectorProber,
        memory: VectorMemoryStore,
        catalog: List<BypassVector> = activeCatalog(),
        maxRandomAttempts: Int = DEFAULT_MAX_RANDOM_ATTEMPTS,
        probeTimeoutMs: Long = DEFAULT_PROBE_TIMEOUT_MS,
        failuresToMarkBad: Int = FAILURES_TO_MARK_BAD,
        random: Random = Random.Default,
    ): VectorSelectionResult {
        require(catalog.isNotEmpty()) { "BypassVector catalog must not be empty" }
        val byId = catalog.associateBy { it.vectorId }
        val events = mutableListOf<VectorSelectionEvent>()
        val triedIds = excludedVectorIds.toMutableSet()
        var lastSwitchReason: String? = null

        val remembered = memory.rememberedVectors(carrier)
            .filter { it !in triedIds && !memory.isMarkedBad(carrier, it) }
            .mapNotNull { byId[it] }

        for (vec in remembered) {
            triedIds += vec.vectorId
            var attempt = 0
            var lastDetail = ""
            while (attempt < failuresToMarkBad) {
                attempt++
                val outcome = prober.probe(vec, probeTimeoutMs)
                if (outcome.success) {
                    memory.recordSuccess(carrier, vec.vectorId, outcome.latencyMs)
                    val msg = if (attempt == 1) {
                        "بردار ${vec.vectorId} (${vec.codeName}) از حافظه شبکه $carrierLabel انتخاب و تأیید شد (${outcome.latencyMs}ms)."
                    } else {
                        "بردار ${vec.vectorId} (${vec.codeName}) از حافظه شبکه $carrierLabel در تلاش دوم تأیید شد (${outcome.latencyMs}ms)."
                    }
                    events += VectorSelectionEvent(vec.vectorId, vec.codeName, msg, isWarning = false)
                    return VectorSelectionResult(
                        vector = vec,
                        fromMemory = true,
                        verifiedByProbe = true,
                        latencyMs = outcome.latencyMs,
                        switchReasonFa = lastSwitchReason,
                        events = events,
                    )
                }
                lastDetail = outcome.detail
                memory.recordFailure(carrier, vec.vectorId)
            }

            memory.markBad(carrier, vec.vectorId)
            val reason = "دو بار شکست متوالی در تست هندشیک TLS" +
                if (lastDetail.isNotBlank()) " ($lastDetail)" else ""
            lastSwitchReason = reason
            events += VectorSelectionEvent(
                vectorId = vec.vectorId,
                codeName = vec.codeName,
                messageFa = "بردار ${vec.vectorId} (${vec.codeName}) روی شبکه $carrierLabel به دلیل $reason نامعتبر علامت‌گذاری شد و به بردار بعدی تغییر می‌یابد.",
                isWarning = true,
            )
        }

        val freshPool = catalog.filter { it.vectorId !in triedIds && !memory.isMarkedBad(carrier, it.vectorId) }
            .ifEmpty { catalog.filter { it.vectorId !in triedIds } }
            .ifEmpty { catalog }
        val candidates = freshPool.shuffled(random).take(maxRandomAttempts.coerceAtLeast(1))

        for (candidate in candidates) {
            val outcome = prober.probe(candidate, probeTimeoutMs)
            if (outcome.success) {
                memory.recordSuccess(carrier, candidate.vectorId, outcome.latencyMs)
                val msg = if (lastSwitchReason != null) {
                    "بردار ${candidate.vectorId} (${candidate.codeName}) روی شبکه $carrierLabel جایگزین شد (${outcome.latencyMs}ms)؛ دلیل تغییر: $lastSwitchReason."
                } else {
                    "بردار ${candidate.vectorId} (${candidate.codeName}) پس از تست موفق ۵ ثانیه‌ای TLS روی شبکه $carrierLabel انتخاب و در حافظه ذخیره شد (${outcome.latencyMs}ms)."
                }
                events += VectorSelectionEvent(candidate.vectorId, candidate.codeName, msg, isWarning = false)
                return VectorSelectionResult(
                    vector = candidate,
                    fromMemory = false,
                    verifiedByProbe = true,
                    latencyMs = outcome.latencyMs,
                    switchReasonFa = lastSwitchReason,
                    events = events,
                )
            }
            memory.recordFailure(carrier, candidate.vectorId)
            val failDetail = if (outcome.detail.isNotBlank()) " (${outcome.detail})" else ""
            lastSwitchReason = "عدم پاسخ در تست هندشیک TLS برای بردار ${candidate.vectorId}$failDetail"
        }

        val fallback = candidates.firstOrNull() ?: catalog.first()
        events += VectorSelectionEvent(
            vectorId = fallback.vectorId,
            codeName = fallback.codeName,
            messageFa = "هیچ‌یک از ${candidates.size} بردار تصادفی در تست ۵ ثانیه‌ای TLS روی شبکه $carrierLabel موفق نبود؛ استفاده موقت از بردار ${fallback.vectorId} (${fallback.codeName}).",
            isWarning = true,
        )
        return VectorSelectionResult(
            vector = fallback,
            fromMemory = false,
            verifiedByProbe = false,
            switchReasonFa = lastSwitchReason,
            events = events,
        )
    }

    fun evaluateRuntimeFailure(
        carrier: String,
        carrierLabel: String,
        currentVector: BypassVector,
        consecutiveFailures: Int,
        isDrop: Boolean,
        detail: String = "",
        memory: VectorMemoryStore,
        failuresToMarkBad: Int = FAILURES_TO_MARK_BAD,
    ): RuntimeFailureDecision {
        memory.recordFailure(carrier, currentVector.vectorId)
        val nextFailures = consecutiveFailures + 1
        if (!isDrop && nextFailures < failuresToMarkBad) {
            return RuntimeFailureDecision(
                shouldSwitch = false,
                updatedFailures = nextFailures,
            )
        }
        memory.markBad(carrier, currentVector.vectorId)
        val reason = if (isDrop) {
            "قطع اتصال فعال" + if (detail.isNotBlank()) " ($detail)" else ""
        } else {
            "دو بار شکست متوالی در بررسی اتصال" + if (detail.isNotBlank()) " ($detail)" else ""
        }
        val event = VectorSelectionEvent(
            vectorId = currentVector.vectorId,
            codeName = currentVector.codeName,
            messageFa = "بردار ${currentVector.vectorId} (${currentVector.codeName}) روی شبکه $carrierLabel به دلیل $reason نامعتبر علامت‌گذاری شد و تغییر می‌یابد.",
            isWarning = true,
        )
        return RuntimeFailureDecision(
            shouldSwitch = true,
            updatedFailures = 0,
            reasonFa = reason,
            event = event,
        )
    }
}

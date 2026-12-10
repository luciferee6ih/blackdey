package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.shape.NetworkRecipeMemory
import com.uacspoofer.mobile.engine.direct.shape.ShapeBook
import com.uacspoofer.mobile.engine.direct.shape.ShapeRecipe

data class ShapeProbeOutcome(
    val success: Boolean,
    val latencyMs: Int = 0,
    val detail: String = "",
)

fun interface TlsShapeProber {
    suspend fun probe(recipe: ShapeRecipe, timeoutMs: Long): ShapeProbeOutcome
}

data class ShapeSelectionEvent(
    val recipeId: String,
    val messageFa: String,
    val isWarning: Boolean = false,
)

data class ShapeSelectionResult(
    val recipe: ShapeRecipe,
    val fromMemory: Boolean,
    val verifiedByProbe: Boolean,
    val latencyMs: Int = 0,
    val events: List<ShapeSelectionEvent> = emptyList(),
)

object DirectShapeSelector {
    const val DEFAULT_PROBE_TIMEOUT_MS = 5_000L
    const val DEFAULT_MAX_PROBE_ATTEMPTS = 4

    suspend fun selectRecipe(
        networkKey: String,
        excludedRecipeIds: Set<String> = emptySet(),
        prober: TlsShapeProber,
        memory: NetworkRecipeMemory,
        catalog: List<ShapeRecipe> = ShapeBook.recipes,
        maxProbeAttempts: Int = DEFAULT_MAX_PROBE_ATTEMPTS,
        probeTimeoutMs: Long = DEFAULT_PROBE_TIMEOUT_MS,
    ): ShapeSelectionResult {
        require(catalog.isNotEmpty()) { "ShapeBook catalog must not be empty" }
        val byId = catalog.associateBy { it.id }
        val events = mutableListOf<ShapeSelectionEvent>()

        val rememberedId = memory.bestFor(networkKey)
        if (rememberedId != null && rememberedId !in excludedRecipeIds && !memory.isBad(networkKey, rememberedId)) {
            val remembered = byId[rememberedId]
            if (remembered != null) {
                events += ShapeSelectionEvent(
                    recipeId = remembered.id,
                    messageFa = "روش عبور ${remembered.id} (${remembered.labelFa}) از حافظه برای این شبکه انتخاب شد",
                    isWarning = false,
                )
                return ShapeSelectionResult(
                    recipe = remembered,
                    fromMemory = true,
                    verifiedByProbe = false,
                    events = events,
                )
            }
        }

        val freshPool = catalog.filter { it.id !in excludedRecipeIds && !memory.isBad(networkKey, it.id) }
            .ifEmpty { catalog.filter { it.id !in excludedRecipeIds } }
            .ifEmpty { catalog }
        val candidates = freshPool.take(maxProbeAttempts.coerceAtLeast(1))

        for (candidate in candidates) {
            val outcome = prober.probe(candidate, probeTimeoutMs)
            if (outcome.success) {
                memory.recordSuccess(networkKey, candidate.id)
                events += ShapeSelectionEvent(
                    recipeId = candidate.id,
                    messageFa = "روش عبور ${candidate.id} برای این شبکه انتخاب شد (${outcome.latencyMs}ms)",
                    isWarning = false,
                )
                return ShapeSelectionResult(
                    recipe = candidate,
                    fromMemory = false,
                    verifiedByProbe = true,
                    latencyMs = outcome.latencyMs,
                    events = events,
                )
            }
            memory.recordFailure(networkKey, candidate.id)
            val markedBad = memory.isBad(networkKey, candidate.id)
            events += ShapeSelectionEvent(
                recipeId = candidate.id,
                messageFa = if (markedBad) {
                    "روش عبور ${candidate.id} دو بار ناموفق بود و موقتاً کنار گذاشته شد"
                } else {
                    "تست TLS با روش عبور ${candidate.id} موفق نبود"
                },
                isWarning = true,
            )
        }

        val fallback = candidates.first()
        events += ShapeSelectionEvent(
            recipeId = fallback.id,
            messageFa = "روش عبور ${fallback.id} به‌عنوان گزینه پیش‌فرض انتخاب شد",
            isWarning = true,
        )
        return ShapeSelectionResult(
            recipe = fallback,
            fromMemory = false,
            verifiedByProbe = false,
            events = events,
        )
    }
}

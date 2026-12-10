package com.uacspoofer.mobile.engine.pow.sni

import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

data class SniStats(
    val sni: String,
    val successes: Double,
    val failures: Double,
    val lastUpdatedMs: Long,
)

data class RankedSni(
    val sni: String,
    val decayedSuccesses: Double,
    val decayedFailures: Double,
    val wilsonScore: Double,
)

data class SniCandidatePlan(
    val ordered: List<String>,
    val exploredSni: String?,
)

object SniRanker {
    const val DEFAULT_HALF_LIFE_MS: Long = 3L * 24L * 60L * 60L * 1000L
    const val DEFAULT_Z: Double = 1.96
    const val DEFAULT_EPSILON: Double = 0.15
    private const val MIN_EFFECTIVE_COUNT = 1e-6

    fun decayFactor(
        elapsedMs: Long,
        halfLifeMs: Long = DEFAULT_HALF_LIFE_MS,
    ): Double {
        if (elapsedMs <= 0L || halfLifeMs <= 0L) return 1.0
        return 0.5.pow(elapsedMs.toDouble() / halfLifeMs.toDouble())
    }

    fun decayCounts(
        successes: Double,
        failures: Double,
        lastUpdatedMs: Long,
        nowMs: Long,
        halfLifeMs: Long = DEFAULT_HALF_LIFE_MS,
    ): Pair<Double, Double> {
        val cleanSuccesses = successes.coerceAtLeast(0.0)
        val cleanFailures = failures.coerceAtLeast(0.0)
        if (lastUpdatedMs <= 0L || nowMs <= lastUpdatedMs) {
            return cleanSuccesses to cleanFailures
        }
        val factor = decayFactor(nowMs - lastUpdatedMs, halfLifeMs)
        return (cleanSuccesses * factor) to (cleanFailures * factor)
    }

    fun wilsonLowerBound(
        successes: Double,
        failures: Double,
        z: Double = DEFAULT_Z,
    ): Double {
        val s = successes.coerceAtLeast(0.0)
        val f = failures.coerceAtLeast(0.0)
        val n = s + f
        if (n <= 1e-9) return 0.0
        val p = (s / n).coerceIn(0.0, 1.0)
        val z2 = z * z
        val denominator = 1.0 + z2 / n
        val center = p + z2 / (2.0 * n)
        val varianceTerm = ((p * (1.0 - p) + z2 / (4.0 * n)) / n).coerceAtLeast(0.0)
        val margin = z * sqrt(varianceTerm)
        return ((center - margin) / denominator).coerceIn(0.0, 1.0)
    }

    fun rank(
        stats: Collection<SniStats>,
        nowMs: Long,
        halfLifeMs: Long = DEFAULT_HALF_LIFE_MS,
        z: Double = DEFAULT_Z,
    ): List<RankedSni> {
        if (stats.isEmpty()) return emptyList()
        return stats.asSequence()
            .mapNotNull { entry ->
                val cleanSni = entry.sni.trim().lowercase(Locale.US)
                if (cleanSni.isEmpty()) return@mapNotNull null
                val (decayedS, decayedF) = decayCounts(
                    successes = entry.successes,
                    failures = entry.failures,
                    lastUpdatedMs = entry.lastUpdatedMs,
                    nowMs = nowMs,
                    halfLifeMs = halfLifeMs,
                )
                RankedSni(
                    sni = cleanSni,
                    decayedSuccesses = decayedS,
                    decayedFailures = decayedF,
                    wilsonScore = wilsonLowerBound(decayedS, decayedF, z),
                )
            }
            .sortedWith(
                compareByDescending<RankedSni> { it.wilsonScore }
                    .thenByDescending { it.decayedSuccesses }
                    .thenBy { it.decayedFailures }
                    .thenBy { it.sni },
            )
            .toList()
    }

    fun planCandidates(
        customSnis: List<String> = emptyList(),
        localStats: Collection<SniStats> = emptyList(),
        globalStats: Collection<SniStats> = emptyList(),
        discoveryPool: List<String> = emptyList(),
        nowMs: Long = 0L,
        epsilon: Double = DEFAULT_EPSILON,
        random: Random = Random.Default,
        halfLifeMs: Long = DEFAULT_HALF_LIFE_MS,
        z: Double = DEFAULT_Z,
    ): SniCandidatePlan {
        val cleanCustom = normalizeDistinct(customSnis)
        val cleanPool = normalizeDistinct(discoveryPool)

        val localRanked = rank(localStats, nowMs = nowMs, halfLifeMs = halfLifeMs, z = z)
        val globalRanked = rank(globalStats, nowMs = nowMs, halfLifeMs = halfLifeMs, z = z)

        val testedLocally = localRanked
            .filter { (it.decayedSuccesses + it.decayedFailures) > MIN_EFFECTIVE_COUNT }
            .mapTo(HashSet()) { it.sni }

        val seen = HashSet<String>(cleanCustom.size + localRanked.size + globalRanked.size + cleanPool.size)
        val customOrdered = ArrayList<String>(cleanCustom.size)
        for (sni in cleanCustom) {
            if (seen.add(sni)) customOrdered.add(sni)
        }

        // (a) Learned winners on this network first (after user's manual entries).
        val localWinners = ArrayList<String>()
        val localWeak = ArrayList<RankedSni>()
        val localFailing = ArrayList<RankedSni>()
        for (item in localRanked) {
            if (item.sni in seen) continue
            if ((item.decayedSuccesses + item.decayedFailures) <= MIN_EFFECTIVE_COUNT) continue
            when {
                item.decayedSuccesses > MIN_EFFECTIVE_COUNT &&
                    item.decayedSuccesses >= item.decayedFailures -> {
                    seen.add(item.sni)
                    localWinners.add(item.sni)
                }
                item.decayedSuccesses > MIN_EFFECTIVE_COUNT -> {
                    localWeak.add(item)
                }
                else -> {
                    localFailing.add(item)
                }
            }
        }

        // (b) Winners from other networks (global prior) for candidates not yet tested locally.
        val globalWinners = ArrayList<String>()
        for (item in globalRanked) {
            if (item.sni in seen || item.sni in testedLocally) continue
            if (item.decayedSuccesses > MIN_EFFECTIVE_COUNT &&
                item.decayedSuccesses >= item.decayedFailures
            ) {
                seen.add(item.sni)
                globalWinners.add(item.sni)
            }
        }

        // (c) Untested candidates from the Cloudflare-verified discovery pool.
        val untestedPool = ArrayList<String>()
        for (sni in cleanPool) {
            if (sni in seen || sni in testedLocally) continue
            if (seen.add(sni)) {
                untestedPool.add(sni)
            }
        }

        // Last-resort fallbacks: locally weak/failing candidates.
        val fallbacks = ArrayList<String>(localWeak.size + localFailing.size)
        for (item in localWeak) {
            if (seen.add(item.sni)) fallbacks.add(item.sni)
        }
        val failingSorted = localFailing.sortedWith(
            compareBy<RankedSni> { it.decayedFailures }.thenBy { it.sni },
        )
        for (item in failingSorted) {
            if (seen.add(item.sni)) fallbacks.add(item.sni)
        }

        val base = ArrayList<String>(
            customOrdered.size + localWinners.size + globalWinners.size + untestedPool.size + fallbacks.size,
        )
        base.addAll(customOrdered)
        base.addAll(localWinners)
        base.addAll(globalWinners)
        base.addAll(untestedPool)
        base.addAll(fallbacks)

        val clampedEpsilon = epsilon.coerceIn(0.0, 1.0)
        var exploredSni: String? = null
        if (untestedPool.isNotEmpty() && clampedEpsilon > 0.0 && random.nextDouble() < clampedEpsilon) {
            val pick = untestedPool[random.nextInt(untestedPool.size)]
            exploredSni = pick
            base.remove(pick)
            val hasWinner = localWinners.isNotEmpty() || globalWinners.isNotEmpty()
            val leadCount = customOrdered.size + if (hasWinner) 1 else 0
            val insertAt = minOf(leadCount, base.size)
            base.add(insertAt, pick)
        }

        return SniCandidatePlan(
            ordered = base,
            exploredSni = exploredSni,
        )
    }

    private fun normalizeDistinct(items: List<String>): List<String> {
        if (items.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>(items.size)
        for (raw in items) {
            val clean = raw.trim().lowercase(Locale.US)
            if (clean.isNotEmpty()) out.add(clean)
        }
        return out.toList()
    }
}

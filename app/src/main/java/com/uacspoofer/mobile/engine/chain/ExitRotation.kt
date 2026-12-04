package com.uacspoofer.mobile.engine.chain

/**
 * Score of one exit (an inner attempt: a Psiphon strategy, a bridge batch, a server) from what it
 * did while connected: smoothed latency, smoothed throughput, when it last worked and how many
 * checks in a row it failed. Pure; [ExitPool] keeps one per attempt key.
 */
data class ExitScore(
    val key: String,
    val latencyMs: Long? = null,
    val kbps: Int? = null,
    val lastOkMs: Long = 0L,
    val failures: Int = 0,
) {
    /** Higher is better. Unmeasured exits sit in the middle so they get their turn. */
    fun value(nowMs: Long): Double {
        val speed = kbps?.let { kotlin.math.ln(1.0 + it.coerceAtLeast(0)) } ?: UNKNOWN_SPEED
        val delay = latencyMs?.let { it.coerceIn(1, 30_000) / 1_000.0 } ?: UNKNOWN_DELAY
        val ageH = if (lastOkMs <= 0L) 48.0 else ((nowMs - lastOkMs).coerceAtLeast(0) / 3_600_000.0)
        return speed - delay - 0.05 * ageH.coerceAtMost(48.0) - 3.0 * failures.coerceAtMost(5)
    }

    private companion object {
        val UNKNOWN_SPEED = kotlin.math.ln(1.0 + 300)
        const val UNKNOWN_DELAY = 1.5
    }
}

/** The scored pool of exits for one engine. Pure: the store encodes and decodes it. */
data class ExitPool(val scores: Map<String, ExitScore> = emptyMap()) {

    fun recordCheck(key: String, latencyMs: Long?, kbps: Int?, nowMs: Long): ExitPool {
        val old = scores[key] ?: ExitScore(key)
        val ok = latencyMs != null
        val next = if (ok) {
            old.copy(
                latencyMs = smooth(old.latencyMs, latencyMs),
                kbps = if (kbps == null) old.kbps else smooth(old.kbps?.toLong(), kbps.toLong())?.toInt(),
                lastOkMs = nowMs,
                failures = 0,
            )
        } else {
            old.copy(failures = old.failures + 1)
        }
        return copy(scores = (scores + (key to next)).trim())
    }

    fun recordFailure(key: String): ExitPool {
        val old = scores[key] ?: ExitScore(key)
        return copy(scores = (scores + (key to old.copy(failures = old.failures + 1))).trim())
    }

    /**
     * The order to try [attempts] when swapping away from [current]: best score first, exits with a
     * recent Iranian exit ([bad]) last, [current] left out.
     */
    fun ranked(attempts: List<InnerAttempt>, bad: Set<String>, current: String, nowMs: Long): List<InnerAttempt> {
        val others = attempts.distinctBy { it.key }.filter { it.key != current }
        val (badOnes, good) = others.partition { it.key in bad }
        return good.sortedByDescending { scores[it.key]?.value(nowMs) ?: ExitScore(it.key).value(nowMs) } + badOnes
    }

    fun encode(): String = buildString {
        append("p1")
        scores.values.forEach { s ->
            append('|').append(s.key.replace('|', '_').replace(';', '_'))
                .append(';').append(s.latencyMs ?: -1)
                .append(';').append(s.kbps ?: -1)
                .append(';').append(s.lastOkMs)
                .append(';').append(s.failures)
        }
    }

    private fun Map<String, ExitScore>.trim(): Map<String, ExitScore> =
        if (size <= MAX) this else values.sortedByDescending { it.lastOkMs }.take(MAX).associateBy { it.key }

    companion object {
        const val MAX = 48

        private fun smooth(old: Long?, new: Long?): Long? = when {
            new == null -> old
            old == null -> new
            else -> (old * 0.6 + new * 0.4).toLong()
        }

        fun decode(raw: String?): ExitPool {
            val parts = raw?.split('|') ?: return ExitPool()
            if (parts.firstOrNull() != "p1") return ExitPool()
            val scores = parts.drop(1).mapNotNull { p ->
                val f = p.split(';')
                if (f.size != 5 || f[0].isEmpty()) return@mapNotNull null
                ExitScore(
                    key = f[0],
                    latencyMs = f[1].toLongOrNull()?.takeIf { it >= 0 },
                    kbps = f[2].toIntOrNull()?.takeIf { it >= 0 },
                    lastOkMs = f[3].toLongOrNull() ?: 0L,
                    failures = f[4].toIntOrNull() ?: 0,
                )
            }
            return ExitPool(scores.associateBy { it.key })
        }
    }
}

/**
 * When to swap the exit: throughput under [lowKbps] for [lowChecks] checks in a row (a failed
 * check counts as low), at most once per [cooldownMs] and at most [maxPerSession] times per
 * connection, so a line that is slow everywhere does not keep churning exits.
 */
class RotationDecider(
    private val lowKbps: Int = LOW_KBPS,
    private val lowChecks: Int = LOW_CHECKS,
    private val cooldownMs: Long = COOLDOWN_MS,
    private val maxPerSession: Int = MAX_PER_SESSION,
) {
    private var lowInRow = 0
    private var lastRotationMs = Long.MIN_VALUE / 2
    var rotations = 0
        private set

    /** Feeds one check; true when the exit should be swapped now. */
    fun observe(kbps: Int?, nowMs: Long): Boolean {
        lowInRow = if (kbps == null || kbps < lowKbps) lowInRow + 1 else 0
        if (lowInRow < lowChecks) return false
        if (rotations >= maxPerSession) return false
        if (nowMs - lastRotationMs < cooldownMs) return false
        return true
    }

    /** Called once a swap was attempted (whether or not it found a better exit). */
    fun rotated(nowMs: Long) {
        rotations++
        lastRotationMs = nowMs
        lowInRow = 0
    }

    companion object {
        /** Below this a page barely loads; tor over a bridge usually stays above it. */
        const val LOW_KBPS = 120
        const val LOW_CHECKS = 3
        const val COOLDOWN_MS = 3 * 60_000L
        const val MAX_PER_SESSION = 6
    }
}

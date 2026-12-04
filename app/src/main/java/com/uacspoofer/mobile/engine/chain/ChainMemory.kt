package com.uacspoofer.mobile.engine.chain

/**
 * What a chain engine remembers between connects: attempts whose exit was in Iran (tried last
 * until [BAD_TTL_MS] has passed, then tried again in turn) and the attempt that last worked
 * (tried first). Pure; [ChainStore] keeps it in the app's preferences as [encode] writes it.
 */
data class ChainMemory(
    val badSince: Map<String, Long> = emptyMap(),
    val lastGood: String = "",
) {
    fun bad(nowMs: Long): Set<String> = badSince.filterValues { nowMs - it in 0 until BAD_TTL_MS }.keys

    fun markBad(key: String, nowMs: Long): ChainMemory =
        copy(badSince = (badSince + (key to nowMs)).prune(nowMs), lastGood = if (lastGood == key) "" else lastGood)

    fun markGood(key: String, nowMs: Long): ChainMemory =
        copy(badSince = (badSince - key).prune(nowMs), lastGood = key)

    fun encode(): String = buildString {
        append("v1|").append(lastGood.clean())
        badSince.forEach { (k, at) -> append('|').append(k.clean()).append('=').append(at) }
    }

    private fun Map<String, Long>.prune(nowMs: Long): Map<String, Long> =
        filterValues { nowMs - it in 0 until BAD_TTL_MS }.entries.sortedByDescending { it.value }
            .take(MAX_BAD).associate { it.key to it.value }

    companion object {
        /** A bad exit is a property of the server at that time; after this it gets another chance. */
        const val BAD_TTL_MS = 12L * 60 * 60 * 1000
        const val MAX_BAD = 64

        fun decode(raw: String?): ChainMemory {
            val parts = raw?.split('|') ?: return ChainMemory()
            if (parts.firstOrNull() != "v1") return ChainMemory()
            val lastGood = parts.getOrNull(1).orEmpty()
            val bad = parts.drop(2).mapNotNull { p ->
                val at = p.substringAfterLast('=', "").toLongOrNull() ?: return@mapNotNull null
                val key = p.substringBeforeLast('=')
                if (key.isEmpty()) null else key to at
            }.toMap()
            return ChainMemory(bad, lastGood)
        }

        private fun String.clean() = replace('|', '_').replace('=', '_')
    }
}

object ChainOrder {
    /**
     * The order a connect tries [attempts]: the one that last worked first (unless its exit has
     * since been bad), then the rest in their own order, attempts with a recent Iranian exit last.
     * At most [max].
     */
    fun order(attempts: List<InnerAttempt>, bad: Set<String>, lastGood: String, max: Int): List<InnerAttempt> {
        val unique = attempts.distinctBy { it.key }
        val good = unique.filter { it.key !in bad }
        val first = good.filter { it.key == lastGood }
        return (first + good.filter { it.key != lastGood } + unique.filter { it.key in bad }).take(max.coerceAtLeast(0))
    }
}

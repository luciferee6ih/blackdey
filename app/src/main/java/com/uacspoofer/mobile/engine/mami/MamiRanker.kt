package com.uacspoofer.mobile.engine.mami

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Ranks catalog servers fastest-first by a real probe, with failure memory:
 * a server that fails twice in a row is dropped until the next catalog refresh.
 * Pure logic; the prober is injected so tests need no network.
 */
class MamiRanker(
    private val maxConcurrent: Int = 8,
    private val prober: suspend (String) -> Long?, // returns latency ms, or null on failure
) {
    private val failures = HashMap<String, Int>()

    data class Ranked(val link: String, val latencyMs: Long)

    @Synchronized private fun fail(link: String): Int = (failures[link] ?: 0).plus(1).also { failures[link] = it }
    @Synchronized private fun ok(link: String) { failures.remove(link) }
    @Synchronized fun failureCount(link: String): Int = failures[link] ?: 0
    @Synchronized fun reset() = failures.clear()

    suspend fun rank(links: List<String>): List<Ranked> = coroutineScope {
        val gate = Semaphore(maxConcurrent.coerceAtLeast(1))
        val candidates = links.distinct().filter { failureCount(it) < 2 }
        candidates.map { link ->
            async {
                gate.withPermit {
                    val ms = runCatching { prober(link) }.getOrNull()
                    if (ms == null) { fail(link); null } else { ok(link); Ranked(link, ms) }
                }
            }
        }.awaitAll().filterNotNull().sortedBy { it.latencyMs }
    }
}

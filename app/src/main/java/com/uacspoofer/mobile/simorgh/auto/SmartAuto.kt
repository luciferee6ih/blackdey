package com.uacspoofer.mobile.simorgh.auto

import com.uacspoofer.mobile.engine.EngineMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How an engine has done on this device over time: connects, failures and a smoothed latency.
 * Smart Auto orders the engines by [score] when "learn the order" is on.
 */
data class EngineStats(val ok: Int = 0, val fail: Int = 0, val latencyMs: Long? = null) {
    val attempts: Int get() = ok + fail

    fun record(success: Boolean, latency: Long?): EngineStats {
        // Old outcomes fade: past MAX_COUNT both counts are halved so the order can change again.
        var o = ok + if (success) 1 else 0
        var f = fail + if (success) 0 else 1
        if (o + f > MAX_COUNT) { o /= 2; f /= 2 }
        val lat = when {
            !success || latency == null || latency < 0 -> latencyMs
            latencyMs == null -> latency
            else -> (latencyMs * 7 + latency * 3) / 10
        }
        return EngineStats(o, f, lat)
    }

    /**
     * 0..1, higher first. Success rate with a neutral prior (an engine never tried scores 0.5),
     * minus up to 0.25 for latency (0 at 300 ms or less, full at 3 s or more).
     */
    fun score(): Double {
        val rate = (ok + 1.0) / (attempts + 2.0)
        val lat = latencyMs ?: return rate
        val penalty = ((lat - 300.0) / 2700.0).coerceIn(0.0, 1.0) * 0.25
        return rate - penalty
    }

    companion object {
        const val MAX_COUNT = 40
    }
}

object SmartAutoOrder {
    /** Engines with fewer attempts than this keep the user's place; learning moves only the rest. */
    const val MIN_ATTEMPTS = 3

    /**
     * The user's order re-ranked by learned score. Engines with too few attempts keep their slot;
     * engines with enough history are sorted among the slots they hold, best first, ties in the
     * user's order. So an engine the user put first is never pushed behind an untried one.
     */
    fun learned(order: List<EngineMode>, stats: Map<EngineMode, EngineStats>): List<EngineMode> {
        val known = order.filter { (stats[it]?.attempts ?: 0) >= MIN_ATTEMPTS }
        if (known.size < 2) return order
        val ranked = known.sortedWith(
            compareByDescending<EngineMode> { stats.getValue(it).score() }.thenBy { order.indexOf(it) },
        ).iterator()
        return order.map { if (it in known) ranked.next() else it }
    }

    /** `id:ok:fail:ms;...`; latency -1 when unknown. Unknown ids are skipped on read. */
    fun encode(stats: Map<EngineMode, EngineStats>): String =
        stats.entries.joinToString(";") { (m, s) -> "${m.id}:${s.ok}:${s.fail}:${s.latencyMs ?: -1}" }

    fun decode(raw: String?): Map<EngineMode, EngineStats> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(';').mapNotNull { part ->
            val f = part.split(':')
            if (f.size != 4) return@mapNotNull null
            val mode = EngineMode.byId(f[0]) ?: return@mapNotNull null
            val ok = f[1].toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
            val fail = f[2].toIntOrNull()?.coerceAtLeast(0) ?: return@mapNotNull null
            val ms = f[3].toLongOrNull()?.takeIf { it >= 0 }
            mode to EngineStats(ok, fail, ms)
        }.toMap()
    }
}

/** One engine's race result: it reached the internet through its own core and the exit is not IR. */
data class RaceWin(val mode: EngineMode, val latencyMs: Long?, val exitCountry: String?)

/** Brings one engine's core up on loopback without the VPN interface, checks it, and stops it. */
fun interface EngineProber {
    /** A [RaceWin] when the engine passed the real request and the exit check; null otherwise. */
    suspend fun probe(mode: EngineMode): RaceWin?
}

/**
 * Smart Auto's race: probes the candidates in parallel, at most [concurrency] at once, never two
 * of the same [group] together (two engines on one core binary share files and ports), and
 * returns the first that passes. The others are cancelled the moment one wins. Candidates start
 * in the order given, so the best-ranked engines get the first slots.
 */
class SmartAutoRace(
    private val prober: EngineProber,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    private val perEngineMs: Long = DEFAULT_PER_ENGINE_MS,
    private val group: (EngineMode) -> String = { it.id },
    private val onResult: (EngineMode, RaceWin?) -> Unit = { _, _ -> },
) {
    suspend fun race(candidates: List<EngineMode>): RaceWin? {
        if (candidates.isEmpty()) return null
        val winner = CompletableDeferred<RaceWin?>()
        val slots = Semaphore(concurrency.coerceAtLeast(1))
        val groupLocks = candidates.map(group).distinct().associateWith { Mutex() }
        return coroutineScope {
            val jobs = candidates.map { mode ->
                launch {
                    groupLocks.getValue(group(mode)).withLock {
                        if (winner.isCompleted) return@withLock
                        slots.withPermit {
                            if (winner.isCompleted) return@withPermit
                            val result = try {
                                withTimeoutOrNull(perEngineMs) { prober.probe(mode) }
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Throwable) {
                                null
                            }
                            onResult(mode, result)
                            if (result != null) winner.complete(result)
                        }
                    }
                }
            }
            launch {
                jobs.forEach { it.join() }
                winner.complete(null)
            }
            val result = winner.await()
            jobs.forEach { it.cancel() }
            coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
            result
        }
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
        const val DEFAULT_PER_ENGINE_MS = 90_000L
    }
}

/**
 * Auto's in-order tries: engines that need a minute or more just to come up (Psiphon, WARP +
 * Psiphon, Tor, Geph's first-run puzzle, ...) no longer sit in front of engines that connect in
 * seconds, unless this network already proved them (remembered winner or race winner at the
 * head). The user's order is kept inside each group.
 */
object AutoAttemptOrder {
    val SLOW_START: Set<EngineMode> = setOf(
        EngineMode.UAC_POW, EngineMode.GEPH, EngineMode.TOR_WEBTUNNEL,
        EngineMode.WARP_PSIPHON, EngineMode.DIRECT_PSIPHON, EngineMode.DIRECT_TOR,
        EngineMode.SNOWFLAKE, EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK,
    )

    fun fastFirst(plan: List<EngineMode>, keepHead: Boolean): List<EngineMode> {
        if (plan.size < 2) return plan
        val head = if (keepHead) listOf(plan.first()) else emptyList()
        val rest = plan.drop(head.size)
        val (slow, fast) = rest.partition { it in SLOW_START }
        return head + fast + slow
    }

    /**
     * The full in-order plan: [fastFirst], then engines that keep failing on this network
     * ([NetworkEngineBoard.demoteFailing]) go to the very back. The head is kept as it is.
     * [headProven] is true for a race winner, the remembered engine, or this network's best.
     */
    fun plan(raced: List<EngineMode>, headProven: Boolean, board: Map<EngineMode, NetEngineStat>): List<EngineMode> {
        val quick = fastFirst(raced, keepHead = headProven)
        if (quick.size < 2 || board.isEmpty()) return quick
        val head = if (headProven) listOf(quick.first()) else emptyList()
        return head + NetworkEngineBoard.demoteFailing(quick.drop(head.size), board)
    }
}

package com.uacspoofer.mobile.engine.outline

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.foxy.FoxyPing
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.LivePing
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Thrown when a key connects cleanly but exits inside Iran. */
internal class OutlineBadExitException(val countryCode: String = "IR") :
    IllegalStateException("exit country is $countryCode")

/**
 * Pure bounded-concurrency race helper: probes [items] using [slots] (or creating a semaphore of
 * [concurrency]), returns the first non-null winner immediately, cancels all siblings, and calls
 * [onDiscard] on any late/simultaneous winner so resources (such as a running core process) are
 * never leaked.
 */
object OutlineRace {
    suspend fun <T, R : Any> raceFirst(
        items: List<T>,
        concurrency: Int,
        slots: Semaphore? = null,
        probe: suspend (T) -> R?,
        onDiscard: (R) -> Unit = {},
    ): R? {
        if (items.isEmpty()) return null
        return coroutineScope {
            val winner = CompletableDeferred<R?>()
            val won = AtomicReference<R?>(null)
            val gate = slots ?: Semaphore(concurrency.coerceAtLeast(1))
            val jobs = items.map { item ->
                launch {
                    if (winner.isCompleted) return@launch
                    gate.withPermit {
                        if (winner.isCompleted) return@withPermit
                        val res = try {
                            probe(item)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Throwable) {
                            null
                        }
                        if (res != null) {
                            if (won.compareAndSet(null, res)) {
                                winner.complete(res)
                            } else {
                                onDiscard(res)
                            }
                        }
                    }
                }
            }
            val watcher = launch {
                jobs.forEach { it.join() }
                winner.complete(null)
            }
            try {
                val chosen = winner.await()
                watcher.cancel()
                jobs.forEach { it.cancel() }
                chosen
            } catch (c: CancellationException) {
                watcher.cancel()
                jobs.forEach { it.cancel() }
                won.getAndSet(null)?.let(onDiscard)
                throw c
            }
        }
    }
}

/** A running, verified Outline core ready to be attached to the VPN TUN / split listener. */
internal data class LiveOutlineWinner(
    val key: OutlineKey,
    val core: OutlineCore,
    val enginePort: Int,
    val latencyMs: Long,
    val exitCountry: String,
    val appliedPrefixId: String,
    val appliedPrefixLabel: String,
    val elapsedMs: Long,
)

/** Real probe outcome for the UI ping button and store updates. */
internal data class OutlineProbeOutcome(
    val key: OutlineKey,
    val ok: Boolean,
    val latencyMs: Long?,
    val exitCountry: String,
    val badExit: Boolean,
    val error: String,
    val appliedPrefixId: String = "",
    val appliedPrefixLabel: String = "",
)

/**
 * Real connectivity probes for Outline keys:
 *  1. Fast cancellable TCP check (3.5s) drops dead/firewalled servers before spawning a core;
 *  2. Spawns `liboutline.so` on a free loopback port under a shared core semaphore (max 4 total
 *     concurrent cores across both server racing and prefix fallbacks);
 *  3. When a key has no explicit `prefix=`, is eligible for auto-fallback (built-in pool or
 *     previously verified working key), and TCP succeeded but Shadowsocks traffic was dropped
 *     by DPI, probes common client prefixes and remembers the winner per network.
 */
internal object OutlineProbe {
    const val MAX_CONCURRENT_CORES = 4
    const val CONNECT_CONCURRENCY = MAX_CONCURRENT_CORES
    const val UI_PING_CONCURRENCY = MAX_CONCURRENT_CORES
    const val FAST_TCP_TIMEOUT_MS = 3_500
    const val FAST_LISTEN_BUDGET_MS = 3_500L
    const val FAST_REACH_BUDGET_MS = 5_000L
    const val FAST_HTTP_PROBE_MS = 5_000
    const val FALLBACK_HTTP_PROBE_MS = 4_500
    const val FAST_EXIT_CHECK_MS = 5_000

    /**
     * Races [candidates] in parallel (at most [concurrency] total `liboutline.so` cores in flight
     * across both server probes and prefix fallbacks) and returns the first working non-IR server
     * with its `OutlineCore` kept alive.
     */
    suspend fun raceConnect(
        context: Context,
        candidates: List<OutlineKey>,
        store: OutlineStore,
        networkKey: String?,
        concurrency: Int = CONNECT_CONCURRENCY,
        maxAutoPrefixes: Int = OutlinePrefixPreset.ALL.size,
        onTrying: (OutlineKey) -> Unit = {},
        onCoreExit: (Int) -> Unit = {},
    ): LiveOutlineWinner? = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) return@withContext null
        val prefixStore = OutlinePrefixStore.get(context)
        val total = candidates.size
        val index = AtomicInteger(0)
        val coreGate = Semaphore(concurrency.coerceIn(1, MAX_CONCURRENT_CORES))
        OutlineRace.raceFirst(
            items = candidates,
            concurrency = concurrency,
            slots = null,
            probe = { planned ->
                val n = index.incrementAndGet()
                val tag = "$n/$total ${planned.name}${if (OutlinePool.isPool(planned.id)) " (built-in)" else ""}"
                onTrying(planned)
                try {
                    val win = probeLive(
                        context = context,
                        store = store,
                        prefixStore = prefixStore,
                        initialKey = planned,
                        networkKey = networkKey,
                        tag = tag,
                        coreGate = coreGate,
                        maxAutoPrefixes = maxAutoPrefixes,
                        quietCore = true,
                        onCoreExit = onCoreExit,
                    )
                    if (win.appliedPrefixId.isNotEmpty() && win.appliedPrefixId != OutlinePrefixPolicy.EXPLICIT_ID) {
                        prefixStore.recordWinner(networkKey, win.appliedPrefixId)
                    }
                    win
                } catch (c: CancellationException) {
                    throw c
                } catch (error: Throwable) {
                    val bad = error is OutlineBadExitException
                    val reason = error.message.orEmpty().take(160)
                    AppLogRepository.warning(
                        LogSource.SERVICE,
                        if (bad) "[OUTLINE] $tag failed: exit is in Iran; marked bad"
                        else "[OUTLINE] $tag failed: $reason",
                    )
                    runCatching {
                        store.recordResult(
                            planned.id,
                            OutlineResult(
                                ok = false,
                                latencyMs = null,
                                atMs = System.currentTimeMillis(),
                                error = reason,
                                exitCountry = if (bad) "IR" else "",
                                badExit = bad,
                            ),
                        )
                    }
                    null
                }
            },
            onDiscard = { extra ->
                runCatching { extra.core.stop() }
            },
        )
    }

    /**
     * Connects and verifies a single key. All spawned `liboutline.so` cores acquire a permit from
     * [coreGate] so total simultaneous cores never exceed [MAX_CONCURRENT_CORES].
     */
    suspend fun probeLive(
        context: Context,
        store: OutlineStore,
        prefixStore: OutlinePrefixStore,
        initialKey: OutlineKey,
        networkKey: String?,
        tag: String,
        coreGate: Semaphore = Semaphore(MAX_CONCURRENT_CORES),
        maxAutoPrefixes: Int = OutlinePrefixPreset.ALL.size,
        quietCore: Boolean = false,
        onCoreExit: (Int) -> Unit = {},
    ): LiveOutlineWinner = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val started = SystemClock.elapsedRealtime()
        val key = refreshDynamic(store, initialKey, tag)
        val ip = resolveServer(key)
        val tcpMs = tcpReachableCancellable(ip, key.port, FAST_TCP_TIMEOUT_MS)
            ?: throw IllegalStateException("server did not accept TCP in ${FAST_TCP_TIMEOUT_MS / 1000.0}s")
        AppLogRepository.info(
            LogSource.SERVICE,
            "[OUTLINE] $tag TCP ok (${tcpMs}ms) ${OutlineConnectionCoordinator.maskHost(ip)}:${key.port} ${key.method} explicitPrefix=${key.prefix != null}",
        )

        val priorResult = store.snapshot().results[key.id]
        val plan = OutlinePrefixPolicy.planFor(
            key = key,
            networkKey = networkKey,
            memory = prefixStore.snapshot(),
            priorResult = priorResult,
            maxAutoPresets = maxAutoPrefixes,
        )
        val primary = plan.first()
        val primaryAttempt = try {
            coreGate.withPermit {
                tryPrefixLive(
                    context = context,
                    key = key,
                    ip = ip,
                    candidate = primary,
                    httpTimeoutMs = FAST_HTTP_PROBE_MS,
                    quietCore = quietCore,
                    startedAt = started,
                    onCoreExit = onCoreExit,
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (bad: OutlineBadExitException) {
            throw bad
        } catch (primaryError: Throwable) {
            val fallbacks = plan.drop(1)
            if (fallbacks.isEmpty()) throw primaryError
            AppLogRepository.info(
                LogSource.SERVICE,
                "[OUTLINE] $tag primary (${primary.label}) dropped; testing ${fallbacks.size} prefix(es)",
            )
            var badExitSeen: OutlineBadExitException? = null
            val fallbackWin = OutlineRace.raceFirst(
                items = fallbacks,
                concurrency = MAX_CONCURRENT_CORES,
                slots = coreGate,
                probe = { cand ->
                    try {
                        tryPrefixLive(
                            context = context,
                            key = key,
                            ip = ip,
                            candidate = cand,
                            httpTimeoutMs = FALLBACK_HTTP_PROBE_MS,
                            quietCore = true,
                            startedAt = started,
                            onCoreExit = onCoreExit,
                        )
                    } catch (c: CancellationException) {
                        throw c
                    } catch (bad: OutlineBadExitException) {
                        badExitSeen = bad
                        null
                    } catch (_: Throwable) {
                        null
                    }
                },
                onDiscard = { extra -> runCatching { extra.core.stop() } },
            )
            if (fallbackWin != null) {
                AppLogRepository.info(
                    LogSource.SERVICE,
                    "[OUTLINE] $tag auto-prefix matched: ${fallbackWin.appliedPrefixLabel} (${fallbackWin.latencyMs}ms)",
                )
                return@withContext fallbackWin
            }
            badExitSeen?.let { throw it }
            throw primaryError
        }
        primaryAttempt
    }

    /**
     * Real ping for the Outline UI page: measures [keys] in parallel while capping total
     * simultaneous `liboutline.so` cores at [concurrency] (<= [MAX_CONCURRENT_CORES]).
     */
    suspend fun measureKeys(
        context: Context,
        keys: List<OutlineKey>,
        concurrency: Int = UI_PING_CONCURRENCY,
        onProgress: (done: Int, total: Int, outcome: OutlineProbeOutcome) -> Unit = { _, _, _ -> },
    ): List<OutlineProbeOutcome> = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext emptyList()
        val app = context.applicationContext
        val store = OutlineStore.get(app)
        val prefixStore = OutlinePrefixStore.get(app)
        val networkKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull()
        val total = keys.size
        val done = AtomicInteger(0)
        val coreGate = Semaphore(concurrency.coerceIn(1, MAX_CONCURRENT_CORES))
        val results = ArrayList<OutlineProbeOutcome>(total)
        val resultsLock = Any()

        coroutineScope {
            keys.mapIndexed { idx, key ->
                launch {
                    coroutineContext.ensureActive()
                    val tag = "ping ${idx + 1}/$total ${key.name}"
                    val outcome = try {
                        val win = probeLive(
                            context = app,
                            store = store,
                            prefixStore = prefixStore,
                            initialKey = key,
                            networkKey = networkKey,
                            tag = tag,
                            coreGate = coreGate,
                            maxAutoPrefixes = OutlinePrefixPreset.ALL.size,
                            quietCore = true,
                        )
                        try {
                            if (win.appliedPrefixId.isNotEmpty() && win.appliedPrefixId != OutlinePrefixPolicy.EXPLICIT_ID) {
                                prefixStore.recordWinner(networkKey, win.appliedPrefixId)
                            }
                            OutlineProbeOutcome(
                                key = win.key,
                                ok = true,
                                latencyMs = win.latencyMs,
                                exitCountry = win.exitCountry,
                                badExit = false,
                                error = "",
                                appliedPrefixId = win.appliedPrefixId,
                                appliedPrefixLabel = win.appliedPrefixLabel,
                            )
                        } finally {
                            withContext(NonCancellable) { runCatching { win.core.stop() } }
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (error: Throwable) {
                        val bad = error is OutlineBadExitException
                        OutlineProbeOutcome(
                            key = key,
                            ok = false,
                            latencyMs = null,
                            exitCountry = if (bad) "IR" else "",
                            badExit = bad,
                            error = error.message.orEmpty().take(160),
                        )
                    }
                    val applied = if (outcome.ok && outcome.appliedPrefixId != OutlinePrefixPolicy.EXPLICIT_ID &&
                        outcome.appliedPrefixId != OutlinePrefixPreset.NONE.id
                    ) outcome.appliedPrefixLabel else ""
                    runCatching {
                        store.recordResult(
                            outcome.key.id,
                            OutlineResult(
                                ok = outcome.ok,
                                latencyMs = outcome.latencyMs,
                                atMs = System.currentTimeMillis(),
                                error = outcome.error,
                                exitCountry = outcome.exitCountry,
                                badExit = outcome.badExit,
                                appliedPrefix = applied,
                            ),
                        )
                    }
                    synchronized(resultsLock) { results += outcome }
                    onProgress(done.incrementAndGet(), total, outcome)
                }
            }.forEach { it.join() }
        }
        results
    }

    private suspend fun tryPrefixLive(
        context: Context,
        key: OutlineKey,
        ip: String,
        candidate: OutlinePrefixCandidate,
        httpTimeoutMs: Int,
        quietCore: Boolean,
        startedAt: Long,
        onCoreExit: (Int) -> Unit,
    ): LiveOutlineWinner {
        val job = coroutineContext
        val effectiveKey = if (candidate.prefix == key.prefix) key else key.copy(prefix = candidate.prefix)
        val enginePort = WgProbe.freePort()
        val core = OutlineCore.start(context, effectiveKey.runtimeJson(enginePort, ip), quiet = quietCore, onExit = onCoreExit)
        try {
            if (!core.awaitListening(FAST_LISTEN_BUDGET_MS) { !job.isActive }) {
                throw IllegalStateException("core did not start: ${core.lastError ?: "no answer"}")
            }
            when (val reach = core.awaitReach(FAST_REACH_BUDGET_MS) { !job.isActive }) {
                is OutlineCore.Reach.Failed -> throw IllegalStateException("server did not accept TCP (${reach.reason})")
                null -> throw IllegalStateException(
                    core.lastError?.let { "core: $it" } ?: "no TCP answer in ${FAST_REACH_BUDGET_MS / 1000}s",
                )
                is OutlineCore.Reach.Ok -> Unit
            }
            coroutineContext.ensureActive()
            val latency = LivePing.measure("127.0.0.1", enginePort, httpTimeoutMs)
                ?: throw IllegalStateException("no answer through server (wrong secret, DPI block, or server down)")
            coroutineContext.ensureActive()
            val exit = OutlineExitCheck.lookup(enginePort, FAST_EXIT_CHECK_MS)
            val exitCountry = exit?.countryCode.orEmpty()
            if (OutlineExitCheck.isBad(exit)) {
                throw OutlineBadExitException(exitCountry.ifBlank { "IR" })
            }
            return LiveOutlineWinner(
                key = effectiveKey,
                core = core,
                enginePort = enginePort,
                latencyMs = latency,
                exitCountry = exitCountry,
                appliedPrefixId = candidate.id,
                appliedPrefixLabel = candidate.label,
                elapsedMs = SystemClock.elapsedRealtime() - startedAt,
            )
        } catch (t: Throwable) {
            withContext(NonCancellable) { runCatching { core.stop() } }
            throw t
        }
    }

    private fun refreshDynamic(store: OutlineStore, key: OutlineKey, tag: String): OutlineKey {
        val url = key.dynamicUrl ?: return key
        return runCatching { OutlineDynamicKey.fetch(url, key.name) }
            .onSuccess { fresh ->
                val moved = fresh.endpoint != key.endpoint || fresh.secret != key.secret || fresh.method != key.method
                AppLogRepository.info(LogSource.SERVICE, "[OUTLINE] $tag dynamic key fetched${if (moved) " (server changed)" else ""}")
                runCatching { store.replace(fresh) }
            }
            .onFailure {
                AppLogRepository.warning(
                    LogSource.SERVICE,
                    "[OUTLINE] $tag dynamic key not fetched (${it.message.orEmpty().take(120)}); using last copy",
                )
            }
            .getOrDefault(key)
    }

    private suspend fun resolveServer(key: OutlineKey): String {
        val host = key.host.removeSurrounding("[", "]")
        if (OutlineConnectionCoordinator.isIpLiteral(host)) return host
        return FoxyPing.resolve(host)?.hostAddress ?: throw IllegalStateException("could not resolve server name")
    }

    /** Fast TCP pre-check that aborts immediately when the owning coroutine is cancelled. */
    internal suspend fun tcpReachableCancellable(ip: String, port: Int, timeoutMs: Int): Long? {
        val socket = Socket()
        val handle = coroutineContext[Job]?.invokeOnCompletion { runCatching { socket.close() } }
        return try {
            val t0 = SystemClock.elapsedRealtime()
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        } catch (_: Throwable) {
            null
        } finally {
            handle?.dispose()
            runCatching { socket.close() }
        }
    }
}


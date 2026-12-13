package com.uacspoofer.mobile.simorgh.auto

import android.content.Context
import androidx.compose.runtime.Immutable
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.core.VpnController
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.engine.wireguard.WgTunnelStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.simorgh.flux.FailReason
import com.uacspoofer.mobile.simorgh.flux.FluxPicker
import com.uacspoofer.mobile.simorgh.flux.FluxRoute
import com.uacspoofer.mobile.simorgh.flux.FluxStore
import com.uacspoofer.mobile.vpn.LivePing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Immutable
data class AutoProgress(
    val active: Boolean = false,
    val engine: EngineMode? = null,
    val index: Int = 0,
    val total: Int = 0,
)

/**
 * Auto: tries the engines the user included, in their order, the engine that last
 * connected on this network first. Pure orchestration over the normal connect path:
 * select engine, start service, wait for CONNECTED or a failure, stop, next. Engine
 * code is untouched. Inside Xray, Flux (simorgh/flux) picks which configs to
 * try for this network, country and IP version, and fails over between them.
 */
object AutoConnector {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.uacspoofer.mobile.logging.SafeCoroutines.handler)
    private val mutable = MutableStateFlow(AutoProgress())
    val progress: StateFlow<AutoProgress> = mutable.asStateFlow()
    private var job: Job? = null

    /** Next connect uses exactly the selected engine (user picked a specific server). */
    @Volatile var bypassOnce: Boolean = false

    fun shouldHandle(context: Context): Boolean {
        if (bypassOnce) {
            bypassOnce = false
            return false
        }
        return job?.isActive != true && AutoEngineStore.get(context).snapshot().enabled
    }

    fun running(): Boolean = job?.isActive == true

    @Volatile private var attemptDeadlineMs = 0L

    /**
     * Time left of the attempt Auto is running now, for engines that split their own work across
     * that budget (Firefox VPN's anti-filter methods). Null outside Auto.
     */
    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long? =
        if (!running() || attemptDeadlineMs == 0L) null else (attemptDeadlineMs - nowMs).coerceAtLeast(0L)

    /**
     * A config that did not answer the pre-connect race still gets a real attempt, just a shorter
     * one. 25 s cut off Xray connects that were still walking their own edge candidates and then
     * opened the Flux breaker on configs that work; 40 s and no breaker penalty for that cut.
     */
    internal const val UNPROVEN_ROUTE_TIMEOUT_MS = 40_000L

    /**
     * Whole-attempt budgets. Each engine runs its own internal steps (Firefox VPN: pass + edge
     * ping + up to three HTTP versions per edge; Psiphon on a filtered line often needs over a
     * minute; WireGuard races its tunnels first), so the earlier 45-80 s limits stopped attempts
     * that were about to connect.
     */
    fun timeoutMs(mode: EngineMode): Long = when (mode) {
        EngineMode.TOR_WEBTUNNEL -> 150_000L
        EngineMode.UAC_POW -> 120_000L
        EngineMode.FOXY_FIREFOX -> 180_000L
        EngineMode.WIREGUARD -> 120_000L
        // Its first connect also makes the free account (a proof-of-work puzzle, about a minute).
        EngineMode.GEPH -> 180_000L
        EngineMode.OPERA -> 90_000L
        EngineMode.FLUXCORE -> 90_000L
        EngineMode.OPENRUNG -> 90_000L
        EngineMode.SSTP -> 90_000L
        EngineMode.CLOUDFLARE -> 120_000L
        EngineMode.V2 -> 120_000L
        EngineMode.UAC_DIRECT -> 60_000L
        // Up to six configs, each handshake + request + exit check.
        EngineMode.AMNEZIA -> 150_000L
        // Up to six keys, each a dynamic-key fetch, TCP reach + request + exit check.
        EngineMode.OUTLINE -> 150_000L
        // Up to six servers, each dial + TLS handshake + request + exit check.
        EngineMode.OPENVPN -> 200_000L
        // Hop 1 (up to a minute per WARP transport) then up to four hop-2 attempts.
        EngineMode.WARP_PSIPHON, EngineMode.DIRECT_PSIPHON -> 240_000L
        // Tor bootstraps over bridges through hop 1 (up to 90 s per batch).
        EngineMode.DIRECT_TOR -> 300_000L
        EngineMode.SNOWFLAKE -> 240000L
        EngineMode.LANTERN -> 150000L
        EngineMode.UNBOUNDED -> 180000L
        EngineMode.DONATED_QUIC -> 150000L
        EngineMode.DNSTT -> 120000L
        // Sign-in plus finding a provider; slower over DIRECT UAC.
        EngineMode.URNETWORK -> 150_000L
        EngineMode.DIRECT_URNETWORK -> 210_000L
        EngineMode.XRAY_CF -> 75_000L
    }

    /**
     * [exclude]: engines not to try this time (failover leaves out the engine that just died).
     * The order is this network's best engine first and its repeatedly failing ones last
     * ([NetworkEngineBoard]), when network memory is on.
     */
    fun start(context: Context, exclude: Set<EngineMode> = emptySet()) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        val store = AutoEngineStore.get(app)
        val netKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull()
        val board = NetworkEngineBoard.Store.get(app)
        val basePlan = store.snapshot().plan(netKey)
        // "Allow auto-download" on: engines of the plan that are not on the phone are fetched in
        // the background (never blocking this attempt); off: they are simply skipped below.
        runCatching { com.uacspoofer.mobile.engine.download.EngineDownloads.prefetchForAuto(app, basePlan) }
        val ordered = (if (store.snapshot().networkMemory) NetworkEngineBoard.reorder(basePlan, board.board(netKey), System.currentTimeMillis()) else basePlan)
            .filterNot { it in exclude }
            // An engine with nothing to run (no WireGuard tunnel added yet) is not an attempt.
            .filterNot { it == EngineMode.WIREGUARD && WgTunnelStore.get(app).snapshot().tunnels.isEmpty() }
            // Firefox VPN needs a signed-in account; without one the attempt fails at once.
            .filterNot { it == EngineMode.FOXY_FIREFOX && !runCatching { com.uacspoofer.mobile.engine.foxy.FoxyAccount.get(app).hasStoredSession() }.getOrDefault(false) }
            // Geph is only tried when its engine is in this build.
            .filterNot { it == EngineMode.GEPH && !com.uacspoofer.mobile.engine.geph.GephEngine.available(app) }
            // Amnezia needs its core in this build and something to run: the built-in pool or a config the user added.
            .filterNot {
                it == EngineMode.AMNEZIA && (
                    !com.uacspoofer.mobile.engine.amnezia.AmneziaCore.available(app) ||
                        runCatching { com.uacspoofer.mobile.engine.amnezia.AmneziaStore.get(app).snapshot().isEmpty }.getOrDefault(true)
                    )
            }
            // Outline needs its core in this build and something to run: the built-in pool or a key the user added.
            .filterNot {
                it == EngineMode.OUTLINE && (
                    !com.uacspoofer.mobile.engine.outline.OutlineCore.available(app) ||
                        runCatching { com.uacspoofer.mobile.engine.outline.OutlineStore.get(app).snapshot().isEmpty }.getOrDefault(true)
                    )
            }
            // OpenVPN needs its core in this build and something to run: the VPN Gate list or a profile the user added.
            .filterNot {
                it == EngineMode.OPENVPN && (
                    !com.uacspoofer.mobile.engine.openvpn.OpenVpnCore.available(app) ||
                        runCatching { com.uacspoofer.mobile.engine.openvpn.OpenVpnStore.get(app).snapshot().isEmpty }.getOrDefault(true)
                    )
            }
            // A chain engine is only tried when both of its cores are in this build; a single-core
            // engine when its core is and it has something to run (servers the user or owner gave).
            .filterNot { mode ->
                val spec = com.uacspoofer.mobile.engine.chain.ChainSpecs.of(mode)
                spec != null && (
                    !com.uacspoofer.mobile.engine.chain.ChainAvailability.available(app, spec) ||
                        !runCatching { com.uacspoofer.mobile.engine.chain.ChainAvailability.hasInputs(app, spec) }.getOrDefault(false)
                    )
            }
            // An engine whose binary is not in the base APK is only tried once it is on the phone
            // (downloaded in-app or its add-on installed).
            .filterNot { mode ->
                com.uacspoofer.mobile.engine.addon.EngineAddons.forMode(mode)
                    .any { !com.uacspoofer.mobile.engine.addon.NativeBins.isAvailable(app, it) }
            }
            .ifEmpty {
                if (exclude.isNotEmpty()) {
                    log("Auto: no other engine to fail over to")
                    ConnectionStateStore.markError()
                    return
                }
                listOf(EngineModeStore.get(app).snapshot())
            }
        job = scope.launch {
            val engines = EngineModeStore.get(app)
            var connected = false
            try {
                val raced = smartRaced(app, store, ordered, netKey)
                val snapshot = store.snapshot()
                // Proven on this network: a race winner, the remembered engine, or the engine the
                // per-network board ranks best (it won here before), so a slow starter that won here
                // stays first while untried slow starters still go after the quick ones.
                val boardBest = if (snapshot.networkMemory) {
                    NetworkEngineBoard.best(board.board(netKey), ordered, System.currentTimeMillis())
                } else {
                    null
                }
                val headProven = raced.firstOrNull() != ordered.firstOrNull() ||
                    (netKey != null && snapshot.networkMemory && snapshot.memory[netKey] == raced.firstOrNull()) ||
                    (boardBest != null && boardBest == raced.firstOrNull())
                val plan = AutoAttemptOrder.plan(raced, headProven, if (snapshot.networkMemory) board.board(netKey) else emptyMap())
                if (plan != raced) log("Auto: slow-starting engines moved after the quick ones: ${plan.joinToString(", ") { it.id }}")
                for ((i, mode) in plan.withIndex()) {
                    mutable.value = AutoProgress(true, mode, i + 1, plan.size)
                    // Flux: which config of this engine, in which order (Xray). The WireGuard
                    // engine runs Flux itself, including the race and its own failover.
                    val flux = FluxStore.get(app).prefs()
                    var proven: Set<String> = emptySet()
                    val routes: List<FluxRoute?> = if (flux.enabled && mode == EngineMode.XRAY_CF) {
                        if (!ConnectionStateStore.tryBeginConnect()) ConnectionStateStore.markConnecting()
                        val planned = runCatching { FluxPicker.plan(app, mode) }.getOrDefault(emptyList())
                        // Race the head of the plan first so the connect goes to a config that
                        // answered on this network right now, not just the historically best one.
                        val raced = runCatching { FluxPicker.raceXray(app, planned, flux.raceSize) }
                            .getOrElse { error -> if (error is CancellationException) throw error; planned to emptySet() }
                        proven = raced.second
                        // Every config that answered the race (up to 4) gets a turn, not only the
                        // first `failover` of the plan.
                        raced.first.take(maxOf(flux.failover, minOf(proven.size, 4))).ifEmpty { listOf(null) }
                    } else {
                        listOf(null)
                    }
                    for ((r, route) in routes.withIndex()) {
                        // Open this attempt (the previous one, if any, is fully stopped).
                        if (!ConnectionStateStore.tryBeginConnect()) ConnectionStateStore.markConnecting()
                        engines.setModeForAuto(mode)
                        route?.let { FluxPicker.apply(app, it) }
                        log("Auto: trying ${mode.id} (${i + 1}/${plan.size})" + (route?.let { " route ${r + 1}/${routes.size} ${it.id.takeLast(8)}" } ?: ""))
                        // A config that did not answer the race gets a shorter attempt once
                        // another one is known to work here.
                        val shortened = route != null && proven.isNotEmpty() && route.id !in proven
                        val limit = if (shortened) UNPROVEN_ROUTE_TIMEOUT_MS else timeoutMs(mode)
                        attemptDeadlineMs = System.currentTimeMillis() + limit
                        runCatching { VpnController.startEngine(app) }
                        val outcome = withTimeoutOrNull(limit) {
                            ConnectionStateStore.state.first {
                                it == ConnectionState.CONNECTED || it == ConnectionState.ERROR ||
                                    it == ConnectionState.DISCONNECTED
                            }
                        }
                        if (outcome == ConnectionState.CONNECTED) {
                            connected = true
                            val latency = runCatching { withContext(Dispatchers.IO) { LivePing.measure(app) } }.getOrNull()
                            store.recordResult(mode, ok = true, latencyMs = latency)
                            board.record(netKey, mode, ok = true, latencyMs = latency)
                            route?.let { FluxPicker.recordSuccess(app, it, latency) }
                            if (netKey != null && store.snapshot().networkMemory) store.rememberNetwork(netKey, mode)
                            log("Auto: connected with ${mode.id}")
                            return@launch
                        }
                        // A timeout we imposed early is not evidence the config is dead.
                        if (!(shortened && outcome == null)) {
                            route?.let { FluxPicker.recordFailure(app, it, if (outcome == null) FailReason.TIMEOUT else FailReason.OTHER) }
                        }
                        log("Auto: ${mode.id} failed (${outcome ?: "timeout"})")
                        stopAndWait(app)
                    }
                    store.recordResult(mode, ok = false, latencyMs = null)
                    board.record(netKey, mode, ok = false, latencyMs = null)
                }
                ConnectionStateStore.markError()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                runCatching { AppLogRepository.warning(LogSource.SERVICE, "Auto failed", error) }
                ConnectionStateStore.markError()
            } finally {
                attemptDeadlineMs = 0L
                mutable.value = AutoProgress()
            }
        }
    }

    /**
     * Smart Auto: race the raceable engines of [plan] in parallel (bounded), the winner goes to
     * the front of the in-order tries. On a network with a remembered winner there is no race:
     * that engine is already first in [plan]. The race runs again once that engine's last attempt
     * failed, and the next engine that connects replaces it in the network memory.
     */
    private suspend fun smartRaced(app: Context, store: AutoEngineStore, plan: List<EngineMode>, netKey: String?): List<EngineMode> {
        val settings = store.snapshot()
        if (!settings.smartRace || plan.size < 2) return plan
        val head = plan.first()
        val remembered = netKey != null && settings.networkMemory && settings.memory[netKey] == head &&
            settings.results[head]?.ok != false
        if (remembered) {
            log("Auto: ${head.id} won on this network before, no race")
            return plan
        }
        val candidates = withContext(Dispatchers.IO) {
            plan.filter { ChainEngineProber.raceable(app, it) }
                .take(MAX_RACE_CANDIDATES)
        }
        if (candidates.size < 2) return plan
        if (!ConnectionStateStore.tryBeginConnect()) ConnectionStateStore.markConnecting()
        mutable.value = AutoProgress(true, null, 0, plan.size)
        log("Auto: race ${candidates.joinToString(", ") { it.id }} (${SmartAutoRace.DEFAULT_CONCURRENCY} at once)")
        val win = SmartAutoRace(
            prober = ChainEngineProber(app),
            group = ChainEngineProber::group,
            onResult = { mode, result ->
                log("Auto: race ${mode.id} " + (result?.let { "passed, exit ${it.exitCountry ?: "?"}, ${it.latencyMs ?: "?"} ms" } ?: "failed"))
            },
        ).race(candidates)
        if (win == null) {
            log("Auto: race found no engine, trying in order")
            return plan
        }
        log("Auto: race won by ${win.mode.id}")
        return listOf(win.mode) + (plan - win.mode)
    }

    private const val MAX_RACE_CANDIDATES = 6

    /** User cancelled while Auto was trying: stop the loop; the caller stops the service. */
    fun cancel() {
        job?.cancel()
        job = null
        mutable.value = AutoProgress()
    }

    private suspend fun stopAndWait(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state == ConnectionState.CONNECTING || state == ConnectionState.CONNECTED) {
            ConnectionStateStore.tryBeginDisconnect()
        }
        runCatching { VpnController.stop(context) }
        val done = withTimeoutOrNull(12_000L) {
            ConnectionStateStore.state.first { it == ConnectionState.DISCONNECTED || it == ConnectionState.ERROR }
        }
        if (done == null) ConnectionStateStore.markDisconnected()
        delay(600L)
    }

    private fun log(message: String) {
        runCatching { AppLogRepository.info(LogSource.SERVICE, message) }
    }
}

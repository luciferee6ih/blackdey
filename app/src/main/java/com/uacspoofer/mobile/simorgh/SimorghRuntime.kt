package com.uacspoofer.mobile.simorgh

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.PowerManager
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.core.VpnController
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.simorgh.auto.AutoConnector
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore
import com.uacspoofer.mobile.vpn.ConnectionMetricsStore
import com.uacspoofer.mobile.vpn.LivePing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * App-scope glue for 1.0.2, started once off the main thread from UacApplication:
 * location state, protected time, exit-IP checks, engine results, auto-reconnect.
 * Event driven. The only timer is the tunnel health check, which runs only while
 * connected, screen on, and not in the lowest power mode.
 */
@OptIn(FlowPreview::class)
object SimorghRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + com.uacspoofer.mobile.logging.SafeCoroutines.handler)
    @Volatile private var started = false
    private var healthJob: Job? = null
    private val reconnectPolicy = com.uacspoofer.mobile.core.ReconnectPolicy()
    private val failoverTracker = com.uacspoofer.mobile.simorgh.auto.FailoverTracker()
    @Volatile private var ownRecovery = false
    private val networkTracker = com.uacspoofer.mobile.core.UnderlyingNetworkTracker()

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        ConnectionStateStore.installWatchdog(
            serviceAlive = { ServiceProbe.vpnServiceAlive(app) },
            autoRunning = { com.uacspoofer.mobile.simorgh.auto.AutoConnector.running() },
        )
        // Session timer: restore the start of a session that is still running, then mirror it to disk.
        runCatching {
            val since = com.uacspoofer.mobile.core.SessionStartStore.restorable(
                com.uacspoofer.mobile.core.SessionStartStore.read(app),
                System.currentTimeMillis(),
                ServiceProbe.vpnServiceAlive(app),
            )
            if (since > 0L) ConnectionStateStore.restoreConnectedSince(since)
        }
        scope.launch {
            ConnectionStateStore.connectedSinceMs.drop(1).collect { com.uacspoofer.mobile.core.SessionStartStore.write(app, it) }
        }
        scope.launch {
            runCatching { ExitIpChecker.loadHome(app) }
            LocationState.start(app, scope)
            val protectedTime = ProtectedTimeStore.get(app)

            // Protected time + exit checks on connection changes.
            launch {
                var previous = ConnectionStateStore.state.value
                ConnectionStateStore.state.collect { state ->
                    // The running engine died on its own: quietly try the next best one.
                    if (failoverTracker.onState(state, AutoConnector.running(), ownRecovery)) {
                        val dead = ActiveEngineStore.engine.value
                            ?: com.uacspoofer.mobile.engine.EngineModeStore.get(app).snapshot()
                        launch { failover(app, dead, "engine stopped") }
                    }
                    if (state == ConnectionState.CONNECTED && previous != ConnectionState.CONNECTED) {
                        protectedTime.sessionStarted()
                        ExitIpChecker.clearTunnelResult()
                        launch {
                            delay(1_800L)
                            if (ConnectionStateStore.state.value == ConnectionState.CONNECTED) {
                                ExitIpChecker.check(app, "connected")
                            }
                        }
                        startHealth(app)
                    }
                    if (state != ConnectionState.CONNECTED && previous == ConnectionState.CONNECTED) {
                        protectedTime.sessionEnded()
                        ExitIpChecker.clearTunnelResult()
                        healthJob?.cancel()
                    }
                    if (state == ConnectionState.DISCONNECTED && previous != ConnectionState.DISCONNECTED) {
                        maybeCheckDirect(app)
                    }
                    previous = state
                }
            }

            // Engine or country changed while connected: re-check the exit (not in Ultra).
            launch {
                LocationState.selection
                    .map { it.engine to it.countryCode + it.profileId }
                    .distinctUntilChanged()
                    .drop(1)
                    .debounce(3_500L)
                    .collect {
                        if (ConnectionStateStore.state.value == ConnectionState.CONNECTED &&
                            PowerMode.current(app) != PowerMode.ULTRA
                        ) {
                            ExitIpChecker.check(app, "selection changed")
                        }
                    }
            }

            // First real tunnel ping of a session becomes the engine's last real result.
            launch {
                combine(ConnectionMetricsStore.metrics.map { it.latencyMs }, ActiveEngineStore.engine) { ms, engine -> ms to engine }
                    .distinctUntilChanged()
                    .collect { (ms, engine) ->
                        if (ms != null && engine != null && ConnectionStateStore.state.value == ConnectionState.CONNECTED) {
                            val store = AutoEngineStore.get(app)
                            val last = store.snapshot().results[engine]
                            if (last == null || last.latencyMs == null || System.currentTimeMillis() - last.atMs > 60_000L) {
                                store.recordResult(engine, ok = true, latencyMs = ms)
                            }
                        }
                    }
            }

            // Remember the engine that connected on this network (manual connects too).
            launch {
                ConnectionStateStore.state.collect { state ->
                    if (state == ConnectionState.CONNECTED) {
                        val engine = ActiveEngineStore.engine.value ?: return@collect
                        val store = AutoEngineStore.get(app)
                        if (store.snapshot().networkMemory) {
                            val key = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull() ?: return@collect
                            store.rememberNetwork(key, engine)
                            // Auto records its own wins (with latency); manual connects count here.
                            if (!AutoConnector.running()) {
                                com.uacspoofer.mobile.simorgh.auto.NetworkEngineBoard.Store.get(app)
                                    .record(key, engine, ok = true, latencyMs = null)
                            }
                        }
                    }
                }
            }

            // Recent places: written on connect, corrected when the exit country is verified.
            launch {
                LocationState.current
                    .map { Triple(it.connection, it.engine, it.connectedCode) }
                    .distinctUntilChanged()
                    .collect { (conn, engine, code) ->
                        if (conn != ConnectionState.CONNECTED) return@collect
                        val recent = RecentLocations.get(app)
                        val sel = LocationState.current.value.selection
                        val first = recent.items.value.firstOrNull()
                        val same = first != null && first.engine == engine && first.selectedCode == sel.countryCode &&
                            first.profileId == sel.profileId && System.currentTimeMillis() - first.atMs < 10 * 60_000L
                        if (same) {
                            if (code.isNotEmpty()) recent.updateLatestCountry(code)
                        } else {
                            recent.add(
                                RecentLocation(
                                    engine, code, sel.countryCode,
                                    if (engine.isXray) sel.profileId else "", if (engine.isXray) sel.profileName else "",
                                    System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
            }

            if (ConnectionStateStore.state.value == ConnectionState.DISCONNECTED) maybeCheckDirect(app)
            registerNetworkCallback(app)
        }
    }

    /** User asked for a re-check (refresh icon). */
    fun recheckExit(context: Context) {
        scope.launch { ExitIpChecker.check(context.applicationContext, "manual") }
    }

    private fun maybeCheckDirect(app: Context) {
        if (PowerMode.current(app) == PowerMode.ULTRA) return
        val home = ExitIpChecker.home.value
        if (home.known && System.currentTimeMillis() - home.checkedAtMs < 30 * 60_000L) return
        scope.launch {
            delay(800L)
            if (ConnectionStateStore.state.value == ConnectionState.DISCONNECTED) ExitIpChecker.check(app, "direct")
        }
    }

    private fun interactive(app: Context): Boolean =
        runCatching { app.getSystemService(PowerManager::class.java)?.isInteractive ?: true }.getOrDefault(true)

    private fun startHealth(app: Context) {
        healthJob?.cancel()
        healthJob = scope.launch {
            delay(20_000L)
            var failures = 0
            while (isActive && ConnectionStateStore.state.value == ConnectionState.CONNECTED) {
                val mode = PowerMode.current(app)
                if (!PowerPolicy.activeHealthProbes(mode)) return@launch
                val interval = PowerPolicy.healthIntervalMs(mode)
                if (!AutoEngineStore.get(app).snapshot().autoReconnect || !interactive(app)) {
                    delay(interval)
                    continue
                }
                val ok = probeOnce(app)
                failures = if (ok) 0 else failures + 1
                if (failures >= 3) {
                    failures = 0
                    reconnect(app, "tunnel test failed 3 times")
                    return@launch
                }
                delay(if (ok) interval else 15_000L)
            }
        }
    }

    private suspend fun probeOnce(app: Context): Boolean = withContext(Dispatchers.IO) {
        LivePing.awaitChipSlot(app) { ConnectionStateStore.state.value == ConnectionState.CONNECTED }
        if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) return@withContext true
        runCatching { LivePing.measure(app) }.getOrNull() != null
    }

    private suspend fun reconnect(app: Context, reason: String) {
        ownRecovery = true
        try {
            reconnectInner(app, reason)
        } finally {
            ownRecovery = false
        }
    }

    private suspend fun reconnectInner(app: Context, reason: String) {
        val now = System.currentTimeMillis()
        val verdict = reconnectPolicy.check(now, ConnectionStateStore.connectedSinceMs.value)
        if (verdict != com.uacspoofer.mobile.core.ReconnectPolicy.Verdict.ALLOW) {
            runCatching { AppLogRepository.info(LogSource.SERVICE, "Auto-reconnect skipped ($reason): ${verdict.name.lowercase().replace('_', ' ')}") }
            return
        }
        if (AutoConnector.running()) return
        if (runCatching { VpnService.prepare(app) }.getOrNull() != null) return
        reconnectPolicy.recordAttempt(now)
        runCatching { AppLogRepository.warning(LogSource.SERVICE, "Auto-reconnect: $reason") }
        withContext(Dispatchers.Main) {
            if (!ConnectionStateStore.tryBeginDisconnect()) return@withContext
            runCatching { VpnController.stop(app) }
        }
        withTimeoutOrNull(12_000L) {
            ConnectionStateStore.state.first { it == ConnectionState.DISCONNECTED || it == ConnectionState.ERROR }
        } ?: return
        // A forced stop can leave HEV's native stop running; starting over it would only pick the
        // fallback backend. Give it a bounded moment to finish first.
        withContext(Dispatchers.IO) { com.uacspoofer.mobile.vpn.HevGate.awaitIdle(8_000L) }
        delay(1_000L)
        var started = false
        withContext(Dispatchers.Main) {
            if (ConnectionStateStore.tryBeginConnect()) {
                started = runCatching { VpnController.start(app) }.isSuccess
            }
        }
        if (!started) return
        val outcome = withTimeoutOrNull(4 * 60_000L) {
            ConnectionStateStore.state.first { it == ConnectionState.CONNECTED || it == ConnectionState.ERROR || it == ConnectionState.DISCONNECTED }
        }
        reconnectPolicy.recordOutcome(outcome == ConnectionState.CONNECTED)
        if (outcome != ConnectionState.CONNECTED) {
            val dead = ActiveEngineStore.engine.value ?: com.uacspoofer.mobile.engine.EngineModeStore.get(app).snapshot()
            failover(app, dead, "reconnect on the same engine failed")
        }
    }

    /**
     * Mid-session failover: the engine that was carrying the session is gone and its own
     * recovery did not bring it back. Auto's list (best engine for this network first, the dead
     * one left out) is walked once, quietly. Bounded by [reconnectPolicy]'s window cap, so a dead
     * network cannot loop engines; the failure counts toward its backoff like any reconnect.
     */
    private suspend fun failover(app: Context, dead: com.uacspoofer.mobile.engine.EngineMode, reason: String) {
        val settings = AutoEngineStore.get(app).snapshot()
        val now = System.currentTimeMillis()
        val permitted = runCatching { VpnService.prepare(app) }.getOrNull() == null
        if (!com.uacspoofer.mobile.simorgh.auto.FailoverPolicy.shouldFailover(
                enabled = settings.failover,
                autoRunning = AutoConnector.running(),
                underLimit = reconnectPolicy.underLimit(now),
                vpnPermission = permitted,
            )
        ) {
            runCatching { AppLogRepository.info(LogSource.SERVICE, "Auto-failover skipped after ${dead.id} ($reason)") }
            return
        }
        reconnectPolicy.recordAttempt(now)
        runCatching { AppLogRepository.warning(LogSource.SERVICE, "Auto-failover: ${dead.id} $reason; trying the next best engine") }
        val key = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull()
        com.uacspoofer.mobile.simorgh.auto.NetworkEngineBoard.Store.get(app).record(key, dead, ok = false, latencyMs = null)
        withContext(Dispatchers.IO) { com.uacspoofer.mobile.vpn.HevGate.awaitIdle(8_000L) }
        ownRecovery = true
        try {
            withContext(Dispatchers.Main) { AutoConnector.start(app, exclude = setOf(dead)) }
            delay(500L)
            val outcome = withTimeoutOrNull(12 * 60_000L) {
                // Auto walks several engines; wait for it to finish, then read where it landed.
                while (AutoConnector.running()) delay(1_000L)
                ConnectionStateStore.state.value
            }
            reconnectPolicy.recordOutcome(outcome == ConnectionState.CONNECTED)
            runCatching {
                AppLogRepository.info(
                    LogSource.SERVICE,
                    "Auto-failover ${if (outcome == ConnectionState.CONNECTED) "connected with ${ActiveEngineStore.engine.value?.id}" else "found no working engine"}",
                )
            }
        } finally {
            ownRecovery = false
        }
    }

    private fun registerNetworkCallback(app: Context) {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        // Our own TUN becomes the default network when it comes up; that is not a change of the
        // phone's network and must not trigger the "tunnel dead after network change" reconnect.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: android.net.NetworkCapabilities) {
                val vpn = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                if (networkTracker.onDefaultNetwork(network.toString(), vpn)) onNetworkChanged(app)
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    private fun onNetworkChanged(app: Context) {
        scope.launch {
            delay(6_000L)
            when (ConnectionStateStore.state.value) {
                ConnectionState.CONNECTED -> {
                    if (!AutoEngineStore.get(app).snapshot().autoReconnect) return@launch
                    if (probeOnce(app)) return@launch
                    delay(8_000L)
                    if (!probeOnce(app)) reconnect(app, "tunnel dead after network change")
                }
                ConnectionState.DISCONNECTED -> maybeCheckDirect(app)
                else -> Unit
            }
        }
    }
}

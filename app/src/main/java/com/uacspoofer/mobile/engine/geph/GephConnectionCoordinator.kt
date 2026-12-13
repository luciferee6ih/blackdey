package com.uacspoofer.mobile.engine.geph

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.uacspoofer.mobile.engine.tor.TorTunRelayConfig
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.mci.DomesticDirect
import com.uacspoofer.mobile.mci.DomesticSocksSplit
import com.uacspoofer.mobile.settings.AdvancedSettingsData
import com.uacspoofer.mobile.settings.CONNECTION_MODE_PROXY
import com.uacspoofer.mobile.settings.NetworkGuardStore
import com.uacspoofer.mobile.settings.TunBackend
import com.uacspoofer.mobile.vpn.LivePing
import com.uacspoofer.mobile.vpn.SocksTunRelay
import com.uacspoofer.mobile.vpn.TunStats
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Geph engine: geph5-client as a loopback SOCKS5, TUN -> hev/zeptun -> SOCKS (the relay Firefox
 * VPN and Windscribe use). One tunnel only: Geph is never chained behind WARP or another engine.
 *
 * Speed & Geph + Direct split:
 *  - «automatic» uses per-network fastest exit memory (12h TTL) with a fast-fail connect budget
 *    ([GephExitPlanner.FAST_EXIT_BUDGET_MS]) before falling back to Geph's own `auto`;
 *  - `allow_direct`: a direct connection to the exit races the bridges (Geph keeps several
 *    sessions and bridges in parallel itself);
 *  - relay MTU 1500, big TCP buffers;
 *  - Geph + Direct split (`directSplit` / NetworkGuard `iranDirect`): Iranian sites (`.ir` and
 *    [DomesticDirect]) leave directly through [DomesticSocksSplit] so neither their traffic nor
 *    their DNS crosses the Geph tunnel.
 */
internal class GephConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var process: GephProcess? = null
    @Volatile private var control: GephControl? = null
    @Volatile private var session: Session? = null

    private data class Session(val enginePort: Int, val frontPort: Int, val proxyMode: Boolean, val split: Boolean, val country: String)

    /** The port the device traffic enters (the Iran split in front of Geph, or Geph itself). */
    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        return process?.isAlive == true && (s.proxyMode || tunRelay.isRunning())
    }

    /** Pause rides the Iran split's direct-only mode, so it needs the split in front. */
    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats = runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)

    fun activeLabel(): String = session?.country?.ifBlank { "auto" }.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!GephEngine.available(app)) throw GephMissingException()
            val cred = GephAccount.credential(app) ?: run {
                publish(GephPhase.ACCOUNT, "ساخت حساب رایگان Geph (فقط بار اول، حدود یک دقیقه)")
                GephAccount.registerFree(app, { p ->
                    GephStatusStore.update { it.copy(phase = GephPhase.ACCOUNT, progress = (p * 100).toInt()) }
                }, { false }).getOrThrow()
            }
            val store = GephStore.get(app)
            val prefs = store.snapshot()
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val networkKey = currentNetworkKey()
            val guardIranDirect = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)
            val splitPlan = GephExitPlanner.planSplit(
                directSplitPref = prefs.directSplit,
                guardIranDirect = guardIranDirect,
                directUpstreamPref = prefs.directUpstream,
                proxyMode = proxyMode,
            )
            if (splitPlan.directUpstreamRequested && !splitPlan.directUpstreamActive) {
                // geph5-client Config (GephConfig.KEYS) has no upstream proxy field; Geph
                // connects directly or via its own bridges.
                AppLogRepository.warning(
                    LogSource.SERVICE,
                    "[GEPH] directUpstream requested but unsupported by geph5-client config; using direct Geph transport",
                )
            }

            val attempts = GephExitPlanner.plan(
                prefs = prefs,
                networkKey = networkKey,
                networkMemory = store.networkExits.value,
                globalPings = store.pings.value,
                exits = store.exits.value,
                level = GephAccount.level(app),
            )
            var lastError: Throwable? = null
            for (attempt in attempts) {
                coroutineContext.ensureActive()
                val exit = attempt.exit
                val label = exit.country ?: "auto"
                publish(GephPhase.CONNECTING, "اتصال به Geph · ${if (exit.isAuto) "خودکار" else label}")
                val enginePort = WgProbe.freePort()
                val started = SystemClock.elapsedRealtime()
                val result = runCatching {
                    startEngine(cred, exit, enginePort, prefs.allowDirect)
                    val info = awaitSession(attempt.budgetMs) ?: throw IllegalStateException(
                        if (process?.isAlive == true) "Geph did not open a session in time" else "Geph exited",
                    )
                    val latency = LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: throw IllegalStateException("no answer through Geph")
                    info to latency
                }
                val ok = result.getOrNull()
                if (ok != null) {
                    val (info, latency) = ok
                    val country = info.sessions.firstOrNull()?.country.orEmpty()
                    if (country.isNotEmpty()) {
                        store.recordPing(country, true, latency)
                        store.recordNetworkExit(networkKey, country, exit.city.orEmpty(), true, latency)
                    }
                    val split = splitPlan.domesticDirectEnabled
                    val front = when {
                        proxyMode -> settings.socksPort
                        split -> WgProbe.freePort()
                        else -> enginePort
                    }
                    val s = Session(enginePort, front, proxyMode, split || proxyMode, country)
                    try {
                        if (split || proxyMode) {
                            DomesticDirect.ensure(app)
                            DomesticDirect.applyEnabled(split)
                            check(DomesticSocksSplit.start(front, enginePort)) { "Iran split failed on $front -> $enginePort" }
                        }
                        if (!proxyMode) startTun(settings, backend, s, establishTun)
                    } catch (error: Throwable) {
                        // Geph is up but the device side failed: never leave the engine or the split running.
                        AppLogRepository.error(LogSource.SERVICE, "[GEPH] tunnel setup failed after engine start: ${error.message.orEmpty().take(160)}")
                        if (s.split) runCatching { DomesticSocksSplit.stop() }
                        stopEngine()
                        publish(GephPhase.FAILED, "Geph وصل نشد")
                        throw error
                    }
                    session = s
                    GephStatusStore.socksPort = front
                    GephEngine.liveControl = control
                    publish(GephPhase.CONNECTED, "وصل شد · Geph · ${country.ifBlank { "auto" }}", country, latency)
                    AppLogRepository.success(
                        LogSource.SERVICE,
                        "[GEPH] connected exit=$country ${latency}ms in ${SystemClock.elapsedRealtime() - started}ms split=${s.split} net=$networkKey src=${attempt.source}",
                    )
                    return@withLock
                }
                lastError = result.exceptionOrNull()
                AppLogRepository.warning(
                    LogSource.SERVICE,
                    "[GEPH] $label (${attempt.source}) failed: ${lastError?.message.orEmpty().take(160)}",
                )
                exit.country?.takeIf { it.isNotBlank() }?.let { failedCountry ->
                    store.recordPing(failedCountry, false, null)
                    store.recordNetworkExit(networkKey, failedCountry, exit.city.orEmpty(), false, null)
                }
                stopEngine()
            }
            publish(GephPhase.FAILED, "Geph وصل نشد")
            throw lastError ?: IllegalStateException("Geph did not connect")
        }
    }

    private fun currentNetworkKey(): String = runCatching {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching "default"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return@runCatching "legacy"
        val network = cm.activeNetwork ?: return@runCatching "offline"
        val caps = cm.getNetworkCapabilities(network)
        val transport = when {
            caps == null -> "unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        val lp = cm.getLinkProperties(network)
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        GephExitMemory.buildNetworkKey(transport, lp?.interfaceName, dns)
    }.getOrDefault("default")

    private fun startEngine(cred: GephCredential, exit: GephExitChoice, port: Int, allowDirect: Boolean) {
        val socket = GephEngine.socketPath(app, "ctl")
        File(socket).delete()
        val run = GephRun(
            credential = cred,
            exit = exit,
            dryRun = false,
            controlSocket = socket,
            cacheFile = GephEngine.cacheFile(app, cred).absolutePath,
            socks5 = "127.0.0.1:$port",
            allowDirect = allowDirect,
        )
        val cfg = File(GephEngine.dir(app), "config.json")
        cfg.writeText(GephConfig.build(run).toString())
        process = GephProcess.start(app, "main", cfg, GephEngine.dir(app), onLine = { GephEngine.log(it) }, onExit = { code ->
            if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[GEPH] engine exited ($code)")
        })
        control = GephControl(socket)
    }

    /** Waits until the engine has a session to its exit; null on timeout or exit. */
    private suspend fun awaitSession(budgetMs: Long): GephConnInfo? {
        val c = control ?: return null
        val started = SystemClock.elapsedRealtime()
        val deadline = started + budgetMs
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (process?.isAlive != true) return null
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(250L)
            val rpcTimeout = remaining.coerceAtMost(CONN_INFO_RPC_TIMEOUT_MS).toInt()
            val info = runCatching { c.connInfo(rpcTimeout) }.getOrNull()
            if (info?.connected == true) return info
            val pollDelay = if (SystemClock.elapsedRealtime() - started < 3_000L) 150L else 300L
            kotlinx.coroutines.delay(pollDelay)
        }
        return null
    }

    private fun startTun(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        s: Session,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val mtu = RELAY_MTU
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) { "Android could not establish the VPN interface" }
        tun = descriptor
        try {
            // The Iran split is CONNECT-only, so with it UDP is refused at once and QUIC apps
            // fall back to TCP; without it Geph's SOCKS carries UDP itself.
            val udp = !s.split
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = udp, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "geph/hev.yml" to TorTunRelayConfig.yaml(
                    mtu = mtu,
                    socksPort = s.frontPort,
                    tunIpv4 = settings.tunAddress,
                    blockUdp = !udp,
                    bigBuffers = true,
                )
            }
        } catch (error: Throwable) {
            tun = null
            runCatching { descriptor.close() }
            throw error
        }
    }

    /** One real request through the tunnel's entry port. */
    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        val port = socksPort().takeIf { it > 0 } ?: return@withContext false
        process?.isAlive == true && LivePing.measure("127.0.0.1", port, 6_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        GephStatusStore.socksPort = 0
        stopLocked()
    }

    private fun stopLocked() {
        runCatching { tunRelay.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        stopEngine()
    }

    private fun stopEngine() {
        if (GephEngine.liveControl === control) GephEngine.liveControl = null
        val p = process
        process = null
        val c = control
        control = null
        p?.stop(c)
    }

    private fun publish(phase: GephPhase, detail: String, country: String? = null, latency: Long? = null) {
        GephStatusStore.update {
            it.copy(phase = phase, detail = detail, countryCode = country ?: it.countryCode, latencyMs = latency ?: it.latencyMs)
        }
    }

    companion object {
        /** A cold start (route, auth, token) on a filtered line can take a minute. */
        const val CONNECT_BUDGET_MS = GephExitPlanner.DEFAULT_CONNECT_BUDGET_MS
        private const val CONN_INFO_RPC_TIMEOUT_MS = 1_500L
        private const val PROBE_MS = GephExitPlanner.PROBE_TIMEOUT_MS
        const val RELAY_MTU = 1500
    }
}

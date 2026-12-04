package com.uacspoofer.mobile.engine.chain

import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.legs.DirectOuterLeg
import com.uacspoofer.mobile.engine.chain.legs.PsiphonInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.TorInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.WarpOuterLeg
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class ChainMissingException(reason: String) : IllegalStateException(reason)

/**
 * The chain engines (11 WARP -> Psiphon, 12 DIRECT -> Tor, 13 DIRECT -> Psiphon) on the shared
 * plumbing: [ChainRunner] brings up the outer leg's loopback SOCKS5 and the inner core dialing
 * through it, with the real request and the exit check (an exit in Iran is marked bad and the
 * next attempt tried, remembered in [ChainStore]). Device traffic then takes the relay the
 * Amnezia, Outline and OpenVPN engines use: TUN -> hev/zeptun -> SOCKS, with the app's Iran split
 * (.ir and the Iran list leave directly) in front of the inner core when «Iranian sites direct» is
 * on. Proxy mode serves the same entry on the user's SOCKS port; pause is the split's direct-only
 * mode; the service's watchdog calls [healthy].
 */
internal class ChainConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var outer: OuterLeg? = null
    @Volatile private var inner: InnerLeg? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val chain: ChainSession,
        val frontPort: Int,
        val proxyMode: Boolean,
        val split: Boolean,
    )

    /** The port the device traffic enters (the Iran split in front of the inner core, or the core itself). */
    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        return outer?.isAlive() == true && inner?.isAlive() == true && (s.proxyMode || tunRelay.isRunning())
    }

    /** Pause rides the Iran split's direct-only mode, so it needs the split in front. */
    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats = runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)

    fun activeLabel(): String = session?.chain?.let {
        "${it.spec.mode.label} · ${it.attempt.label} · exit ${it.exitCountry.ifBlank { "?" }}"
    }.orEmpty()

    suspend fun connect(
        mode: EngineMode,
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            val spec = ChainSpecs.of(mode) ?: throw ChainMissingException("${mode.label} is not a chain engine")
            ChainAvailability.missing(app, spec)?.let { throw ChainMissingException("${mode.label}: $it") }
            ChainStatusStore.update { ChainStatus(ChainPhase.OUTER, "شروع ${mode.label}", mode.id) }
            val legLog: (String) -> Unit = { AppLogRepository.info(LogSource.SERVICE, "${spec.tag} $it") }
            val o: OuterLeg = when (spec.outer) {
                ChainOuter.WARP -> WarpOuterLeg(service, legLog)
                ChainOuter.DIRECT -> DirectOuterLeg(app, legLog)
            }
            val i: InnerLeg = when (spec.inner) {
                ChainInner.PSIPHON -> PsiphonInnerLeg(service, spec.outer, legLog)
                ChainInner.TOR -> TorInnerLeg(app, legLog)
                ChainInner.GEPH -> throw ChainMissingException("Geph cannot dial through a local proxy")
            }
            outer = o
            inner = i
            val store = ChainStore.get(app)
            val runner = ChainRunner(
                spec, o, i, ChainNetProbe, ChainAppLog,
                freePort = { WgProbe.freePort() },
                onPhase = { phase, detail -> ChainStatusStore.update { it.copy(phase = phase, detail = persian(phase, detail), engineId = mode.id) } },
            )
            val chain = runner.run(store.memory(mode)) { attempt, result -> runCatching { store.record(mode, attempt.key, result) } }
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val split = iranSplitOn()
            val front = when {
                proxyMode -> settings.socksPort
                split -> WgProbe.freePort()
                else -> chain.innerPort
            }
            try {
                if (split || proxyMode) {
                    DomesticDirect.ensure(app)
                    DomesticDirect.applyEnabled(split)
                    check(DomesticSocksSplit.start(front, chain.innerPort)) { "Iran split failed on $front -> ${chain.innerPort}" }
                }
                val s = Session(chain, front, proxyMode, split || proxyMode)
                if (!proxyMode) startTun(settings, backend, s, establishTun)
                session = s
            } catch (error: Throwable) {
                runCatching { DomesticSocksSplit.stop() }
                stopLegs()
                throw error
            }
            ChainStatusStore.socksPort = front
            ChainStatusStore.update {
                it.copy(
                    phase = ChainPhase.CONNECTED, detail = "وصل شد · ${mode.label}",
                    countryCode = chain.exitCountry, latencyMs = chain.latencyMs, engineId = mode.id,
                )
            }
            AppLogRepository.success(
                LogSource.SERVICE,
                "${spec.tag} routing device traffic: entry 127.0.0.1:$front -> hop 2 127.0.0.1:${chain.innerPort} " +
                    "-> hop 1 127.0.0.1:${chain.outerPort} split=${split || proxyMode} proxy=$proxyMode",
            )
        }
    }

    private fun persian(phase: ChainPhase, detail: String): String = when (phase) {
        ChainPhase.OUTER -> "لایهٔ اول: $detail"
        ChainPhase.INNER -> "لایهٔ دوم: $detail"
        ChainPhase.REQUEST -> "اولین درخواست واقعی · $detail"
        ChainPhase.EXIT_CHECK -> "بررسی کشور خروجی · $detail"
        ChainPhase.FAILED -> "وصل نشد · $detail"
        else -> detail
    }

    private fun iranSplitOn(): Boolean = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)

    private fun startTun(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        s: Session,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val mtu = settings.tunMtu.coerceIn(1280, 1400)
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) { "Android could not establish the VPN interface" }
        tun = descriptor
        try {
            // Psiphon's and tor's SOCKS are CONNECT-only for this path: UDP is refused at once so
            // QUIC apps fall back to TCP; DNS is answered by the relay's mapped DNS.
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "chain/hev.yml" to TorTunRelayConfig.yaml(
                    mtu = mtu,
                    socksPort = s.frontPort,
                    tunIpv4 = settings.tunAddress,
                    blockUdp = true,
                    bigBuffers = true,
                )
            }
        } catch (error: Throwable) {
            tun = null
            runCatching { descriptor.close() }
            throw error
        }
    }

    /** Both legs alive and one real request through the entry port. */
    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        val port = socksPort().takeIf { it > 0 } ?: return@withContext false
        outer?.isAlive() == true && inner?.isAlive() == true && LivePing.measure("127.0.0.1", port, 8_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        ChainStatusStore.socksPort = 0
        runCatching { tunRelay.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        val o = outer
        val i = inner
        outer = null
        inner = null
        if (o != null || i != null) {
            // The legs stop over IPC and process exits; a later connect waits on the same lock.
            cleanup.launch {
                opMutex.withLock {
                    withTimeoutOrNull(STOP_BUDGET_MS) { runCatching { i?.stop() } }
                    withTimeoutOrNull(STOP_BUDGET_MS) { runCatching { o?.stop() } }
                }
            }
        }
    }

    private suspend fun stopLocked() {
        runCatching { tunRelay.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        stopLegs()
    }

    private suspend fun stopLegs() {
        val o = outer
        val i = inner
        outer = null
        inner = null
        withTimeoutOrNull(STOP_BUDGET_MS) { runCatching { i?.stop() } }
        withTimeoutOrNull(STOP_BUDGET_MS) { runCatching { o?.stop() } }
    }

    private companion object {
        const val STOP_BUDGET_MS = 6_000L
    }
}

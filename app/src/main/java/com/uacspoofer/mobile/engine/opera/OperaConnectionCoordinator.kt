package com.uacspoofer.mobile.engine.opera

import android.net.VpnService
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
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Standalone Opera Proxy engine: `libopera_proxy.so` runs as a loopback SOCKS5 process,
 * then device traffic goes TUN -> hev/zeptun -> (optional DomesticSocksSplit) -> SOCKS5.
 * Keeps [com.uacspoofer.mobile.engine.chain.legs.OperaInnerLeg] untouched for chain engines.
 */
internal class OperaConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var process: OperaProxyProcess? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val enginePort: Int,
        val frontPort: Int,
        val proxyMode: Boolean,
        val split: Boolean,
        val region: String,
    )

    /** Entry SOCKS port for device traffic (Iran split in front of opera-proxy, or opera-proxy itself). */
    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        return process?.isAlive == true && (s.proxyMode || tunRelay.isRunning())
    }

    /** Pause rides the Iran split's direct-only mode, so it needs the split in front. */
    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats = runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)

    fun activeLabel(): String = session?.region?.ifBlank { OperaProxySettings.DEFAULT_COUNTRY }.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!OperaProxyProcess.isBundled(app)) throw OperaProxyMissingException()
            val prefs = OperaProxySettings.load(app)
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val regions = plannedRegions(prefs)
            var lastError: Throwable? = null

            for (region in regions) {
                coroutineContext.ensureActive()
                publish(OperaPhase.CONNECTING, "اتصال به Opera Proxy · $region", region = region)
                val started = SystemClock.elapsedRealtime()
                val attemptSettings = prefs.copy(country = region)
                val result = runCatching {
                    val proc = OperaProxyProcess.start(
                        context = app,
                        settings = attemptSettings,
                        bindPort = OperaProxyProcess.pickFreeLoopbackPort(),
                        upstreamSocksPort = null,
                        readyTimeoutMs = START_TIMEOUT_MS,
                    )
                    process = proc
                    val latency = LivePing.measure("127.0.0.1", proc.port, PROBE_TIMEOUT_MS)
                        ?: LivePing.measure("127.0.0.1", proc.port, PROBE_TIMEOUT_MS)
                        ?: throw IllegalStateException("پاسخی از Opera Proxy ($region) دریافت نشد")
                    proc to latency
                }
                val ok = result.getOrNull()
                if (ok != null) {
                    val (proc, latency) = ok
                    val split = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)
                    val front = when {
                        proxyMode -> settings.socksPort
                        split -> WgProbe.freePort()
                        else -> proc.port
                    }
                    val s = Session(proc.port, front, proxyMode, split || proxyMode, region)
                    try {
                        if (split || proxyMode) {
                            DomesticDirect.ensure(app)
                            DomesticDirect.applyEnabled(split)
                            check(DomesticSocksSplit.start(front, proc.port)) {
                                "Iran split failed on $front -> ${proc.port}"
                            }
                        }
                        if (!proxyMode) startTun(settings, backend, s, establishTun)
                    } catch (error: Throwable) {
                        // The core is up but the device side failed: never leave opera-proxy or the split running.
                        AppLogRepository.error(LogSource.SERVICE, "[OPERA] tunnel setup failed after core start: ${error.message.orEmpty().take(160)}")
                        if (s.split) runCatching { DomesticSocksSplit.stop() }
                        stopProcess()
                        publish(OperaPhase.FAILED, "Opera Proxy وصل نشد")
                        throw error
                    }
                    session = s
                    OperaStatusStore.socksPort = front
                    publish(OperaPhase.CONNECTED, "وصل شد · Opera Proxy · $region", region = region, latency = latency)
                    AppLogRepository.success(
                        LogSource.SERVICE,
                        "[OPERA] connected region=$region ${latency}ms in ${SystemClock.elapsedRealtime() - started}ms split=${s.split}",
                    )
                    return@withLock
                }
                val error = result.exceptionOrNull()
                if (error is CancellationException) {
                    stopProcess()
                    throw error
                }
                lastError = error
                AppLogRepository.warning(
                    LogSource.SERVICE,
                    "[OPERA] region=$region failed: ${error?.message.orEmpty().take(160)}",
                )
                stopProcess()
            }
            publish(OperaPhase.FAILED, "Opera Proxy وصل نشد")
            throw lastError ?: IllegalStateException("Opera Proxy did not connect")
        }
    }

    private fun startTun(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        s: Session,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val mtu = RELAY_MTU
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) {
            "Android could not establish the VPN interface"
        }
        tun = descriptor
        try {
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "opera/hev.yml" to TorTunRelayConfig.yaml(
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

    /** One real request through the tunnel's entry port. */
    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        val port = socksPort().takeIf { it > 0 } ?: return@withContext false
        process?.isAlive == true && LivePing.measure("127.0.0.1", port, 6_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        OperaStatusStore.socksPort = 0
        stopLocked()
    }

    private fun stopLocked() {
        runCatching { tunRelay.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        stopProcess()
    }

    private fun stopProcess() {
        val p = process
        process = null
        p?.stop()
    }

    private fun publish(phase: OperaPhase, detail: String, region: String? = null, latency: Long? = null) {
        OperaStatusStore.update {
            it.copy(
                phase = phase,
                detail = detail,
                region = region ?: it.region,
                latencyMs = latency ?: it.latencyMs,
            )
        }
    }

    companion object {
        /** opera-proxy logs in to its API (3 tries, 5 s apart) before it listens. */
        const val START_TIMEOUT_MS = 30_000L
        private const val PROBE_TIMEOUT_MS = 8_000
        const val RELAY_MTU = 1500

        /** Auto mode tries the saved preferred region first, then the remaining EU / AS / AM regions. */
        internal fun plannedRegions(prefs: OperaProxySettings): List<String> {
            val selected = OperaProxySettings.normalizeCountry(prefs.country)
                .takeIf { it in OperaProxySettings.VALID_COUNTRIES }
                ?: OperaProxySettings.DEFAULT_COUNTRY
            if (!prefs.autoRegion) return listOf(selected)
            val all = listOf(
                OperaProxySettings.COUNTRY_EU,
                OperaProxySettings.COUNTRY_AS,
                OperaProxySettings.COUNTRY_AM,
            )
            return listOf(selected) + all.filterNot { it == selected }
        }
    }
}


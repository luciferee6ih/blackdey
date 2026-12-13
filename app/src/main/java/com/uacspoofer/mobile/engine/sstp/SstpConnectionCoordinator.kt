package com.uacspoofer.mobile.engine.sstp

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class SstpConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var process: SstpProcess? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val enginePort: Int,
        val frontPort: Int,
        val proxyMode: Boolean,
        val split: Boolean,
        val serverLabel: String,
    )

    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        return process?.isAlive == true && (s.proxyMode || tunRelay.isRunning())
    }

    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats = runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)

    fun activeLabel(): String = session?.serverLabel.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!SstpProcess.isBundled(app)) throw SstpMissingException()
            val prefs = SstpSettings.load(app)
            val server = prefs.selectedServer()
                ?: throw IllegalStateException("ابتدا حداقل یک سرور SSTP اضافه کنید")
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            publish(SstpPhase.CONNECTING, "اتصال به SSTP · ${server.address}", serverLabel = server.address)
            val started = SystemClock.elapsedRealtime()

            var splitStarted = false
            try {
                val proc = SstpProcess.start(
                    context = app,
                    server = server,
                    settings = prefs,
                    readyTimeoutMs = SstpProcess.START_TIMEOUT_MS,
                )
                process = proc
                val latency = LivePing.measure("127.0.0.1", proc.port, PROBE_TIMEOUT_MS)
                    ?: LivePing.measure("127.0.0.1", proc.port, PROBE_TIMEOUT_MS)
                    ?: throw IllegalStateException("پاسخی از سرور SSTP (${server.address}) دریافت نشد")

                val split = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)
                val front = when {
                    proxyMode -> settings.socksPort
                    split -> WgProbe.freePort()
                    else -> proc.port
                }
                if (split || proxyMode) {
                    DomesticDirect.ensure(app)
                    DomesticDirect.applyEnabled(split)
                    check(DomesticSocksSplit.start(front, proc.port)) {
                        "Iran split failed on $front -> ${proc.port}"
                    }
                    splitStarted = true
                }
                val s = Session(proc.port, front, proxyMode, split || proxyMode, server.address)
                if (!proxyMode) startTun(settings, backend, s, establishTun)
                session = s
                SstpStatusStore.socksPort = front
                publish(SstpPhase.CONNECTED, "وصل شد · SSTP · ${server.address}", serverLabel = server.address, latency = latency)
                AppLogRepository.success(
                    LogSource.SERVICE,
                    "[SSTP] connected server=${server.address} ${latency}ms in ${SystemClock.elapsedRealtime() - started}ms split=${s.split}",
                )
            } catch (t: Throwable) {
                if (t !is CancellationException) AppLogRepository.warning(LogSource.SERVICE, "[SSTP] connect failed: ${t.message.orEmpty().take(160)}")
                if (splitStarted) runCatching { DomesticSocksSplit.stop() }
                stopProcess()
                if (t !is CancellationException) {
                    publish(SstpPhase.FAILED, t.message.orEmpty().ifBlank { "SSTP وصل نشد" })
                }
                throw t
            }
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
                "sstp/hev.yml" to TorTunRelayConfig.yaml(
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

    suspend fun healthy(): Boolean = withContext(Dispatchers.IO) {
        val port = socksPort().takeIf { it > 0 } ?: return@withContext false
        process?.isAlive == true && LivePing.measure("127.0.0.1", port, 6_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        SstpStatusStore.socksPort = 0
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

    private fun publish(phase: SstpPhase, detail: String, serverLabel: String? = null, latency: Long? = null) {
        SstpStatusStore.update {
            it.copy(
                phase = phase,
                detail = detail,
                serverLabel = serverLabel ?: it.serverLabel,
                latencyMs = latency ?: it.latencyMs,
            )
        }
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = 8_000
        const val RELAY_MTU = 1400
    }
}


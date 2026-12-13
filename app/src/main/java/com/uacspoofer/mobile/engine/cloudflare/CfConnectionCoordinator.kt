package com.uacspoofer.mobile.engine.cloudflare

import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import com.uacspoofer.mobile.runtime.startTracked
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.uacspoofer.mobile.engine.chain.ChainOuter
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.chain.legs.PsiphonInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.TorInnerLeg
import com.uacspoofer.mobile.engine.tor.TorEngineStore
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
import go.Seq
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

/**
 * Engine #23 (Cloudflare): runs VLESS (HTTPS/WS) or WARP (WireGuard) on the bundled Xray core.
 *
 *  - Exit = SELF or CHAIN: Xray runs directly on TUN (`Libv2ray.CoreController`) or as `libxray.so`
 *    in proxy mode (matching `DirectConnectionCoordinator`).
 *  - Exit = PSIPHON or TOR: `libxray.so` exposes a loopback outer SOCKS5, then our existing
 *    `PsiphonInnerLeg` / `TorInnerLeg` dials through it and serves device traffic over `SocksTunRelay`
 *    (with optional `DomesticSocksSplit`).
 */
internal class CfConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()

    @Volatile private var controller: CoreController? = null
    @Volatile private var xrayProcess: Process? = null
    @Volatile private var innerLeg: InnerLeg? = null
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var session: Session? = null
    private var up = 0L
    private var down = 0L

    private data class Session(
        val frontPort: Int,
        val proxyMode: Boolean,
        val externalExit: Boolean,
        val split: Boolean,
        val modeLabel: String,
    )

    /** Manual firewall (Cloudflare card): TLS server name and the fixed address as the only clean IP. */
    private fun withManualFirewall(settings: CfEngineSettings): CfEngineSettings {
        val fw = EngineFirewallRuntime.applied(app, FirewallEngine.CLOUDFLARE) ?: return settings
        val (sni, cleanIps, ports) = ManualFirewallInject.cloudflare(settings.sni, settings.cleanIps, settings.ports, CfEngineSettings.HTTPS_PORTS, fw)
        return settings.copy(sni = sni, cleanIps = cleanIps, ports = ports)
    }

    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        val coreAlive = controller?.isRunning == true || isAlive(xrayProcess)
        if (!coreAlive) return false
        return if (s.externalExit) {
            innerLeg?.isAlive() == true && (s.proxyMode || tunRelay.isRunning())
        } else {
            true
        }
    }

    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats {
        val s = session ?: return TunStats.ZERO
        if (s.externalExit) return runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)
        val core = controller ?: return TunStats.ZERO
        for (tag in listOf("proxy-1", "proxy-2", "exit", "direct")) {
            up += runCatching { core.queryStats(tag, "uplink") }.getOrDefault(0L).coerceAtLeast(0L)
            down += runCatching { core.queryStats(tag, "downlink") }.getOrDefault(0L).coerceAtLeast(0L)
        }
        return TunStats(0L, up, 0L, down)
    }

    fun activeLabel(): String = session?.modeLabel.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            val prefs = withManualFirewall(CfEngineSettings.load(app))
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val iranDirect = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)
            val label = buildLabel(prefs)
            val started = SystemClock.elapsedRealtime()
            publish(CfPhase.CONNECTING, "اتصال به $label…", label)

            try {
                when (prefs.exitMode) {
                    CfExitMode.SELF, CfExitMode.CHAIN -> {
                        connectDirectXray(prefs, settings, proxyMode, iranDirect, label, started, establishTun)
                    }
                    CfExitMode.PSIPHON, CfExitMode.TOR -> {
                        connectExternalExit(prefs, settings, backend, proxyMode, iranDirect, label, started, establishTun)
                    }
                }
            } catch (t: Throwable) {
                stopLocked()
                if (t !is CancellationException) {
                    publish(CfPhase.FAILED, t.message.orEmpty().ifBlank { "اتصال Cloudflare ناموفق بود" }, label)
                }
                throw t
            }
        }
    }

    private suspend fun connectDirectXray(
        prefs: CfEngineSettings,
        settings: AdvancedSettingsData,
        proxyMode: Boolean,
        iranDirect: Boolean,
        label: String,
        started: Long,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val socksPort = settings.socksPort
        val mtu = settings.tunMtu.coerceIn(1280, 1500)
        val configJson = CfXrayConfig.build(
            settings = prefs,
            socksAddress = settings.socksAddress,
            socksPort = socksPort,
            tunMtu = mtu,
            nativeTun = !proxyMode,
            iranDirect = iranDirect,
            ipv6 = !settings.ipv4Only,
        )
        val cfgFile = File(app.filesDir, "xray-cloudflare.json").apply { writeText(configJson) }
        if (proxyMode) {
            startXrayProcess(cfgFile, socksPort)
        } else {
            val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) {
                "Android could not establish the VPN interface"
            }
            tun = descriptor
            startXrayController(configJson, descriptor)
        }

        val latency = LivePing.measure("127.0.0.1", socksPort, PROBE_TIMEOUT_MS)
            ?: LivePing.measure("127.0.0.1", socksPort, PROBE_TIMEOUT_MS)
            ?: throw IllegalStateException("پاسخی از تونل $label دریافت نشد")

        session = Session(
            frontPort = socksPort,
            proxyMode = proxyMode,
            externalExit = false,
            split = false,
            modeLabel = label,
        )
        CfStatusStore.socksPort = socksPort
        publish(CfPhase.CONNECTED, "وصل شد · $label", label, latency)
        AppLogRepository.success(
            LogSource.SERVICE,
            "[CLOUDFLARE] connected ($label) ${latency}ms in ${SystemClock.elapsedRealtime() - started}ms",
        )
    }

    private suspend fun connectExternalExit(
        prefs: CfEngineSettings,
        settings: AdvancedSettingsData,
        backend: TunBackend,
        proxyMode: Boolean,
        iranDirect: Boolean,
        label: String,
        started: Long,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val outerPort = WgProbe.freePort()
        val configJson = CfXrayConfig.build(
            settings = prefs,
            socksAddress = "127.0.0.1",
            socksPort = outerPort,
            tunMtu = RELAY_MTU,
            nativeTun = false,
            iranDirect = false,
            ipv6 = !settings.ipv4Only,
        )
        val cfgFile = File(app.filesDir, "xray-cloudflare-outer.json").apply { writeText(configJson) }
        publish(CfPhase.CONNECTING, "راه‌اندازی لایهٔ اول ($label)…", label)
        startXrayProcess(cfgFile, outerPort)

        val legLog: (String) -> Unit = { AppLogRepository.info(LogSource.SERVICE, "[CLOUDFLARE] $it") }
        val region = CfEngineSettings.normalizeRegion(prefs.exitRegion)
        val inner: InnerLeg = when (prefs.exitMode) {
            CfExitMode.PSIPHON -> PsiphonInnerLeg(
                service = service,
                outer = ChainOuter.WARP,
                log = legLog,
                preferredRegion = region.ifEmpty { null },
            )
            CfExitMode.TOR -> {
                val torStore = TorEngineStore.get(app)
                torStore.save(
                    torStore.snapshot().copy(
                        exitCountryCode = region.lowercase(),
                        exitStrict = region.isNotEmpty(),
                    ),
                )
                TorInnerLeg(app, legLog)
            }
            else -> error("unexpected exit mode ${prefs.exitMode}")
        }
        innerLeg = inner

        val attempts = inner.attempts()
        require(attempts.isNotEmpty()) { "مسیر خروجی برای ${prefs.exitMode.labelFa} پیدا نشد" }

        var innerPort = 0
        var lastError: Throwable? = null
        for (attempt in attempts) {
            coroutineContext.ensureActive()
            publish(CfPhase.CONNECTING, "اتصال لایهٔ خروج (${prefs.exitMode.labelFa})…", label)
            val candidatePort = WgProbe.freePort()
            val res = runCatching { inner.start(attempt, outerPort, candidatePort) }
            val bound = res.getOrNull()
            if (bound != null && bound > 0) {
                innerPort = bound
                break
            }
            lastError = res.exceptionOrNull()
            if (lastError is CancellationException) throw lastError
            runCatching { inner.stop() }
        }
        if (innerPort <= 0) {
            throw lastError ?: IllegalStateException("خروجی ${prefs.exitMode.labelFa} وصل نشد")
        }

        val latency = LivePing.measure("127.0.0.1", innerPort, PROBE_TIMEOUT_MS)
            ?: LivePing.measure("127.0.0.1", innerPort, PROBE_TIMEOUT_MS)
            ?: throw IllegalStateException("پاسخی از خروجی ${prefs.exitMode.labelFa} دریافت نشد")

        val front = when {
            proxyMode -> settings.socksPort
            iranDirect -> WgProbe.freePort()
            else -> innerPort
        }
        if (iranDirect || proxyMode) {
            DomesticDirect.ensure(app)
            DomesticDirect.applyEnabled(iranDirect)
            check(DomesticSocksSplit.start(front, innerPort)) {
                "Iran split failed on $front -> $innerPort"
            }
        }
        val s = Session(front, proxyMode, externalExit = true, split = iranDirect || proxyMode, modeLabel = label)
        if (!proxyMode) startTunRelay(settings, backend, front, establishTun)
        session = s
        CfStatusStore.socksPort = front
        publish(CfPhase.CONNECTED, "وصل شد · $label", label, latency)
        AppLogRepository.success(
            LogSource.SERVICE,
            "[CLOUDFLARE] connected ($label) ${latency}ms in ${SystemClock.elapsedRealtime() - started}ms split=${s.split}",
        )
    }

    private fun startXrayController(config: String, descriptor: ParcelFileDescriptor) {
        initRuntime(app)
        val core = Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0L
            override fun shutdown(): Long = 0L
            override fun onEmitStatus(code: Long, message: String?): Long {
                if (!message.isNullOrBlank()) {
                    AppLogRepository.debug(LogSource.SERVICE, "[CLOUDFLARE] status=$code: $message")
                }
                return 0L
            }
        })
        controller = core
        core.startLoop(config, descriptor.fd)
        check(core.isRunning) { "هسته Xray برای Cloudflare اجرا نشد" }
    }

    private suspend fun startXrayProcess(configFile: File, socksPort: Int) {
        val binary = File(app.applicationInfo.nativeLibraryDir, "libxray.so")
        check(binary.isFile) { "فایل libxray.so در این نسخه موجود نیست" }
        val proc = ProcessBuilder(binary.absolutePath, "run", "-config", configFile.absolutePath)
            .directory(app.filesDir)
            .redirectErrorStream(true)
            .startTracked("xray-cf", app)
        xrayProcess = proc
        Thread {
            runCatching {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) AppLogRepository.info(LogSource.PROXY, "[CLOUDFLARE] ${line.take(200)}")
                    }
                }
            }
        }.apply { isDaemon = true; name = "cf-xray-log"; start() }

        val deadline = SystemClock.elapsedRealtime() + START_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            check(isAlive(proc)) { "Xray هنگام شروع متوقف شد" }
            val ready = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", socksPort), 400)
                    s.soTimeout = 400
                    s.getOutputStream().write(byteArrayOf(5, 1, 0))
                    s.getInputStream().read() == 5 && s.getInputStream().read() == 0
                }
            }.getOrDefault(false)
            if (ready) return
            delay(150L)
        }
        error("پورت SOCKS5 برای Cloudflare در زمان مجاز باز نشد")
    }

    private fun startTunRelay(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        frontPort: Int,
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
                SocksTunRelay.Config(frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "cloudflare/hev.yml" to TorTunRelayConfig.yaml(
                    mtu = mtu,
                    socksPort = frontPort,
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
        isRunning() && LivePing.measure("127.0.0.1", port, 6_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        CfStatusStore.socksPort = 0
        runCatching { tunRelay.stop() }
        runCatching { controller?.stopLoop() }
        controller = null
        tun?.let { runCatching { it.close() } }
        tun = null
        stopXrayProcess()
        val leg = innerLeg
        innerLeg = null
        if (leg != null) {
            Thread { runCatching { kotlinx.coroutines.runBlocking { leg.stop() } } }
                .apply { isDaemon = true; name = "cf-stop-inner"; start() }
        }
        up = 0L
        down = 0L
    }

    private suspend fun stopLocked() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        CfStatusStore.socksPort = 0
        runCatching { tunRelay.stop() }
        runCatching { controller?.stopLoop() }
        controller = null
        tun?.let { runCatching { it.close() } }
        tun = null
        stopXrayProcess()
        val leg = innerLeg
        innerLeg = null
        if (leg != null) runCatching { leg.stop() }
        up = 0L
        down = 0L
    }

    private fun stopXrayProcess() {
        val p = xrayProcess ?: return
        xrayProcess = null
        runCatching { p.destroy() }
        if (!runCatching { p.waitFor(1_500L, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { p.destroyForcibly() }
            runCatching { p.waitFor(1_000L, TimeUnit.MILLISECONDS) }
        }
        runCatching { p.inputStream.close() }
        runCatching { p.errorStream.close() }
        runCatching { p.outputStream.close() }
    }

    private fun isAlive(proc: Process?): Boolean = proc != null && runCatching { proc.isAlive }.getOrDefault(false)

    private fun buildLabel(prefs: CfEngineSettings): String {
        val base = if (prefs.connectionType == CfConnectionType.WARP && prefs.warpOverVless) {
            "VLESS → WARP"
        } else {
            prefs.connectionType.labelFa
        }
        val exit = when (prefs.exitMode) {
            CfExitMode.SELF -> ""
            CfExitMode.PSIPHON -> if (prefs.exitRegion.isNotEmpty()) " → Psiphon (${prefs.exitRegion})" else " → Psiphon"
            CfExitMode.TOR -> if (prefs.exitRegion.isNotEmpty()) " → Tor (${prefs.exitRegion})" else " → Tor"
            CfExitMode.CHAIN -> " → زنجیره"
        }
        return base + exit
    }

    private fun publish(phase: CfPhase, detail: String, label: String, latency: Long? = null) {
        CfStatusStore.update {
            it.copy(phase = phase, detail = detail, modeLabel = label, latencyMs = latency ?: it.latencyMs)
        }
    }

    companion object {
        private const val START_TIMEOUT_MS = 15_000L
        private const val PROBE_TIMEOUT_MS = 8_000
        const val RELAY_MTU = 1400

        @Volatile private var runtimeReady = false
        private fun initRuntime(context: android.content.Context) {
            if (runtimeReady) return
            synchronized(this) {
                if (runtimeReady) return
                Seq.setContext(context.applicationContext)
                Libv2ray.initCoreEnv(context.filesDir.absolutePath, "dWFjLXNuaS1zcG9vZmVyLW5hdGl2ZS10dW4ta2V5ISE")
                runtimeReady = true
            }
        }
    }
}


package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.runtime.startTracked
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.telephony.TelephonyManager
import com.uacspoofer.mobile.engine.direct.shape.NetworkRecipeMemory
import com.uacspoofer.mobile.engine.direct.shape.ShapeRecipe
import com.uacspoofer.mobile.engine.direct.shape.ShapingRelay
import com.uacspoofer.mobile.engine.pow.PowRegions
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.mci.DomesticDirect
import com.uacspoofer.mobile.settings.AdvancedSettingsData
import com.uacspoofer.mobile.settings.NetworkGuardStore
import com.uacspoofer.mobile.vpn.SocksDnsProbe
import com.uacspoofer.mobile.vpn.TunPacketFilter
import com.uacspoofer.mobile.vpn.TunStats
import com.uacspoofer.mobile.vpn.VpnPauseStore
import go.Seq
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.uacspoofer.mobile.vpn.abortableBlocking
import com.uacspoofer.mobile.vpn.raceTargets
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray

/**
 * Runs engine 4 on the same bundled Xray core engine 1 uses (libv2ray for the TUN, libxray.so
 * for proxy mode), with a config that has no server at all.
 */
class DirectConnectionCoordinator(private val context: VpnService) {
    private var controller: CoreController? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var process: Process? = null
    private val maskProcesses = mutableListOf<Process>()
    private val dnsProbe = SocksDnsProbe()
    private val dnsSelector = DirectDnsSelector(dnsProbe)
    private var selectedDns: DirectDnsSelection? = null
    private val learner by lazy {
        DirectStrategyLearner(FileStrategyStatsPersistence(File(context.filesDir, "direct-strategy-stats.dat")))
    }
    private val shapeMemory by lazy {
        NetworkRecipeMemory(File(context.filesDir, NetworkRecipeMemory.FILE_NAME))
    }
    private var activeStrategy: DirectStrategy? = null
    private var activeRecipe: ShapeRecipe? = null
    private var activeRelay: ShapingRelay? = null
    private var activeNetworkKey: String = "default"
    private var activeShapeNetworkKey: String = "default"
    private var sessionStartedElapsedMs: Long = 0L
    private var up = 0L
    private var down = 0L
    @Volatile private var port = 0
    private val wireGuard = DirectWireGuard(context)
    private val countryExit = DirectCountryExit(context)
    private var exitSocksPort: Int? = null
    /** Optional NullDPI sidecar (DIRECT switch): when on, Xray's direct traffic leaves through its local SOCKS5. */
    @Volatile private var nullDpi: NullDpiSidecar? = null
    private var exitCountryCode = ""
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var throughputJob: Job? = null

    private fun scheduleThroughputScore(networkKey: String, strategyId: String, s: AdvancedSettingsData) {
        throughputJob?.cancel()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(s.socksAddress, s.socksPort))
        throughputJob = backgroundScope.launch {
            delay(DirectStartupPolicy.THROUGHPUT_SCORE_DELAY_MS)
            val throughput = runCatching { DirectThroughputProber.measure(proxy) }.getOrNull() ?: return@launch
            ensureActive()
            learner.recordEvaluation(networkKey, strategyId, throughput)
            AppLogRepository.info(
                LogSource.DIRECT,
                "Direct strategy $strategyId scored: ${throughput.bytesDownloaded}B in ${throughput.elapsedMs}ms (after connect)",
            )
        }
    }

    suspend fun connect(
        advanced: AdvancedSettingsData,
        proxyMode: Boolean,
        establishTun: () -> ParcelFileDescriptor?,
    ) {
        val settings = DirectEngineStore.get(context).snapshot()
        val s = advanced.validated()
        stop()
        try {
            connectOnce(settings, s, proxyMode, establishTun)
        } catch (error: Throwable) {
            if (error !is CancellationException) {
                AppLogRepository.warning(
                    LogSource.DIRECT,
                    "[DIRECT] connect failed (${error.javaClass.simpleName}): ${error.message.orEmpty().take(300)}",
                )
            }
            throw error
        }
    }

    private suspend fun connectOnce(
        settings: DirectEngineSettings,
        s: AdvancedSettingsData,
        proxyMode: Boolean,
        establishTun: () -> ParcelFileDescriptor?,
    ) {
        connectWithLegFallback(
            chained = settings.wireGuardOverDirect,
            connectChained = {
                verifyDirectStartup(
                    start = { skipIp -> startAndVerify(settings, s, proxyMode, establishTun, skipIp) },
                    selectedCarrier = { if (settings.wireGuardOverDirect) wireGuard.selectedCarrierIp() else null },
                    prepareRetry = { failedCarrier, detail ->
                        AppLogRepository.warning(
                            LogSource.DIRECT,
                            "[DIRECT] startup verification failed via $failedCarrier; trying another route: $detail",
                        )
                        // Keep capturing VPN traffic while the replacement carrier starts.
                        stopConnection(keepTun = true)
                    },
                )
            },
            connectPlain = { failure ->
                AppLogRepository.warning(
                    LogSource.DIRECT,
                    "[DIRECT] WARP leg over Direct did not come up (${failure.message.orEmpty().take(160)}); " +
                        "continuing on Direct alone for this session",
                )
                DirectStatusStore.update(DirectPhase.BUILDING, 15, "WARP leg failed; using Direct alone")
                stopConnection(keepTun = true)
                val plain = settings.copy(wireGuardOverDirect = false)
                val result = startAndVerify(plain, s, proxyMode, establishTun, excludedCarrierIp = null)
                check(result.ok) { "Direct DNS or HTTPS check failed without the WARP leg (${result.detail})" }
            },
        )
    }

    private suspend fun startAndVerify(
        settings: DirectEngineSettings,
        s: AdvancedSettingsData,
        proxyMode: Boolean,
        establishTun: () -> ParcelFileDescriptor?,
        excludedCarrierIp: String?,
        excludedRecipeIds: Set<String> = emptySet(),
        allowNullDpi: Boolean = true,
    ): ProbeResult {
        DirectStatusStore.setDnsSelection(null)
        val networkKey = currentNetworkKey()
        val shapeNetworkKey = currentShapeNetworkKey()
        val strategy = learner.selectStrategy(networkKey)
        val chainedPort = if (settings.wireGuardOverDirect) {
            val detail = if (excludedCarrierIp == null) "Preparing WireGuard over Direct" else "Trying another route"
            DirectStatusStore.update(DirectPhase.BUILDING, 10, detail)
            wireGuard.start(settings, excludedCarrierIp)
        } else null
        val nullDpiPort = if (allowNullDpi && chainedPort == null && NullDpiSettings.load(context).enabled && NullDpiSidecar.isBundled(context)) {
            DirectStatusStore.update(DirectPhase.BUILDING, 12, "Starting NullDPI")
            runCatching { NullDpiSidecar.start(context) }
                .onFailure { AppLogRepository.warning(LogSource.DIRECT, "[DIRECT] NullDPI failed to start (${it.message.orEmpty().take(160)}); continuing with plain Direct", it) }
                .getOrNull()
                ?.also { nullDpi = it }
                ?.port
        } else null
        val region = if (chainedPort != null) PowRegions.egressRegion(settings.exitCountryCode) else null
        val selectedExitPort = if (region != null) countryExit.allocatePort() else (chainedPort ?: nullDpiPort)
        val shapeSelection = if (chainedPort == null && nullDpiPort == null) {
            DirectStatusStore.update(DirectPhase.BUILDING, 15, "Selecting TLS traffic shaping recipe")
            DirectShapeSelector.selectRecipe(
                networkKey = shapeNetworkKey,
                excludedRecipeIds = excludedRecipeIds,
                prober = { recipe, timeoutMs -> probeShapeRecipe(recipe, timeoutMs) },
                memory = shapeMemory,
            ).also { sel ->
                for (ev in sel.events) {
                    if (ev.isWarning) AppLogRepository.warning(LogSource.DIRECT, ev.messageFa)
                    else AppLogRepository.info(LogSource.DIRECT, ev.messageFa)
                }
            }
        } else null
        val dns = if (settings.autoSelectDns) {
            if (chainedPort != null && region != null && selectedExitPort != null) {
                DirectStatusStore.update(DirectPhase.STARTING, 35, "Connecting selected exit")
                countryExit.start(chainedPort, region, selectedExitPort)
            }
            DirectStatusStore.update(DirectPhase.STARTING, 45, "Testing secure DNS")
            val resolverProxy = selectedExitPort?.let { Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", it)) }
                ?: Proxy.NO_PROXY
            dnsSelector.select(resolverProxy).also {
                DirectStatusStore.setDnsSelection(it)
                AppLogRepository.info(
                    LogSource.DIRECT,
                    it?.let {
                        "Direct DNS selected: ${it.resolver.id} ${it.latencyMs}ms ipv6=${it.hasWorkingIpv6}"
                    } ?: "Direct DNS selection: no resolver passed, using configured DNS",
                )
            }
        } else null
        synchronized(this) {
            selectedDns = dns
            activeStrategy = strategy
            activeRecipe = shapeSelection?.recipe
            activeNetworkKey = networkKey
            activeShapeNetworkKey = shapeNetworkKey
            sessionStartedElapsedMs = SystemClock.elapsedRealtime()
            exitSocksPort = selectedExitPort
            exitCountryCode = region.orEmpty()
            port = s.socksPort
            if (chainedPort == null) DirectStatusStore.update(DirectPhase.BUILDING, 20, "Building direct TLS routes")
            AppLogRepository.info(
                LogSource.DIRECT,
                "Direct: strategy=${strategy.id} shape=${activeRecipe?.id ?: "none"} adaptive=${settings.adaptiveClientHello} manual=${settings.fragmentEnabled}",
            )
            val detail = when {
                chainedPort != null -> "WireGuard handshake and data verified via Direct"
                else -> "Starting Xray with direct outbounds (${activeRecipe?.id ?: strategy.id})"
            }
            DirectStatusStore.update(DirectPhase.STARTING, 50, detail)
            val attempt = runCatching { start(strategy, settings, s, proxyMode, noise = true, establishTun) }
            if (attempt.isFailure && (settings.udpNoise || strategy is DirectStrategy.UdpNoise || strategy is DirectStrategy.Mixed)) {
                AppLogRepository.warning(LogSource.DIRECT, "Direct: retrying startup without UDP noise", attempt.exceptionOrNull())
                stopLocked(keepTun = excludedCarrierIp != null)
                start(strategy, settings, s, proxyMode, noise = false, establishTun)
            } else {
                attempt.getOrThrow()
            }
        }

        if (!settings.autoSelectDns && chainedPort != null && region != null && selectedExitPort != null) {
            DirectStatusStore.update(DirectPhase.STARTING, 60, "Connecting Psiphon exit $region through WireGuard")
            countryExit.start(chainedPort, region, selectedExitPort)
        }
        DirectStatusStore.update(DirectPhase.CHECKING, 75, "Checking DNS and HTTPS payload")
        val rounds = when {
            region != null -> 8
            settings.adaptiveClientHello -> 3
            else -> 2
        }
        suspend fun verifyRound(round: Int): ProbeResult {
            val started = SystemClock.elapsedRealtime()
            val result = verify(s, probeTimeoutMs = DirectChainPolicy.probeTimeoutMs(chainedPort != null))
            if (!result.ok) {
                AppLogRepository.debug(
                    LogSource.DIRECT,
                    "Direct DNS/HTTPS startup check $round/$rounds failed after " +
                        "${SystemClock.elapsedRealtime() - started} ms: ${result.detail}",
                )
            }
            return result
        }
        var result = verifyRound(1)
        for (round in 1 until rounds) {
            if (result.ok) break
            delay(if (region != null) 1_000 else 300)
            result = verifyRound(round + 1)
        }
        if (result.ok) {
            if (chainedPort != null) wireGuard.rememberVerifiedCompatibilityRoute()
            shapeSelection?.recipe?.let { shapeMemory.recordSuccess(shapeNetworkKey, it.id) }
            if (learner.needsReevaluation(networkKey, strategy.id)) {
                // The 1 MB strategy score is for the learner, not for this connect: it used to
                // hold "connected" for up to 8 s (owner log 19:22:13-21). It now runs after the
                // session is up and is dropped if the session ends first.
                scheduleThroughputScore(networkKey, strategy.id, s)
            }
            AppLogRepository.success(LogSource.DIRECT, "Direct DNS and HTTPS verified: ${result.detail}")
        } else {
            AppLogRepository.warning(
                LogSource.DIRECT,
                "[DIRECT] startup checks failed (wireguard=${chainedPort != null} nulldpi=${nullDpiPort != null} " +
                    "shape=${shapeSelection?.recipe?.id ?: "none"}): ${result.detail.take(240)}",
            )
            if (nullDpiPort != null) {
                // NullDPI came up but carried nothing on this network. Plain Direct (with its own
                // TLS shaping ladder) is the next rung instead of failing the whole engine.
                AppLogRepository.warning(LogSource.DIRECT, "[DIRECT] retrying without NullDPI")
                stopConnection(keepTun = true)
                return startAndVerify(
                    settings = settings,
                    s = s,
                    proxyMode = proxyMode,
                    establishTun = establishTun,
                    excludedCarrierIp = excludedCarrierIp,
                    excludedRecipeIds = excludedRecipeIds,
                    allowNullDpi = false,
                )
            }
            learner.recordFailure(networkKey, strategy.id)
            val failedRecipe = shapeSelection?.recipe
            if (failedRecipe != null) {
                shapeMemory.recordFailure(shapeNetworkKey, failedRecipe.id)
                if (shapeSelection.fromMemory && excludedRecipeIds.isEmpty()) {
                    shapeMemory.recordFailure(shapeNetworkKey, failedRecipe.id)
                    AppLogRepository.warning(
                        LogSource.DIRECT,
                        "روش عبور ${failedRecipe.id} دو بار ناموفق بود؛ انتخاب روش جایگزین",
                    )
                    stopConnection(keepTun = true)
                    return startAndVerify(
                        settings = settings,
                        s = s,
                        proxyMode = proxyMode,
                        establishTun = establishTun,
                        excludedCarrierIp = excludedCarrierIp,
                        excludedRecipeIds = excludedRecipeIds + failedRecipe.id,
                        allowNullDpi = allowNullDpi,
                    )
                }
            }
        }
        return result
    }

    private suspend fun probeShapeRecipe(recipe: ShapeRecipe, timeoutMs: Long): ShapeProbeOutcome =
        withContext(Dispatchers.IO) {
            val relay = ShapingRelay(
                recipe = recipe,
                protect = { sock -> context.protect(sock) || descriptor == null },
                fixedTarget = InetSocketAddress(SHAPE_PROBE_IP, 443),
                firstReadTimeoutMs = timeoutMs.toInt(),
                connectTimeoutMs = timeoutMs.toInt(),
            )
            val started = SystemClock.elapsedRealtime()
            try {
                val relayPort = relay.start()
                val raw = Socket()
                try {
                    raw.soTimeout = timeoutMs.toInt()
                    raw.connect(InetSocketAddress("127.0.0.1", relayPort), timeoutMs.toInt())
                    val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                        .createSocket(raw, SHAPE_PROBE_HOST, 443, true) as SSLSocket
                    ssl.soTimeout = timeoutMs.toInt()
                    ssl.startHandshake()
                    val ms = (SystemClock.elapsedRealtime() - started).toInt().coerceAtLeast(1)
                    runCatching { ssl.close() }
                    ShapeProbeOutcome(success = true, latencyMs = ms, detail = "TLS OK")
                } finally {
                    runCatching { raw.close() }
                }
            } catch (t: Throwable) {
                val msg = t.message?.lineSequence()?.firstOrNull().orEmpty().take(80)
                ShapeProbeOutcome(success = false, detail = "${t.javaClass.simpleName} $msg".trim())
            } finally {
                relay.stop()
            }
        }

    data class ProbeResult(val ok: Boolean, val detail: String)

    suspend fun verify(
        settings: AdvancedSettingsData,
        tryLightCheck: Boolean = false,
        probeTimeoutMs: Int = PROBE_TIMEOUT_MS,
    ): ProbeResult = coroutineScope {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(settings.socksAddress, settings.socksPort))
        if (tryLightCheck) {
            val light = withContext(Dispatchers.IO) { probe(PROBE_URLS.last(), proxy, timeoutMs = 2_000) }
            if (light.ok) return@coroutineScope light
        }
        val dns = async { dnsProbe.verify(settings, socketTimeoutMs = probeTimeoutMs) }
        val parallelDoh = async {
            val resolvers = listOfNotNull(selectedDns?.resolver, selectedDns?.secondaryResolver)
            if (resolvers.isNotEmpty()) {
                dnsSelector.queryParallel("www.google.com", proxy, resolvers) != null
            } else {
                false
            }
        }
        // Done as soon as one site carried payload; the other sites no longer hold the check
        // until their read timeout (owner log 19:22:17: m.youtube.com OK, three timed out).
        val https = raceTargets(
            PROBE_URLS.map { url -> suspend { abortableBlocking { register -> probe(url, proxy, probeTimeoutMs, register = register) } } },
            isSuccess = { it.ok },
            graceMs = 0L,
        ).filterNotNull()
        val dnsResult = dns.await()
        val parallelOk = parallelDoh.await()
        ProbeResult(
            (dnsResult.success || parallelOk) && https.any { it.ok },
            "DNS=${if (dnsResult.success || parallelOk) "OK" else dnsResult.detail}; ${https.joinToString(" ") { it.detail }}",
        )
    }

    private fun probe(
        url: String,
        proxy: Proxy,
        timeoutMs: Int = PROBE_TIMEOUT_MS,
        register: (abort: () -> Unit) -> Unit = {},
    ): ProbeResult {
        val target = URL(url)
        val started = android.os.SystemClock.elapsedRealtime()
        return runCatching {
            val conn = target.openConnection(proxy) as HttpsURLConnection
            register { runCatching { conn.disconnect() } }
            try {
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.setRequestProperty("Connection", "close")
                val status = conn.responseCode
                val payload = if (status in 200..299) conn.inputStream.use { it.read(ByteArray(256)) } else 0
                val ms = android.os.SystemClock.elapsedRealtime() - started
                ProbeResult(payload > 0, "${target.host}=$status/${payload.coerceAtLeast(0)}B/${ms}ms")
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            val failure = it.cause?.message ?: it.message
            ProbeResult(false, "${target.host}=${it.javaClass.simpleName} ${failure.orEmpty().lineSequence().firstOrNull().orEmpty().take(120)}")
        }
    }

    private fun start(
        strategy: DirectStrategy,
        settings: DirectEngineSettings,
        s: AdvancedSettingsData,
        proxyMode: Boolean,
        noise: Boolean,
        establishTun: () -> ParcelFileDescriptor?,
    ) {
        val config = writeConfig(strategy, settings, s, proxyMode, noise)
        if (proxyMode) {
            startProcess()
            return
        }
        val tun = descriptor ?: checkNotNull(establishTun()) { "VpnService.Builder.establish returned null" }
        descriptor = tun
        startController(config, tun)
        AppLogRepository.info(LogSource.TUN, "Direct TUN started (MTU ${s.tunMtu}, strategy=${strategy.id}, noise=$noise)")
    }

    private fun writeConfig(
        strategy: DirectStrategy,
        settings: DirectEngineSettings,
        s: AdvancedSettingsData,
        proxyMode: Boolean,
        noise: Boolean,
    ): String {
        DomesticDirect.ensure(context)
        DomesticDirect.applyEnabled(NetworkGuardStore.get(context).snapshot().iranDirect)
        stopMasks()
        stopRelay()
        val recipe = activeRecipe
        val relayPort = if (exitSocksPort == null && !VpnPauseStore.isPaused() && recipe != null && !recipe.mapsCleanlyToXray) {
            ShapingRelay(
                recipe = recipe,
                protect = { sock -> context.protect(sock) || descriptor == null },
                fixedTarget = null,
            ).also {
                activeRelay = it
            }.start()
        } else null
        val masks = if (exitSocksPort == null && settings.adaptiveClientHello && !VpnPauseStore.isPaused() && recipe == null) {
            startMasks(settings.ipv6 || selectedDns?.hasWorkingIpv6 == true)
        } else emptyMap()
        return DirectXrayConfig.build(
            strategy = strategy,
            raw = settings,
            socksAddress = s.socksAddress,
            socksPort = s.socksPort,
            tunMtu = s.tunMtu,
            nativeTun = !proxyMode,
            noiseAllowed = noise,
            maskPorts = masks,
            wireGuardSocksPort = exitSocksPort,
            countryExit = exitCountryCode.isNotEmpty(),
            sessionDns = selectedDns?.resolver,
            secondaryDns = selectedDns?.secondaryResolver,
            hasWorkingIpv6 = selectedDns?.hasWorkingIpv6 ?: settings.ipv6,
            tcpFastOpenSupported = true,
            geoFilesDir = context.filesDir,
            shapeRecipe = recipe,
            shapeRelayPort = relayPort,
        ).also { File(context.filesDir, "xray-direct.json").writeText(it) }
    }

    private fun startMasks(ipv6: Boolean): Map<String, Int> {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libbyedpi.so")
        if (!binary.isFile) return emptyMap()
        val loopback = InetAddress.getByName("127.0.0.1")
        val ports = mutableMapOf<String, Int>()
        for ((name, options) in DirectXrayConfig.localMasks) {
            runCatching {
                val port = ServerSocket(0, 1, loopback).use { it.localPort }
                val command = listOf(
                    binary.absolutePath, "--ip", loopback.hostAddress, "--port", port.toString(),
                    "--no-udp", "--no-domain",
                ) + (if (ipv6) emptyList() else listOf("--no-ipv6")) + options
                val child = ProcessBuilder(command).redirectErrorStream(true).startTracked("direct-$name", context)
                Thread {
                    runCatching { child.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { AppLogRepository.debug(LogSource.DIRECT, "Direct $name: $it") }
                    } }
                }.apply { isDaemon = true }.start()
                if (awaitMaskReady(child, loopback, port)) {
                    maskProcesses += child
                    ports[name] = port
                } else {
                    stopProcess(child)
                    AppLogRepository.warning(LogSource.DIRECT, "Direct $name skipped: helper did not answer SOCKS5")
                }
            }.onFailure { AppLogRepository.warning(LogSource.DIRECT, "Direct could not start $name", it) }
        }
        return ports
    }

    private fun awaitMaskReady(child: Process, address: InetAddress, port: Int): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 400L
        while (isAliveCompat(child) && SystemClock.elapsedRealtime() < deadline) {
            val ready = runCatching {
                Socket().use { socket ->
                    socket.soTimeout = 80
                    socket.connect(InetSocketAddress(address, port), 80)
                    socket.getOutputStream().write(byteArrayOf(5, 1, 0))
                    val input = socket.getInputStream()
                    input.read() == 5 && input.read() == 0
                }
            }.getOrDefault(false)
            if (ready) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun stopMasks() {
        for (child in maskProcesses) stopProcess(child)
        maskProcesses.clear()
    }

    private fun stopRelay() {
        activeRelay?.stop()
        activeRelay = null
    }

    private fun startController(config: String, tun: ParcelFileDescriptor) {
        initRuntime(context)
        val core = Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0L
            override fun shutdown(): Long = 0L
            override fun onEmitStatus(code: Long, message: String?): Long {
                if (!message.isNullOrBlank()) AppLogRepository.debug(LogSource.DIRECT, "Direct status=$code: $message")
                return 0L
            }
        })
        controller = core
        core.startLoop(config, tun.fd)
        check(core.isRunning) { "Native Xray core did not enter running state" }
    }

    private fun startProcess() {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libxray.so")
        check(binary.isFile) { "Xray binary missing" }
        val config = File(context.filesDir, "xray-direct.json")
        val p = ProcessBuilder(binary.absolutePath, "run", "-config", config.absolutePath)
            .directory(context.filesDir).redirectErrorStream(true).startTracked("xray-direct", context)
        process = p
        Thread {
            runCatching { p.inputStream.bufferedReader().useLines { it.forEach { line -> AppLogRepository.info(LogSource.DIRECT, line) } } }
        }.apply { isDaemon = true }.start()
        Thread.sleep(350)
        check(isAliveCompat(p)) { "Xray exited during startup" }
    }

    /**
     * Rebuild Direct routing on the existing TUN fd (Pause/Resume). Does not call establishTun.
     */
    @Synchronized
    fun reloadKeepingTun(advanced: AdvancedSettingsData) {
        val tun = checkNotNull(descriptor) { "Direct TUN is not established" }
        val settings = DirectEngineStore.get(context).snapshot()
        val s = advanced.validated()
        val strategy = activeStrategy ?: learner.selectStrategy(activeNetworkKey)
        val config = writeConfig(strategy, settings, s, proxyMode = false, noise = settings.udpNoise || strategy is DirectStrategy.UdpNoise || strategy is DirectStrategy.Mixed)
        val paused = VpnPauseStore.isPaused()
        val pauseOk = !paused || (config.contains("\"network\":\"tcp,udp\"") && config.contains("direct-plain"))
        AppLogRepository.info(
            LogSource.TUN,
            "Direct reloadKeepingTun pause=$paused pauseRulePresent=$pauseOk",
        )
        val old = controller
        controller = null
        runCatching { old?.stopLoop() }
            .onFailure { AppLogRepository.warning(LogSource.DIRECT, "Direct stop before reload failed", it) }
        startController(config, tun)
        TunPacketFilter.setEngineQuicRejection((strategy.blockQuic || settings.blockQuic) && !paused)
    }

    /** Proxy-mode Pause/Resume: rewrite config and restart the libxray process (no TUN). */
    @Synchronized
    fun reloadForPause(advanced: AdvancedSettingsData, proxyMode: Boolean) {
        if (!proxyMode) {
            reloadKeepingTun(advanced)
            return
        }
        val settings = DirectEngineStore.get(context).snapshot()
        val s = advanced.validated()
        val strategy = activeStrategy ?: learner.selectStrategy(activeNetworkKey)
        writeConfig(strategy, settings, s, proxyMode = true, noise = settings.udpNoise || strategy is DirectStrategy.UdpNoise || strategy is DirectStrategy.Mixed)
        stopProcess()
        startProcess()
        AppLogRepository.info(
            LogSource.DIRECT,
            "Direct proxy reloaded pause=${VpnPauseStore.isPaused()}",
        )
    }

    fun markConnected() = DirectStatusStore.update(
        DirectPhase.CONNECTED, 100,
        when {
            exitCountryCode.isNotEmpty() -> "WireGuard over Direct · verified exit $exitCountryCode"
            nullDpi != null -> "Direct + NullDPI · data verified"
            exitSocksPort != null -> "WireGuard over Direct · data verified"
            else -> "Direct (${activeRecipe?.id ?: activeStrategy?.id ?: "auto"}) · HTTPS reachability verified"
        },
        usingWireGuard = exitSocksPort != null && nullDpi == null,
        exitCountryCode = exitCountryCode,
    )

    suspend fun stop() = stopConnection(keepTun = false)

    private suspend fun stopConnection(keepTun: Boolean) {
        throughputJob?.cancel()
        throughputJob = null
        synchronized(this) {
            val strategy = activeStrategy
            if (strategy != null && sessionStartedElapsedMs > 0L) {
                val usedMs = (SystemClock.elapsedRealtime() - sessionStartedElapsedMs).coerceAtLeast(0L)
                learner.recordUsage(activeNetworkKey, strategy.id, usedMs)
            }
            stopLocked(keepTun)
            exitSocksPort = null
            exitCountryCode = ""
            selectedDns = null
            activeStrategy = null
            activeRecipe = null
            sessionStartedElapsedMs = 0L
        }
        nullDpi?.let { sidecar -> nullDpi = null; runCatching { sidecar.stop() } }
        try {
            countryExit.stop()
        } finally {
            wireGuard.stop()
        }
    }

    private fun stopLocked(keepTun: Boolean) {
        runCatching { controller?.stopLoop() }
        controller = null
        if (!keepTun) {
            runCatching { descriptor?.close() }
            descriptor = null
        }
        stopProcess()
        stopMasks()
        stopRelay()
        up = 0L
        down = 0L
    }

    private fun stopProcess() {
        val proc = process ?: return
        process = null
        stopProcess(proc)
    }

    private fun stopProcess(proc: Process) {
        runCatching { proc.destroy() }
        runCatching { waitForProcess(proc, 1_500L) }
        if (isAliveCompat(proc)) {
            if (android.os.Build.VERSION.SDK_INT >= 26) runCatching { proc.destroyForcibly() }
            else runCatching { proc.destroy() }
            runCatching { waitForProcess(proc, 1_000L) }
        }
    }

    @Synchronized
    fun isRunning(): Boolean = (exitSocksPort == null || (nullDpi?.isAlive ?: wireGuard.isRunning())) &&
        (exitCountryCode.isEmpty() || countryExit.isRunning()) &&
        (controller?.isRunning == true || process?.let { isAliveCompat(it) } == true)

    fun socksPort(): Int = port

    @Synchronized
    fun tunStats(): TunStats {
        val core = controller ?: return TunStats.ZERO
        for (tag in DirectXrayConfig.trafficTags) {
            up += runCatching { core.queryStats(tag, "uplink") }.getOrDefault(0L).coerceAtLeast(0L)
            down += runCatching { core.queryStats(tag, "downlink") }.getOrDefault(0L).coerceAtLeast(0L)
        }
        return TunStats(0L, up, 0L, down)
    }

    private fun currentNetworkKey(): String = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "default"
        val network = cm.activeNetwork ?: return "default"
        val caps = cm.getNetworkCapabilities(network) ?: return "default"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }.getOrDefault("default")

    @Suppress("DEPRECATION")
    private fun currentShapeNetworkKey(): String {
        val transport = currentNetworkKey()
        val identifier = runCatching {
            when (transport) {
                "wifi" -> {
                    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    wm?.connectionInfo?.ssid?.trim('"')
                }
                "cellular" -> {
                    val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    tm?.networkOperatorName
                }
                else -> null
            }
        }.getOrNull()
        return NetworkRecipeMemory.buildNetworkKey(transport, identifier)
    }

    private fun waitForProcess(proc: Process, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (isAliveCompat(proc) && System.currentTimeMillis() < deadline) {
            Thread.sleep(40)
        }
    }

    private fun isAliveCompat(proc: Process): Boolean = try {
        proc.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = DirectChainPolicy.PLAIN_PROBE_TIMEOUT_MS
        private const val SHAPE_PROBE_HOST = "cloudflare-dns.com"
        private const val SHAPE_PROBE_IP = "104.16.248.249"
        private val PROBE_URLS = listOf(
            "https://m.youtube.com/robots.txt",
            "https://x.com/robots.txt",
            "https://www.google.com/robots.txt",
            "https://www.cloudflare.com/cdn-cgi/trace",
        )
        @Volatile private var runtimeReady = false
        private fun initRuntime(context: Context) {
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

internal suspend fun verifyDirectStartup(
    start: suspend (excludedCarrierIp: String?) -> DirectConnectionCoordinator.ProbeResult,
    selectedCarrier: () -> String?,
    prepareRetry: suspend (failedCarrierIp: String, failureDetail: String) -> Unit,
) {
    val first = start(null)
    if (first.ok) return

    val failedCarrier = selectedCarrier()
        ?: error("Direct DNS or HTTPS check failed (${first.detail})")
    prepareRetry(failedCarrier, first.detail)
    currentCoroutineContext().ensureActive()
    val alternate = start(failedCarrier)
    check(alternate.ok) { "Direct DNS or HTTPS check failed on the alternate route (${alternate.detail})" }
}

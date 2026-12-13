package com.uacspoofer.mobile.engine.amnezia

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.uacspoofer.mobile.engine.foxy.FoxyPing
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AmneziaNoConfigException : IllegalStateException("هنوز هیچ کانفیگ Amnezia اضافه نشده است")

/**
 * Amnezia engine: the user's own AmneziaWG configs and the built-in pool ([AmneziaPool]) on the Amnezia core (amneziawg-go on a
 * userspace stack, served as a loopback SOCKS5), TUN -> hev/zeptun -> SOCKS, the relay Geph and
 * the WireGuard engine use. Iranian sites (.ir and the app's Iran list) leave directly through the
 * app's Iran split in front of the core when «Iranian sites direct» is on.
 *
 * Each attempt, logged under [AMNEZIA]:
 *  1. connect: start the core with the config (endpoint resolved by the app);
 *  2. handshake: wait for the core's first completed AmneziaWG handshake;
 *  3. a real request through the tunnel (WireGuard is UDP: only an answer proves the path);
 *  4. exit check: the exit country through the tunnel. An exit in Iran unblocks nothing, so that
 *     config is marked bad and the next one is tried.
 * The failure reason of every attempt is logged and kept with the config's result.
 *
 * Which configs: the one the user picked; on «automatic» the user's configs first, then the
 * built-in pool, each best measured first, configs with a bad exit last. With nothing imported the
 * engine still connects on first use from the pool alone.
 */
internal class AmneziaConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var core: AmneziaCore? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val config: AmneziaConfig,
        val enginePort: Int,
        val frontPort: Int,
        val proxyMode: Boolean,
        val split: Boolean,
        val exitCountry: String,
    )

    /** The port the device traffic enters (the Iran split in front of the core, or the core itself). */
    fun socksPort(): Int = session?.frontPort ?: 0

    fun isRunning(): Boolean {
        val s = session ?: return false
        return core?.isAlive == true && (s.proxyMode || tunRelay.isRunning())
    }

    /** Pause rides the Iran split's direct-only mode, so it needs the split in front. */
    fun supportsPause(): Boolean = session?.split == true

    fun tunStats(): TunStats = runCatching { tunRelay.stats() }.getOrDefault(TunStats.ZERO)

    fun activeLabel(): String = session?.let { "${it.config.name} · exit ${it.exitCountry.ifBlank { "?" }}" }.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!AmneziaCore.available(app)) throw AmneziaMissingException()
            val store = AmneziaStore.get(app)
            val library = store.snapshot()
            if (library.isEmpty) throw AmneziaNoConfigException()
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val attempts = plan(library)
            AppLogRepository.info(
                LogSource.SERVICE,
                "[AMNEZIA] connect: ${attempts.size} config(s) of ${library.configs.size} own + ${library.pool.size} built-in, " +
                    "${if (library.selected != null) "picked" else "automatic"}, split=${iranSplitOn()}",
            )
            var lastError: Throwable? = null
            val job = coroutineContext
            for ((n, config) in attempts.withIndex()) {
                coroutineContext.ensureActive()
                val tag = "${n + 1}/${attempts.size} ${config.name}${if (AmneziaPool.isPool(config.id)) " (built-in)" else ""}"
                publish(AmneziaPhase.CONNECTING, "اتصال به ${config.name}", config)
                val enginePort = WgProbe.freePort()
                val started = SystemClock.elapsedRealtime()
                var exitCountry = ""
                val result = runCatching {
                    // 1. connect
                    val ip = resolveEndpoint(config)
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[AMNEZIA] $tag connect ${maskHost(ip)}:${config.endpointPort} obfuscated=${config.hasObfuscation}" +
                            if (!config.hasObfuscation && library.junkForPlain) " (+junk)" else "",
                    )
                    val runtime = config.runtimeJson(enginePort, ip, library.junkForPlain, ipv4Only = true)
                    val c = AmneziaCore.start(app, runtime) { code ->
                        if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[AMNEZIA] core exited ($code)")
                    }
                    core = c
                    if (!c.awaitListening(LISTEN_BUDGET_MS)) {
                        throw IllegalStateException("core did not start: ${c.lastError ?: "no answer"}")
                    }
                    // 2. handshake
                    publish(AmneziaPhase.HANDSHAKE, "دست‌دادن AmneziaWG · ${config.name}", config)
                    val hs = c.awaitHandshake(HANDSHAKE_BUDGET_MS) { !job.isActive }
                        ?: throw IllegalStateException(
                            c.lastError?.let { "core: $it" } ?: "handshake did not complete in ${HANDSHAKE_BUDGET_MS / 1000}s (server unreachable, wrong keys or blocked)",
                        )
                    // 3. a real request through the tunnel
                    val latency = LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: throw IllegalStateException("handshake ok in ${hs}ms but no answer through the tunnel")
                    // 4. exit check
                    publish(AmneziaPhase.EXIT_CHECK, "بررسی کشور خروجی · ${config.name}", config)
                    val exit = AmneziaExitCheck.lookup(enginePort)
                    exitCountry = exit?.countryCode.orEmpty()
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[AMNEZIA] $tag exit check: ${exit?.let { "${it.countryCode} via ${it.via}" } ?: "unknown (lookup failed)"}",
                    )
                    if (AmneziaExitCheck.isBad(exit)) throw BadExitException()
                    latency
                }
                val latency = result.getOrNull()
                if (latency != null) {
                    val split = iranSplitOn()
                    val front = when {
                        proxyMode -> settings.socksPort
                        split -> WgProbe.freePort()
                        else -> enginePort
                    }
                    val s = Session(config, enginePort, front, proxyMode, split || proxyMode, exitCountry)
                    try {
                        if (split || proxyMode) {
                            DomesticDirect.ensure(app)
                            DomesticDirect.applyEnabled(split)
                            check(DomesticSocksSplit.start(front, enginePort)) { "Iran split failed on $front -> $enginePort" }
                        }
                        if (!proxyMode) startTun(settings, backend, s, establishTun)
                    } catch (error: Throwable) {
                        // The core is up but the device side failed: never leave it or the split running.
                        AppLogRepository.error(LogSource.SERVICE, "[AMNEZIA] tunnel setup failed after core start: ${error.message.orEmpty().take(160)}")
                        if (s.split) runCatching { DomesticSocksSplit.stop() }
                        stopCore()
                        throw error
                    }
                    session = s
                    AmneziaStatusStore.socksPort = front
                    runCatching {
                        store.recordResult(config.id, AmneziaResult(true, latency, System.currentTimeMillis(), exitCountry = exitCountry))
                    }
                    publish(AmneziaPhase.CONNECTED, "وصل شد · Amnezia · ${config.name}", config, exitCountry, latency)
                    AppLogRepository.success(
                        LogSource.SERVICE,
                        "[AMNEZIA] connected ${config.name} exit=${exitCountry.ifBlank { "?" }} ${latency}ms " +
                            "in ${SystemClock.elapsedRealtime() - started}ms split=${s.split}",
                    )
                    return@withLock
                }
                val error = result.exceptionOrNull()
                lastError = error
                val bad = error is BadExitException
                val reason = error?.message.orEmpty().take(160)
                AppLogRepository.warning(
                    LogSource.SERVICE,
                    if (bad) "[AMNEZIA] $tag failed: exit is in Iran; marked bad, trying the next config"
                    else "[AMNEZIA] $tag failed: $reason",
                )
                runCatching {
                    store.recordResult(
                        config.id,
                        AmneziaResult(false, null, System.currentTimeMillis(), reason, exitCountry = exitCountry, badExit = bad),
                    )
                }
                stopCore()
                if (error is kotlinx.coroutines.CancellationException) throw error
            }
            publish(AmneziaPhase.FAILED, "هیچ کانفیگ Amnezia وصل نشد")
            AppLogRepository.warning(LogSource.SERVICE, "[AMNEZIA] no config connected (${attempts.size} tried)")
            throw lastError ?: IllegalStateException("No Amnezia config connected")
        }
    }

    /** The configs this connect tries: [order], at most [MAX_ATTEMPTS]. */
    private fun plan(library: AmneziaLibrary): List<AmneziaConfig> = order(library).take(MAX_ATTEMPTS)

    private suspend fun resolveEndpoint(config: AmneziaConfig): String {
        val host = config.endpointHost.removeSurrounding("[", "]")
        if (isIpLiteral(host)) return host
        return FoxyPing.resolve(host)?.hostAddress ?: throw IllegalStateException("could not resolve the server name")
    }

    private fun iranSplitOn(): Boolean = runCatching { NetworkGuardStore.get(app).snapshot().iranDirect }.getOrDefault(false)

    private fun startTun(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        s: Session,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) {
        val mtu = (s.config.mtu ?: AmneziaConfig.DEFAULT_MTU).coerceIn(1280, 1420)
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) { "Android could not establish the VPN interface" }
        tun = descriptor
        try {
            // The core's SOCKS5 is CONNECT-only (no UDP ASSOCIATE), so UDP is refused at once and
            // QUIC apps fall back to TCP; DNS is answered by the relay's mapped DNS.
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "amnezia/hev.yml" to TorTunRelayConfig.yaml(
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
        core?.isAlive == true && LivePing.measure("127.0.0.1", port, 8_000) != null
    }

    fun stop() {
        session?.let { if (it.split) runCatching { DomesticSocksSplit.stop() } }
        session = null
        AmneziaStatusStore.socksPort = 0
        stopLocked()
    }

    private fun stopLocked() {
        runCatching { tunRelay.stop() }
        tun?.let { runCatching { it.close() } }
        tun = null
        stopCore()
    }

    private fun stopCore() {
        val c = core
        core = null
        c?.stop()
    }

    private fun publish(phase: AmneziaPhase, detail: String, config: AmneziaConfig? = null, country: String? = null, latency: Long? = null) {
        AmneziaStatusStore.update {
            it.copy(
                phase = phase, detail = detail,
                configId = config?.id ?: it.configId, configName = config?.name ?: it.configName,
                countryCode = country ?: it.countryCode, latencyMs = latency ?: it.latencyMs,
            )
        }
    }

    private class BadExitException : IllegalStateException("exit country is IR")

    companion object {
        const val LISTEN_BUDGET_MS = 5_000L
        /** WireGuard retries a lost initiation every 5 s: three rounds cover a lossy line. */
        const val HANDSHAKE_BUDGET_MS = 16_000L
        private const val PROBE_MS = 8_000
        /** «Automatic» stops after this many configs so a long list never keeps the user waiting. */
        const val MAX_ATTEMPTS = 6

        /**
         * Every config in the order «automatic» tries them. A config the user picked is tried alone
         * (even one marked bad: they asked for it). Otherwise the user's own configs come before the
         * built-in pool; within each, good results first by latency, then untested, then failed;
         * configs with an Iranian exit last of all. Pool configs start untested and one that fails
         * sinks below the untested ones, so successive connects walk on through the pool.
         */
        internal fun order(library: AmneziaLibrary): List<AmneziaConfig> {
            library.selected?.let { return listOf(it) }
            val results = library.results
            return (library.configs + library.pool).sortedWith(
                compareBy<AmneziaConfig>(
                    { results[it.id]?.badExit == true },
                    { AmneziaPool.isPool(it.id) },
                    {
                        when (results[it.id]?.ok) {
                            true -> 0
                            null -> 1
                            false -> 2
                        }
                    },
                    { results[it.id]?.latencyMs ?: Long.MAX_VALUE },
                ),
            )
        }

        internal fun isIpLiteral(host: String): Boolean =
            host.isNotEmpty() && (host.all { it.isDigit() || it == '.' } && host.count { it == '.' } == 3 ||
                host.contains(':') && host.all { it.isLetterOrDigit() || it == ':' || it == '.' })

        /** Server addresses stay out of the shared log: first two parts only. */
        internal fun maskHost(ip: String): String =
            if (ip.contains(':')) ip.split(':').take(2).joinToString(":") + ":…"
            else ip.split('.').take(2).joinToString(".") + ".x.x"
    }
}

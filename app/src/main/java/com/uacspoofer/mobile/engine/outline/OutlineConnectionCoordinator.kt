package com.uacspoofer.mobile.engine.outline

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

class OutlineNoKeyException : IllegalStateException("هنوز هیچ کلید Outline اضافه نشده است")

/**
 * Outline engine: Outline (Shadowsocks) keys, the user's own (with the salt prefix Outline keys
 * can carry) and the built-in pool of Shadowmere's public keys ([OutlinePool]), on the Outline
 * core (the Outline SDK client, served as a loopback SOCKS5), TUN -> hev/zeptun -> SOCKS, the relay the Amnezia and Geph engines use. Iranian sites (.ir and
 * the app's Iran list) leave directly through the app's Iran split in front of the core when
 * «Iranian sites direct» is on.
 *
 * Each attempt, logged under [OUTLINE]:
 *  1. connect: a dynamic key is fetched again (its last copy is used when that fails), the server
 *     name resolved by the app, the core started;
 *  2. handshake: the core's TCP reach to the server, then the first real request through it
 *     (Shadowsocks has no handshake of its own: only an answer proves the key and the path);
 *  3. exit check: the exit country through the tunnel. An exit in Iran unblocks nothing, so that
 *     key is marked bad and the next one is tried.
 * The failure reason of every attempt is logged and kept with the key's result.
 *
 * Which keys: the one the user picked; on «automatic» the user's keys first, then the built-in
 * pool, each best measured first, keys with a bad exit last. With nothing imported the engine
 * still connects on first use from the pool alone.
 */
internal class OutlineConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var core: OutlineCore? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val key: OutlineKey,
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

    fun activeLabel(): String = session?.let { "${it.key.name} · exit ${it.exitCountry.ifBlank { "?" }}" }.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!OutlineCore.available(app)) throw OutlineMissingException()
            val store = OutlineStore.get(app)
            val library = store.snapshot()
            if (library.isEmpty) throw OutlineNoKeyException()
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val attempts = plan(library)
            AppLogRepository.info(
                LogSource.SERVICE,
                "[OUTLINE] connect: ${attempts.size} key(s) of ${library.keys.size} own + ${library.pool.size} built-in, " +
                    "${if (library.selected != null) "picked" else "automatic"}, split=${iranSplitOn()}",
            )
            var lastError: Throwable? = null
            val job = coroutineContext
            for ((n, planned) in attempts.withIndex()) {
                coroutineContext.ensureActive()
                var key = planned
                val tag = "${n + 1}/${attempts.size} ${key.name}${if (OutlinePool.isPool(key.id)) " (built-in)" else ""}"
                publish(OutlinePhase.CONNECTING, "اتصال به ${key.name}", key)
                val enginePort = WgProbe.freePort()
                val started = SystemClock.elapsedRealtime()
                var exitCountry = ""
                val result = runCatching {
                    // 1. connect
                    key = refreshDynamic(store, key, tag)
                    val ip = resolveServer(key)
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[OUTLINE] $tag connect ${maskHost(ip)}:${key.port} ${key.method} prefix=${key.prefix != null} dynamic=${key.dynamic}",
                    )
                    val c = OutlineCore.start(app, key.runtimeJson(enginePort, ip)) { code ->
                        if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core exited ($code)")
                    }
                    core = c
                    if (!c.awaitListening(LISTEN_BUDGET_MS)) {
                        throw IllegalStateException("core did not start: ${c.lastError ?: "no answer"}")
                    }
                    // 2. handshake: TCP reach, then the first request through the server
                    publish(OutlinePhase.HANDSHAKE, "دست‌دادن Shadowsocks · ${key.name}", key)
                    when (val reach = c.awaitReach(REACH_BUDGET_MS) { !job.isActive }) {
                        is OutlineCore.Reach.Failed -> throw IllegalStateException("server did not accept TCP (${reach.reason})")
                        null -> throw IllegalStateException(c.lastError?.let { "core: $it" } ?: "no TCP answer from the server in ${REACH_BUDGET_MS / 1000}s")
                        is OutlineCore.Reach.Ok -> Unit
                    }
                    val latency = LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: throw IllegalStateException("server reached but no answer through it (wrong secret, blocked or server down)")
                    AppLogRepository.info(LogSource.SERVICE, "[OUTLINE] $tag handshake ok: first request through the server ${latency}ms")
                    // 3. exit check
                    publish(OutlinePhase.EXIT_CHECK, "بررسی کشور خروجی · ${key.name}", key)
                    val exit = OutlineExitCheck.lookup(enginePort)
                    exitCountry = exit?.countryCode.orEmpty()
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[OUTLINE] $tag exit check: ${exit?.let { "${it.countryCode} via ${it.via}" } ?: "unknown (lookup failed)"}",
                    )
                    if (OutlineExitCheck.isBad(exit)) throw BadExitException()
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
                    if (split || proxyMode) {
                        DomesticDirect.ensure(app)
                        DomesticDirect.applyEnabled(split)
                        check(DomesticSocksSplit.start(front, enginePort)) { "Iran split failed on $front -> $enginePort" }
                    }
                    val s = Session(key, enginePort, front, proxyMode, split || proxyMode, exitCountry)
                    if (!proxyMode) startTun(settings, backend, s, establishTun)
                    session = s
                    OutlineStatusStore.socksPort = front
                    runCatching {
                        store.recordResult(key.id, OutlineResult(true, latency, System.currentTimeMillis(), exitCountry = exitCountry))
                    }
                    publish(OutlinePhase.CONNECTED, "وصل شد · Outline · ${key.name}", key, exitCountry, latency)
                    AppLogRepository.success(
                        LogSource.SERVICE,
                        "[OUTLINE] connected ${key.name} exit=${exitCountry.ifBlank { "?" }} ${latency}ms " +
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
                    if (bad) "[OUTLINE] $tag failed: exit is in Iran; marked bad, trying the next key"
                    else "[OUTLINE] $tag failed: $reason",
                )
                runCatching {
                    store.recordResult(
                        key.id,
                        OutlineResult(false, null, System.currentTimeMillis(), reason, exitCountry = exitCountry, badExit = bad),
                    )
                }
                stopCore()
                if (error is kotlinx.coroutines.CancellationException) throw error
            }
            publish(OutlinePhase.FAILED, "هیچ کلید Outline وصل نشد")
            AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] no key connected (${attempts.size} tried)")
            throw lastError ?: IllegalStateException("No Outline key connected")
        }
    }

    /** The keys this connect tries: [order], at most [MAX_ATTEMPTS]. */
    private fun plan(library: OutlineLibrary): List<OutlineKey> = order(library).take(MAX_ATTEMPTS)

    /** A dynamic key is fetched again before each connect, as the Outline apps do; its last copy is the fallback. */
    private fun refreshDynamic(store: OutlineStore, key: OutlineKey, tag: String): OutlineKey {
        val url = key.dynamicUrl ?: return key
        return runCatching { OutlineDynamicKey.fetch(url, key.name) }
            .onSuccess { fresh ->
                val moved = fresh.endpoint != key.endpoint || fresh.secret != key.secret || fresh.method != key.method
                AppLogRepository.info(LogSource.SERVICE, "[OUTLINE] $tag dynamic key fetched${if (moved) " (server changed)" else ""}")
                runCatching { store.replace(fresh) }
            }
            .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] $tag dynamic key not fetched (${it.message.orEmpty().take(120)}); using its last copy") }
            .getOrDefault(key)
    }

    private suspend fun resolveServer(key: OutlineKey): String {
        val host = key.host.removeSurrounding("[", "]")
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
        // The tunnel is TCP to a SOCKS relay: the TUN MTU only sizes the relay's packets.
        val mtu = RELAY_MTU
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) { "Android could not establish the VPN interface" }
        tun = descriptor
        try {
            // The core's SOCKS5 is CONNECT-only (no UDP ASSOCIATE), so UDP is refused at once and
            // QUIC apps fall back to TCP; DNS is answered by the relay's mapped DNS.
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "outline/hev.yml" to TorTunRelayConfig.yaml(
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
        OutlineStatusStore.socksPort = 0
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

    private fun publish(phase: OutlinePhase, detail: String, key: OutlineKey? = null, country: String? = null, latency: Long? = null) {
        OutlineStatusStore.update {
            it.copy(
                phase = phase, detail = detail,
                keyId = key?.id ?: it.keyId, keyName = key?.name ?: it.keyName,
                countryCode = country ?: it.countryCode, latencyMs = latency ?: it.latencyMs,
            )
        }
    }

    private class BadExitException : IllegalStateException("exit country is IR")

    companion object {
        const val LISTEN_BUDGET_MS = 5_000L
        /** The core's own TCP reach gives up after 10 s; a little slack on top. */
        const val REACH_BUDGET_MS = 12_000L
        private const val PROBE_MS = 8_000
        /** «Automatic» stops after this many keys so a long list never keeps the user waiting. */
        const val MAX_ATTEMPTS = 6
        private const val RELAY_MTU = 1500

        /**
         * Every key in the order «automatic» tries them. A key the user picked is tried alone (even
         * one marked bad: they asked for it). Otherwise the user's own keys come before the built-in
         * pool; within each, good results first by latency, then untested, then failed; keys with an
         * Iranian exit last of all. A pool key the user also imported is tried once, as theirs. Pool
         * keys start untested and one that fails sinks below the untested ones, so successive
         * connects walk on through the pool.
         */
        internal fun order(library: OutlineLibrary): List<OutlineKey> {
            library.selected?.let { return listOf(it) }
            val results = library.results
            val own = library.keys.mapTo(HashSet()) { it.id }
            val pool = library.pool.filterNot { OutlinePool.ownIdOf(it.id) in own }
            return (library.keys + pool).sortedWith(
                compareBy<OutlineKey>(
                    { results[it.id]?.badExit == true },
                    { OutlinePool.isPool(it.id) },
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

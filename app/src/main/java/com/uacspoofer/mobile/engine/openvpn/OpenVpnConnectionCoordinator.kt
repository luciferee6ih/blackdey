package com.uacspoofer.mobile.engine.openvpn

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

class OpenVpnNoProfileException : IllegalStateException("هیچ سرور OpenVPN در دسترس نیست")

/**
 * OpenVPN engine: the public VPN Gate servers ([OpenVpnGateList]) and, optionally, the user's own
 * `.ovpn` profiles, on the OpenVPN core (an OpenVPN client on a userspace stack, served as a
 * loopback SOCKS5), TUN -> hev/zeptun -> SOCKS, the relay the Amnezia and Outline engines use.
 * Iranian sites (.ir and the app's Iran list) leave directly through the app's Iran split in front
 * of the core when «Iranian sites direct» is on.
 *
 * Each attempt, logged under [OPENVPN]:
 *  1. connect: start the core with the profile (server address resolved by the app);
 *  2. handshake: the core's TLS control channel and key exchange, then its SOCKS5;
 *  3. a real request through the tunnel;
 *  4. exit check: the exit country through the tunnel. An exit in Iran unblocks nothing, so that
 *     server is marked bad and the next one is tried.
 * The failure reason of every attempt is logged and kept with the profile's result.
 *
 * Which servers: the profile the user picked; on «automatic» the user's profiles first, then the
 * VPN Gate list, each best measured first, servers with a bad exit last, at most [MAX_ATTEMPTS].
 * With nothing imported the engine connects on first use from the VPN Gate list alone. A connect
 * also starts a background refresh of that list (at most every few hours) for the next connect.
 */
internal class OpenVpnConnectionCoordinator(private val service: VpnService) {
    private val app = service.applicationContext
    private val tunRelay = SocksTunRelay()
    private val opMutex = Mutex()
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var core: OpenVpnCore? = null
    @Volatile private var session: Session? = null

    private data class Session(
        val profile: OpenVpnProfile,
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

    fun activeLabel(): String = session?.let { "${it.profile.name} · exit ${it.exitCountry.ifBlank { "?" }}" }.orEmpty()

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (AdvancedSettingsData) -> ParcelFileDescriptor?,
    ) = withContext(Dispatchers.IO) {
        opMutex.withLock {
            stopLocked()
            if (!OpenVpnCore.available(app)) throw OpenVpnMissingException()
            refreshListInBackground()
            val store = OpenVpnStore.get(app)
            val library = store.snapshot()
            if (library.isEmpty) throw OpenVpnNoProfileException()
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val attempts = plan(library)
            AppLogRepository.info(
                LogSource.SERVICE,
                "[OPENVPN] connect: ${attempts.size} server(s) of ${library.profiles.size} own + ${library.gate.size} VPN Gate, " +
                    "${if (library.selected != null) "picked" else "automatic"}, split=${iranSplitOn()}",
            )
            var lastError: Throwable? = null
            val job = coroutineContext
            for ((n, profile) in attempts.withIndex()) {
                coroutineContext.ensureActive()
                val tag = "${n + 1}/${attempts.size} ${profile.name}${if (OpenVpnGateList.isGate(profile.id)) " (VPN Gate)" else ""}"
                publish(OpenVpnPhase.CONNECTING, "اتصال به ${profile.name}", profile)
                val enginePort = WgProbe.freePort()
                val started = SystemClock.elapsedRealtime()
                var exitCountry = ""
                val result = runCatching {
                    // 1. connect
                    val ip = resolveRemote(profile)
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[OPENVPN] $tag connect ${maskHost(ip)}:${profile.port}/${profile.proto} ${profile.cipher}/${profile.auth}",
                    )
                    val runtime = profile.runtimeJson(enginePort, ip, (HANDSHAKE_BUDGET_MS / 1000).toInt())
                    val c = OpenVpnCore.start(app, runtime) { code ->
                        if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] core exited ($code)")
                    }
                    core = c
                    // 2. handshake (the core serves its SOCKS5 only after it)
                    publish(OpenVpnPhase.HANDSHAKE, "دست‌دادن OpenVPN · ${profile.name}", profile)
                    if (!c.awaitReady(HANDSHAKE_BUDGET_MS + LISTEN_BUDGET_MS) { !job.isActive }) {
                        throw IllegalStateException(
                            c.lastError?.let { "core: $it" } ?: "handshake did not complete in ${HANDSHAKE_BUDGET_MS / 1000}s (server unreachable or blocked)",
                        )
                    }
                    // 3. a real request through the tunnel
                    val latency = LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: LivePing.measure("127.0.0.1", enginePort, PROBE_MS)
                        ?: throw IllegalStateException("handshake ok in ${c.handshakeMs ?: 0}ms but no answer through the tunnel")
                    // 4. exit check
                    publish(OpenVpnPhase.EXIT_CHECK, "بررسی کشور خروجی · ${profile.name}", profile)
                    val exit = OpenVpnExitCheck.lookup(enginePort)
                    exitCountry = exit?.countryCode.orEmpty()
                    AppLogRepository.info(
                        LogSource.SERVICE,
                        "[OPENVPN] $tag exit check: ${exit?.let { "${it.countryCode} via ${it.via}" } ?: "unknown (lookup failed)"}",
                    )
                    if (OpenVpnExitCheck.isBad(exit)) throw BadExitException()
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
                    val s = Session(profile, enginePort, front, proxyMode, split || proxyMode, exitCountry)
                    try {
                        if (split || proxyMode) {
                            DomesticDirect.ensure(app)
                            DomesticDirect.applyEnabled(split)
                            check(DomesticSocksSplit.start(front, enginePort)) { "Iran split failed on $front -> $enginePort" }
                        }
                        if (!proxyMode) startTun(settings, backend, s, establishTun)
                    } catch (error: Throwable) {
                        // The core is up but the device side failed: never leave it or the split running.
                        AppLogRepository.error(LogSource.SERVICE, "[OPENVPN] tunnel setup failed after core start: ${error.message.orEmpty().take(160)}")
                        if (s.split) runCatching { DomesticSocksSplit.stop() }
                        stopCore()
                        throw error
                    }
                    session = s
                    OpenVpnStatusStore.socksPort = front
                    runCatching {
                        store.recordResult(profile.id, OpenVpnResult(true, latency, System.currentTimeMillis(), exitCountry = exitCountry))
                    }
                    publish(OpenVpnPhase.CONNECTED, "وصل شد · OpenVPN · ${profile.name}", profile, exitCountry, latency)
                    AppLogRepository.success(
                        LogSource.SERVICE,
                        "[OPENVPN] connected ${profile.name} exit=${exitCountry.ifBlank { "?" }} ${latency}ms " +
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
                    if (bad) "[OPENVPN] $tag failed: exit is in Iran; marked bad, trying the next server"
                    else "[OPENVPN] $tag failed: $reason",
                )
                runCatching {
                    store.recordResult(
                        profile.id,
                        OpenVpnResult(false, null, System.currentTimeMillis(), reason, exitCountry = exitCountry, badExit = bad),
                    )
                }
                stopCore()
                if (error is kotlinx.coroutines.CancellationException) throw error
            }
            publish(OpenVpnPhase.FAILED, "هیچ سرور OpenVPN وصل نشد")
            AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] no server connected (${attempts.size} tried)")
            throw lastError ?: IllegalStateException("No OpenVPN server connected")
        }
    }

    /** The servers this connect tries: [order], at most [MAX_ATTEMPTS]. */
    private fun plan(library: OpenVpnLibrary): List<OpenVpnProfile> = order(library).take(MAX_ATTEMPTS)

    /** A refresh of the VPN Gate list for the next connect; never delays this one. */
    private fun refreshListInBackground() {
        Thread({ runCatching { OpenVpnGateList.refresh(app, force = false) } }, "openvpn-list").apply { isDaemon = true }.start()
    }

    private suspend fun resolveRemote(profile: OpenVpnProfile): String {
        val host = profile.remoteHost.removeSurrounding("[", "]")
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
        val mtu = OpenVpnProfile.DEFAULT_MTU.coerceIn(1280, 1420)
        val descriptor = checkNotNull(establishTun(settings.copy(tunMtu = mtu))) { "Android could not establish the VPN interface" }
        tun = descriptor
        try {
            // The core's SOCKS5 is CONNECT-only (no UDP ASSOCIATE), so UDP is refused at once and
            // QUIC apps fall back to TCP; DNS is answered by the relay's mapped DNS.
            tunRelay.start(
                service, backend, descriptor,
                SocksTunRelay.Config(s.frontPort, mtu, udp = false, fakeDns = TorTunRelayConfig.MAP_DNS),
            ) {
                "openvpn/hev.yml" to TorTunRelayConfig.yaml(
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
        OpenVpnStatusStore.socksPort = 0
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

    private fun publish(phase: OpenVpnPhase, detail: String, profile: OpenVpnProfile? = null, country: String? = null, latency: Long? = null) {
        OpenVpnStatusStore.update {
            it.copy(
                phase = phase, detail = detail,
                profileId = profile?.id ?: it.profileId, profileName = profile?.name ?: it.profileName,
                countryCode = country ?: it.countryCode, latencyMs = latency ?: it.latencyMs,
            )
        }
    }

    private class BadExitException : IllegalStateException("exit country is IR")

    companion object {
        const val LISTEN_BUDGET_MS = 3_000L
        /** TCP or UDP dial + TLS + key exchange; VPN Gate relays answer in a few seconds when up. */
        const val HANDSHAKE_BUDGET_MS = 15_000L
        private const val PROBE_MS = 8_000
        /** «Automatic» stops after this many servers so a long list never keeps the user waiting. */
        const val MAX_ATTEMPTS = 6

        /**
         * Every profile in the order «automatic» tries them. A profile the user picked is tried alone
         * (even one marked bad: they asked for it). Otherwise the user's own profiles come before the
         * VPN Gate list; within each, good results first by latency, then untested (VPN Gate's own
         * order, best score first), then failed; servers with an Iranian exit last of all. A server
         * that fails sinks below the untested ones, so successive connects walk on through the list.
         */
        internal fun order(library: OpenVpnLibrary): List<OpenVpnProfile> {
            library.selected?.let { return listOf(it) }
            val results = library.results
            return (library.profiles + library.gate).sortedWith(
                compareBy<OpenVpnProfile>(
                    { results[it.id]?.badExit == true },
                    { OpenVpnGateList.isGate(it.id) },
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

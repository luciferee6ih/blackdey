package com.uacspoofer.mobile.engine.outline

import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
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

class OutlineNoKeyException : IllegalStateException("هنوز هیچ کلید Outline اضافه نشده است")

/**
 * Outline engine: Outline (Shadowsocks) keys, the user's own (with explicit or auto-discovered
 * salt prefixes) and the built-in pool of Shadowmere's public keys ([OutlinePool]), on the Outline
 * SDK core (`liboutline.so`, served as a loopback SOCKS5), TUN -> hev/zeptun -> SOCKS.
 *
 * Connecting in «automatic» mode races candidates in parallel (bounded concurrency, short timeouts)
 * so dead servers are eliminated in seconds instead of stalling for minutes:
 *  - User's own keys are always raced before the built-in pool;
 *  - Keys without an explicit `prefix=` automatically probe common Outline salt prefixes when DPI
 *    drops the unprefixed stream, and remember the winning prefix per network;
 *  - An exit in Iran is marked bad and rejected immediately;
 *  - The first verified server keeps its already-running core and attaches directly to the TUN.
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
            val prefixStore = OutlinePrefixStore.get(app)
            val library = store.snapshot()
            if (library.isEmpty) throw OutlineNoKeyException()
            val proxyMode = settings.connectionMode == CONNECTION_MODE_PROXY
            val networkKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull()
            val rememberedPrefix = prefixStore.winnerPreset(networkKey)

            val winner: LiveOutlineWinner = if (library.selected != null) {
                val picked = library.selected!!
                AppLogRepository.info(
                    LogSource.SERVICE,
                    "[OUTLINE] connect picked: ${picked.name}, split=${iranSplitOn()}, rememberedPrefix=${rememberedPrefix?.id ?: "none"}",
                )
                publish(OutlinePhase.CONNECTING, "اتصال به ${picked.name}", picked)
                try {
                    val win = OutlineProbe.probeLive(
                        context = app,
                        store = store,
                        prefixStore = prefixStore,
                        initialKey = picked,
                        networkKey = networkKey,
                        tag = "1/1 ${picked.name}",
                        maxAutoPrefixes = OutlinePrefixPreset.ALL.size,
                        quietCore = false,
                        onCoreExit = { code ->
                            if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core exited ($code)")
                        },
                    )
                    if (win.appliedPrefixId.isNotEmpty() && win.appliedPrefixId != OutlinePrefixPolicy.EXPLICIT_ID) {
                        prefixStore.recordWinner(networkKey, win.appliedPrefixId)
                    }
                    win
                } catch (c: CancellationException) {
                    throw c
                } catch (error: Throwable) {
                    val bad = error is OutlineBadExitException
                    val reason = error.message.orEmpty().take(160)
                    runCatching {
                        store.recordResult(
                            picked.id,
                            OutlineResult(
                                ok = false,
                                latencyMs = null,
                                atMs = System.currentTimeMillis(),
                                error = reason,
                                exitCountry = if (bad) "IR" else "",
                                badExit = bad,
                            ),
                        )
                    }
                    publish(OutlinePhase.FAILED, if (bad) "خروجی این کلید در ایران است" else "کلید Outline وصل نشد")
                    throw error
                }
            } else {
                val ordered = order(library)
                val ownCandidates = ordered.filterNot { OutlinePool.isPool(it.id) }.take(MAX_OWN_CANDIDATES)
                val poolCandidates = ordered.filter { OutlinePool.isPool(it.id) }.take(MAX_RACE_CANDIDATES)
                AppLogRepository.info(
                    LogSource.SERVICE,
                    "[OUTLINE] connect automatic: racing ${ownCandidates.size} own + ${poolCandidates.size} built-in " +
                        "(concurrency=${OutlineProbe.CONNECT_CONCURRENCY}), split=${iranSplitOn()}, rememberedPrefix=${rememberedPrefix?.id ?: "none"}",
                )
                var chosen: LiveOutlineWinner? = null
                if (ownCandidates.isNotEmpty()) {
                    publish(OutlinePhase.HANDSHAKE, "آزمایش موازی ${ownCandidates.size} کلید شما…")
                    chosen = OutlineProbe.raceConnect(
                        context = app,
                        candidates = ownCandidates,
                        store = store,
                        networkKey = networkKey,
                        concurrency = OutlineProbe.CONNECT_CONCURRENCY,
                        maxAutoPrefixes = 4,
                        onTrying = { k -> publish(OutlinePhase.CONNECTING, "تست موازی · ${k.name}", k) },
                        onCoreExit = { code ->
                            if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core exited ($code)")
                        },
                    )
                }
                if (chosen == null && poolCandidates.isNotEmpty()) {
                    coroutineContext.ensureActive()
                    publish(OutlinePhase.HANDSHAKE, "آزمایش موازی ${poolCandidates.size} سرور داخلی…")
                    chosen = OutlineProbe.raceConnect(
                        context = app,
                        candidates = poolCandidates,
                        store = store,
                        networkKey = networkKey,
                        concurrency = OutlineProbe.CONNECT_CONCURRENCY,
                        maxAutoPrefixes = 4,
                        onTrying = { k -> publish(OutlinePhase.CONNECTING, "تست موازی · ${k.name}", k) },
                        onCoreExit = { code ->
                            if (session != null) AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core exited ($code)")
                        },
                    )
                }
                chosen ?: run {
                    publish(OutlinePhase.FAILED, "هیچ کلید Outline وصل نشد")
                    AppLogRepository.warning(
                        LogSource.SERVICE,
                        "[OUTLINE] no key connected (${ownCandidates.size + poolCandidates.size} raced)",
                    )
                    throw IllegalStateException("هیچ سرور Outline پاسخ نداد")
                }
            }

            coroutineContext.ensureActive()
            core = winner.core
            try {
                val split = iranSplitOn()
                val front = when {
                    proxyMode -> settings.socksPort
                    split -> WgProbe.freePort()
                    else -> winner.enginePort
                }
                if (split || proxyMode) {
                    DomesticDirect.ensure(app)
                    DomesticDirect.applyEnabled(split)
                    check(DomesticSocksSplit.start(front, winner.enginePort)) { "Iran split failed on $front -> ${winner.enginePort}" }
                }
                val s = Session(winner.key, winner.enginePort, front, proxyMode, split || proxyMode, winner.exitCountry)
                if (!proxyMode) startTun(settings, backend, s, establishTun)
                session = s
                OutlineStatusStore.socksPort = front
                val appliedPrefix = if (winner.appliedPrefixId != OutlinePrefixPolicy.EXPLICIT_ID &&
                    winner.appliedPrefixId != OutlinePrefixPreset.NONE.id
                ) winner.appliedPrefixLabel else ""
                runCatching {
                    store.recordResult(
                        winner.key.id,
                        OutlineResult(
                            ok = true,
                            latencyMs = winner.latencyMs,
                            atMs = System.currentTimeMillis(),
                            exitCountry = winner.exitCountry,
                            appliedPrefix = appliedPrefix,
                        ),
                    )
                }
                val prefixNote = if (appliedPrefix.isNotEmpty()) " · $appliedPrefix" else ""
                publish(
                    OutlinePhase.CONNECTED,
                    "وصل شد · Outline · ${winner.key.name}$prefixNote",
                    winner.key,
                    winner.exitCountry,
                    winner.latencyMs,
                )
                AppLogRepository.success(
                    LogSource.SERVICE,
                    "[OUTLINE] connected ${winner.key.name} exit=${winner.exitCountry.ifBlank { "?" }} " +
                        "${winner.latencyMs}ms prefix=${winner.appliedPrefixId} in ${winner.elapsedMs}ms split=${s.split}",
                )
            } catch (error: Throwable) {
                AppLogRepository.error(LogSource.SERVICE, "[OUTLINE] tunnel setup failed after core start: ${error.message.orEmpty().take(160)}")
                // The split may already be listening; never leave it behind with no core.
                if (session == null) runCatching { DomesticSocksSplit.stop() }
                stopLocked()
                throw error
            }
        }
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
        core?.isAlive == true && LivePing.measure("127.0.0.1", port, 6_000) != null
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

    companion object {
        const val LISTEN_BUDGET_MS = OutlineProbe.FAST_LISTEN_BUDGET_MS
        const val REACH_BUDGET_MS = OutlineProbe.FAST_REACH_BUDGET_MS
        /** Kept for compatibility with tests; automatic mode races up to [MAX_RACE_CANDIDATES] in parallel. */
        const val MAX_ATTEMPTS = 6
        const val MAX_OWN_CANDIDATES = 12
        const val MAX_RACE_CANDIDATES = 12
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


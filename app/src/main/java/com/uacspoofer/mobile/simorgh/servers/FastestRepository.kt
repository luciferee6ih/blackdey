package com.uacspoofer.mobile.simorgh.servers

import android.content.Context
import androidx.compose.runtime.Immutable
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.foxy.FoxyAccount
import com.uacspoofer.mobile.engine.foxy.FoxyAccountState
import com.uacspoofer.mobile.engine.foxy.FoxyCountryPinger
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.engine.foxy.ServerListClient
import com.uacspoofer.mobile.engine.foxy.VpnCountry
import com.uacspoofer.mobile.profiles.ProfileLatencyCache
import com.uacspoofer.mobile.profiles.ProfileLatencyTester
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.SubscriptionStore
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.vpn.ConnectionMetricsStore
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RowSource { CONFIG, SUBSCRIPTION, RUBAH, LIVE }

/** One measurable way out: a config, a Mozilla country, or the live tunnel. */
@Immutable
data class FastRow(
    val key: String,
    val engine: EngineMode,
    val source: RowSource,
    val countryCode: String,
    val title: String,
    val tag: String,
    val profileId: String = "",
    val pingMs: Long? = null,
    val measuring: Boolean = false,
    val failed: Boolean = false,
    val measuredAtMs: Long = 0L,
    /** Xray refused to build this config (exit 23); it cannot be used. */
    val unsupported: Boolean = false,
    /** Config protocol as written in its link: vless, vmess, trojan, socks ("" for engine rows). */
    val protocol: String = "",
    /** TCP handshake time to the config's server ([TcpPing]); a real delay test wins over it. */
    val tcpMs: Long? = null,
    /** A TCP ping ran and the server did not answer. */
    val tcpFailed: Boolean = false,
    /** Same server and credentials as another config (names may differ). */
    val dupKey: String = "",
    val host: String = "",
    val port: Int = 0,
    /** Position in the user's list (0 = added last), for «sort by added». */
    val order: Int = 0,
    /** The subscription this config came from ("" for the user's own configs). */
    val subscriptionId: String = "",
) {
    /** Best known delay: the real test first, the TCP time otherwise. */
    val bestMs: Long? get() = pingMs ?: tcpMs
    /** Tested and nothing answered (the real test, or only a TCP ping when no real result exists). */
    val dead: Boolean get() = unsupported || (pingMs == null && !measuring && (failed || (tcpFailed && tcpMs == null)))
}

/** What a running test measures. */
enum class TestKind { REAL, TCP }

@Immutable
data class FastestState(
    val rows: List<FastRow> = emptyList(),
    val running: Boolean = false,
    val rubahSignedIn: Boolean = false,
    val lastRunMs: Long = 0L,
    /** The kind of the running test (null when idle). */
    val testing: TestKind? = null,
    /** Configs the running test covers, and how many are done. */
    val testTotal: Int = 0,
    val testDone: Int = 0,
) {
    /** Measured rows first, fastest first; then measuring; then failed. */
    val sorted: List<FastRow>
        get() = rows.sortedWith(
            compareBy<FastRow>({ if (it.pingMs != null) 0 else if (it.measuring) 1 else 2 }, { it.pingMs ?: Long.MAX_VALUE }, { it.title }),
        )
}

/**
 * The «پرسرعت‌ها» list: every source with a real per-server measurement, merged and
 * sorted by ping. Rows appear as measurements land. Parvaz configs use the existing
 * real delay test (temporary Xray + HTTP probe), one at a time; Rubah countries use
 * FoxyPing (TCP + TLS) only after the user signed in with their own Firefox account.
 * Sayeh/Shahpar/Tir cannot be measured per country before connecting, so they only
 * appear as the live tunnel row with its real tunnel ping.
 */
object FastestRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.uacspoofer.mobile.logging.SafeCoroutines.handler)
    private val mutable = MutableStateFlow(FastestState())
    val state: StateFlow<FastestState> = mutable.asStateFlow()
    private var job: Job? = null
    private var foxyCountries: List<VpnCountry> = emptyList()
    private const val CONFIG_PARALLEL = 2
    private const val V2_BATCH = 16
    private const val TCP_PARALLEL = 8
    /** A row never shows a spinner longer than this: then it reads as a timeout. */
    const val PING_CAP_MS = 5_000L
    /** When each row's measurement actually began (queued rows are not "measuring"). */
    private val startedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun foxyCountryList(): List<VpnCountry> = foxyCountries

    /** Screenshot tests only: publish fixed rows. */
    @androidx.annotation.VisibleForTesting
    internal fun setForPreview(state: FastestState) { job?.cancel(); frozen = true; mutable.value = state }

    /** Set by [setForPreview]: no loading or measuring replaces the preview rows. */
    @Volatile private var frozen = false

    /** Lists rows with cached real measurements, without measuring anything. */
    fun loadCached(context: Context) {
        if (frozen) return
        val app = context.applicationContext
        scope.launch {
            val rows = baseRows(app, measuring = false)
            mutable.update { s -> s.copy(rows = mergeKeep(s.rows, rows), rubahSignedIn = rubahSignedIn(app)) }
        }
    }

    fun pingAll(context: Context) {
        if (frozen || job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            mutable.update { it.copy(running = true, testing = TestKind.REAL, testTotal = it.rows.size, testDone = 0, rubahSignedIn = rubahSignedIn(app)) }
            try {
                startedAt.clear()
                val rows = baseRows(app, measuring = false)
                mutable.update { s -> s.copy(rows = rows.map { r -> s.rows.firstOrNull { it.key == r.key }?.let { old -> r.copy(pingMs = old.pingMs, tcpMs = old.tcpMs, tcpFailed = old.tcpFailed) } ?: r }, testTotal = rows.count { it.profileId.isNotEmpty() }) }
                val sweeper = launch { sweepTimeouts() }
                try {
                    val parts = listOf(
                        launch { measureConfigs(app) },
                        launch { measureRubah(app) },
                    )
                    parts.joinAll()
                } finally {
                    // Always: a sweeper left running keeps this job alive and wakes twice a second.
                    sweeper.cancel()
                }
                addLiveRow(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                mutable.update { s ->
                    s.copy(
                        running = false,
                        testing = null,
                        lastRunMs = System.currentTimeMillis(),
                        rows = s.rows.map { if (it.measuring) it.copy(measuring = false, failed = it.pingMs == null) else it },
                    )
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        mutable.update { s -> s.copy(running = false, testing = null, rows = s.rows.map { it.copy(measuring = false) }) }
    }

    /**
     * Tests only the configs in [ids] (a group, a filtered list or a selection). [kind] REAL runs
     * the real delay test (a temporary core per config, two at a time); TCP only times the TCP
     * handshake (eight at a time, no core). Rows update as results land; [cancel] stops it.
     */
    fun testConfigs(context: Context, ids: Set<String>, kind: TestKind) {
        if (frozen || ids.isEmpty() || job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            val keys = ids.mapTo(hashSetOf()) { "cfg:$it" }
            mutable.update { it.copy(running = true, testing = kind, testTotal = ids.size, testDone = 0) }
            try {
                startedAt.clear()
                if (kind == TestKind.REAL) {
                    val sweeper = launch { sweepTimeouts() }
                    // A failed measurement used to skip the cancel: the 500 ms sweeper then ran
                    // forever, kept this job "active" and blocked every later test.
                    try {
                        measureConfigs(app, ids)
                    } finally {
                        sweeper.cancel()
                    }
                } else {
                    measureTcp(ids)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                mutable.update { s ->
                    s.copy(
                        running = false, testing = null, lastRunMs = System.currentTimeMillis(),
                        rows = s.rows.map { if (it.measuring && it.key in keys) it.copy(measuring = false, failed = if (kind == TestKind.REAL) it.pingMs == null else it.failed) else it },
                    )
                }
            }
        }
    }

    private suspend fun measureTcp(ids: Set<String>) {
        val targets = mutable.value.rows.filter { it.profileId in ids && it.host.isNotBlank() }
        val gate = kotlinx.coroutines.sync.Semaphore(TCP_PARALLEL)
        kotlinx.coroutines.coroutineScope {
            for (row in targets) {
                launch {
                    gate.acquire()
                    try {
                        mutable.update { s -> s.copy(rows = s.rows.map { if (it.key == row.key) it.copy(measuring = true) else it }) }
                        val ms = withContext(Dispatchers.IO) { TcpPing.measure(row.host, row.port) }
                        mutable.update { s ->
                            s.copy(
                                testDone = s.testDone + 1,
                                rows = s.rows.map { if (it.key == row.key) it.copy(tcpMs = ms, tcpFailed = ms == null, measuring = false) else it },
                            )
                        }
                    } finally {
                        gate.release()
                    }
                }
            }
        }
    }

    /** Marks a row as being measured now. */
    private fun markStarted(key: String) {
        startedAt[key] = System.currentTimeMillis()
        mutable.update { s -> s.copy(rows = s.rows.map { if (it.key == key) it.copy(measuring = true, failed = false) else it }) }
    }

    /** Any row measuring longer than [PING_CAP_MS] stops spinning and shows a timeout. */
    private suspend fun sweepTimeouts() {
        while (true) {
            kotlinx.coroutines.delay(500L)
            val now = System.currentTimeMillis()
            val late = startedAt.filterValues { now - it > PING_CAP_MS + 500L }.keys
            if (late.isEmpty()) continue
            late.forEach { startedAt.remove(it) }
            mutable.update { s ->
                s.copy(rows = s.rows.map { if (it.key in late && it.measuring) it.copy(measuring = false, failed = it.pingMs == null) else it })
            }
        }
    }

    /**
     * Runs [block] on IO and gives up after [ms]: the caller is never held by a probe that
     * ignores cancellation (a temporary core that is slow to start). Null on timeout/error.
     */
    internal suspend fun <T> capped(ms: Long, block: suspend () -> T): T? = kotlinx.coroutines.coroutineScope {
        val work = async(Dispatchers.IO) { runCatching { block() }.getOrNull() }
        val result = kotlinx.coroutines.withTimeoutOrNull(ms) { work.await() }
        if (result == null) work.cancel()
        result
    }

    private fun mergeKeep(old: List<FastRow>, fresh: List<FastRow>): List<FastRow> =
        fresh.map { r ->
            old.firstOrNull { it.key == r.key }?.let { o ->
                val kept = if (o.pingMs != null) r.copy(pingMs = o.pingMs, measuredAtMs = o.measuredAtMs) else r
                kept.copy(tcpMs = o.tcpMs, tcpFailed = o.tcpFailed, failed = kept.pingMs == null && o.failed)
            } ?: r
        }

    private suspend fun rubahSignedIn(app: Context): Boolean {
        val account = FoxyAccount.get(app)
        val status = account.status.value.state
        if (status == FoxyAccountState.SIGNED_IN) return true
        if (status == FoxyAccountState.SIGNED_OUT) return false
        return account.hasStoredSession()
    }

    private suspend fun baseRows(app: Context, measuring: Boolean): List<FastRow> = withContext(Dispatchers.IO) {
        val out = ArrayList<FastRow>()
        val store = ProfileStore(app)
        val library = runCatching { store.snapshot() }.getOrNull()
        val subs = runCatching { SubscriptionStore(app).all() }.getOrDefault(emptyList())
        val cache = runCatching {
            ProfileLatencyCache(app).snapshot(library?.customProfiles?.map { it.id }?.toHashSet() ?: emptySet())
        }.getOrDefault(emptyMap())
        val unsupported = runCatching { com.uacspoofer.mobile.mci.XrayUnsupported.all(app) }.getOrDefault(emptySet())
        val subOf = HashMap<String, com.uacspoofer.mobile.profiles.Subscription>()
        subs.forEach { sub -> sub.profileIds.forEach { id -> subOf.putIfAbsent(id, sub) } }
        library?.customProfiles?.forEachIndexed { index, p ->
            val sub = subOf[p.id]
            val code = p.country.countryCode.orEmpty().uppercase(Locale.ROOT)
            val engine = ConfigEngine.engineFor(app, p, unsupported)
            val core = if (engine == EngineMode.V2) "V2" else "Xray"
            out += FastRow(
                key = "cfg:${p.id}",
                engine = engine,
                source = if (sub != null) RowSource.SUBSCRIPTION else RowSource.CONFIG,
                countryCode = code,
                title = p.name,
                tag = if (sub != null) "${sub.name.ifBlank { "اشتراک" }} · $core" else "کانفیگ شخصی · $core",
                profileId = p.id,
                pingMs = cache[p.id],
                measuring = measuring,
                // Xray could not start it and V2 cannot run it either (V2 rows are not marked).
                unsupported = engine != EngineMode.V2 && ConfigEngine.xrayCannotRun(app, p, unsupported),
                protocol = p.protocol.wireName,
                dupKey = duplicateKey(p),
                host = realEndpoint(p).first,
                port = realEndpoint(p).second,
                order = index,
                subscriptionId = sub?.id.orEmpty(),
            )
        }
        if (rubahSignedIn(app)) {
            val client = ServerListClient(app)
            if (foxyCountries.isEmpty()) {
                foxyCountries = runCatching { client.loadCachedCountries() }.getOrDefault(emptyList())
            }
            if (foxyCountries.isEmpty() || (measuring && !client.hasFreshCache())) {
                runCatching { client.fetchCountries() }.getOrNull()?.let { foxyCountries = it }
            }
            val netKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrDefault("unknown")
            val cachedPings = FoxyCountryPinger.cached(netKey)
            foxyCountries.forEach { c ->
                val cached = cachedPings[c.code]
                out += FastRow(
                    key = "foxy:${c.code}",
                    engine = EngineMode.FOXY_FIREFOX,
                    source = RowSource.RUBAH,
                    countryCode = c.code.uppercase(Locale.ROOT).take(2),
                    title = c.code,
                    tag = "Firefox VPN · MASQUE",
                    pingMs = cached?.pingMs?.toLong(),
                    measuredAtMs = cached?.measuredAtMs ?: 0L,
                    measuring = measuring,
                )
            }
        }
        out
    }

    /** Same server, port, credentials and transport: the same config whatever its name. */
    /**
     * The server a config really points at. Imported links are stored behind the local bridge
     * (127.0.0.1:40443), so the host and port are read back from the original link.
     */
    internal fun realEndpoint(p: com.uacspoofer.mobile.profiles.ProxyProfile): Pair<String, Int> {
        com.uacspoofer.mobile.profiles.DirectCompatProfileParser.parseRaw(p)?.let { d ->
            if (d.address.isNotBlank() && d.port in 1..65_535) return d.address to d.port
        }
        if (p.rawUri.isNotBlank() && !p.rawUri.startsWith("vmess://", ignoreCase = true)) {
            runCatching {
                val u = java.net.URI(p.rawUri.trim().substringBefore('#'))
                val h = u.host?.removePrefix("[")?.removeSuffix("]").orEmpty()
                if (h.isNotBlank() && u.port in 1..65_535) return h to u.port
            }
        }
        return p.serverHost to p.serverPort
    }

    internal fun duplicateKey(p: com.uacspoofer.mobile.profiles.ProxyProfile): String =
        listOf(p.protocol.wireName, realEndpoint(p).first.lowercase(Locale.ROOT), realEndpoint(p).second.toString(), p.credential, p.network, p.security, p.sni.lowercase(Locale.ROOT), p.host.lowercase(Locale.ROOT), p.path, p.serviceName)
            .joinToString("|")

    private suspend fun measureConfigs(app: Context, only: Set<String>? = null) {
        val tester = ProfileLatencyTester(app)
        val cache = ProfileLatencyCache(app)
        val library = runCatching { ProfileStore(app).snapshot() }.getOrNull() ?: return
        val all = library.customProfiles.filter { only == null || it.id in only }
        // Configs routed to V2 (Xray cannot run them) are measured on V2's own cores: a temporary
        // Xray would only fail them. The rest keep the Xray real-delay test.
        val unsupported = runCatching { com.uacspoofer.mobile.mci.XrayUnsupported.all(app) }.getOrDefault(emptySet())
        val (onV2, profiles) = all.partition { runCatching { ConfigEngine.engineFor(app, it, unsupported) }.getOrNull() == EngineMode.V2 }
        if (onV2.isNotEmpty()) measureOnV2(app, onV2, cache)
        // Each measurement runs its own temporary Xray; two at a time halves the sweep on
        // the usual 2-4 core phone without starving the UI (was strictly one by one).
        val gate = kotlinx.coroutines.sync.Semaphore(CONFIG_PARALLEL)
        kotlinx.coroutines.coroutineScope {
            for (p in profiles) {
                launch {
                    gate.acquire()
                    try {
                        markStarted("cfg:${p.id}")
                        val ms = capped(PING_CAP_MS) { tester.measure(p) }
                        if (ms != null) runCatching { cache.put(p.id, ms) }
                        publish("cfg:${p.id}", ms)
                        mutable.update { it.copy(testDone = it.testDone + 1) }
                    } finally {
                        gate.release()
                    }
                }
            }
        }
    }

    private suspend fun measureOnV2(
        app: Context,
        profiles: List<com.uacspoofer.mobile.profiles.ProxyProfile>,
        cache: ProfileLatencyCache,
    ) {
        val nodes = profiles.mapNotNull { p -> com.uacspoofer.mobile.engine.v2.V2Profiles.nodeOf(p.id, p.name, p.rawUri) }
        val readable = nodes.map { it.id }.toSet()
        // A link V2 cannot read either: failed, like a config Xray refused.
        profiles.filter { it.id !in readable }.forEach { p ->
            publish("cfg:${p.id}", null)
            mutable.update { it.copy(testDone = it.testDone + 1) }
        }
        // One test run per batch (each run starts the V2 cores once for the whole batch).
        nodes.chunked(V2_BATCH).forEach { batch ->
            batch.forEach { markStarted("cfg:${it.id}") }
            val results = runCatching { com.uacspoofer.mobile.engine.v2.V2Tester.url(app, batch) }.getOrDefault(emptyMap())
            batch.forEach { n ->
                val ms = results[n.id]
                if (ms != null) runCatching { cache.put(n.id, ms) }
                publish("cfg:${n.id}", ms)
                mutable.update { it.copy(testDone = it.testDone + 1) }
            }
        }
    }

    private suspend fun measureRubah(app: Context) {
        if (!rubahSignedIn(app) || foxyCountries.isEmpty()) return
        val netKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrDefault("unknown")
        // Every country, servers spread over its cities, global cap, rows land one by one.
        // Refresh (pingAll) always re-measures; loadCached shows this network's fresh results.
        FoxyCountryPinger.measureAll(foxyCountries, netKey, force = true, onStart = { markStarted("foxy:$it") }) { result ->
            publish("foxy:${result.code}", result.pingMs?.toLong())
        }
    }

    private fun addLiveRow(app: Context) {
        val location = LocationState.current.value
        if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) return
        val engine = location.engine
        if (engine.isXray || engine.isFoxy) return // covered by their own rows
        val code = location.connectedCode
        val ms = ConnectionMetricsStore.metrics.value.latencyMs ?: return
        if (code.isEmpty()) return
        val name = com.uacspoofer.mobile.simorgh.engineDisplayName(
            engine,
            runCatching { com.uacspoofer.mobile.engine.pow.PowEngineStore.get(app).snapshot().exitMode }.getOrDefault(""),
        )
        val row = FastRow(
            key = "live:${engine.id}", engine = engine, source = RowSource.LIVE, countryCode = code,
            title = code, tag = "$name · اتصال فعلی", pingMs = ms, measuredAtMs = System.currentTimeMillis(),
        )
        mutable.update { s -> s.copy(rows = s.rows.filterNot { it.key == row.key } + row) }
    }

    private fun publish(key: String, ms: Long?) {
        startedAt.remove(key)
        mutable.update { s ->
            s.copy(rows = s.rows.map {
                if (it.key == key) it.copy(pingMs = ms ?: it.pingMs.takeIf { false }, measuring = false, failed = ms == null, measuredAtMs = System.currentTimeMillis()) else it
            })
        }
    }
}

package com.uacspoofer.mobile.engine.chain.legs

import android.net.VpnService
import com.uacspoofer.mobile.engine.chain.ChainInnerConfig
import com.uacspoofer.mobile.engine.chain.ChainOuter
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.pow.PowPsiphonClient
import com.uacspoofer.mobile.engine.pow.PowPsiphonProtocols
import com.uacspoofer.mobile.engine.pow.PowPsiphonService
import com.uacspoofer.mobile.engine.pow.PowPsiphonStrategy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Psiphon for the chain engines, in its own process (:chainpsiphon) like WARP UAC's and DIRECT UAC's. */
class ChainPsiphonService : PowPsiphonService()

/**
 * Psiphon inner core (psiphon-tunnel-core from the psiphontunnel aar): every tunnel dial goes
 * through the outer leg's SOCKS5 (`UpstreamProxyURL`). Attempts are WARP UAC's two chained
 * strategies: the light TLS-OSSH/OSSH/SSH/Shadowsocks set and fronted meek over a CDN. Behind
 * WARP the light set goes first (WARP already hides it); behind DIRECT UAC fronted meek goes
 * first, since DIRECT UAC only reshapes TLS and the CDN front is TLS. Psiphon picks the exit
 * region itself.
 */
internal class PsiphonInnerLeg(
    private val service: VpnService,
    private val outer: ChainOuter,
    private val log: (String) -> Unit,
    private val preferredRegion: String? = null,
) : InnerLeg {
    override val name = "Psiphon"
    @Volatile private var client: PowPsiphonClient? = null
    @Volatile private var running = false

    private val strategies: List<PowPsiphonStrategy> by lazy {
        val ladder = PowPsiphonProtocols.ladder(direct = false)
        if (outer == ChainOuter.DIRECT) ladder.sortedBy { if (it.name == FRONTED) 0 else 1 } else ladder
    }

    override fun attempts(): List<InnerAttempt> = strategies.map { InnerAttempt("psiphon:${it.name}", labelOf(it)) }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
        val strategy = strategies.firstOrNull { "psiphon:${it.name}" == attempt.key }
            ?: error("unknown Psiphon attempt ${attempt.key}")
        stop()
        val connected = CompletableDeferred<Unit>()
        val portReady = CompletableDeferred<Int>()
        val callbacks = object : PowPsiphonClient.Callbacks {
            override fun onConnecting() { running = false }
            override fun onConnected() { running = true; connected.complete(Unit) }
            override fun onExiting() {
                running = false
                connected.completeExceptionally(IllegalStateException("Psiphon stopped"))
            }
            override fun onListeningSocksProxyPort(port: Int) { portReady.complete(port) }
            override fun onStartFailed(message: String) { connected.completeExceptionally(IllegalStateException(message)) }
            override fun onDiagnosticMessage(message: String) = Unit
            override fun onBytesTransferred(sent: Long, received: Long) = Unit
            override fun onClientRegion(region: String) = Unit
            override fun onConnectedServerRegion(region: String) { log("Psiphon server region $region") }
            override fun onAvailableEgressRegions(regions: List<String>) = Unit
            override fun onClientAddress(address: String) = Unit
        }
        val next = PowPsiphonClient(service, callbacks, ChainPsiphonService::class.java.name)
        client = next
        val dataDir = service.getDir(DATA_DIR, 0).absolutePath
        val config = ChainInnerConfig.psiphon(
            PowPsiphonProtocols.buildConfig(socksPort = port, dataDirectory = dataDir, preferredRegion = preferredRegion, strategy = strategy),
            upstreamPort,
        )
        val budgetMs = strategy.timeoutSeconds * 1_000L + START_SLACK_MS
        try {
            next.start(config)
            val bound = withTimeoutOrNull(budgetMs) {
                connected.await()
                portReady.await()
            } ?: error("Psiphon did not connect in ${budgetMs / 1000}s")
            check(bound == port) { "Psiphon bound 127.0.0.1:$bound, asked for $port" }
            return bound
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { stop() }
            throw cancelled
        }
    }

    override fun isAlive(): Boolean = running && client != null

    override suspend fun stop() {
        val c = client ?: return
        client = null
        running = false
        try {
            c.stop()
        } finally {
            c.close()
        }
    }

    private fun labelOf(s: PowPsiphonStrategy): String = when (s.name) {
        FRONTED -> "fronted meek (CDN)"
        else -> s.preferredProtocols.joinToString("/").ifBlank { s.label }
    }

    private companion object {
        const val FRONTED = "A"
        const val DATA_DIR = "chain-psiphon"
        const val START_SLACK_MS = 10_000L
    }
}

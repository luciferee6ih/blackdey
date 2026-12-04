package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import com.uacspoofer.mobile.engine.chain.ChainInnerConfig
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.tor.TorDaemon
import com.uacspoofer.mobile.engine.tor.TorEngineStore
import com.uacspoofer.mobile.engine.tor.TorRcWriter
import com.uacspoofer.mobile.engine.tor.WebTunnelBridge
import com.uacspoofer.mobile.engine.tor.WebTunnelBridgeCatalog
import com.uacspoofer.mobile.engine.tor.WebTunnelBridgeParser
import java.io.File

/**
 * Tor inner core: the app's tor with WebTunnel bridges, `Socks5Proxy` set to the outer leg, so
 * tor hands it to the WebTunnel transport (TOR_PT_PROXY) and every bridge connection is carried
 * by the outer leg. Bridges are the Tor engine's: the user's pasted lines, the list refreshed
 * through Tor, then the bundled list, in that order (not shuffled, so a batch keeps its key across
 * connects); each attempt is one batch. Tor's own exit settings apply. Tor serves its SOCKS on its
 * usual daemon port, which is free because the Tor engine is not running.
 *
 * Needs the webtunnel client built from third_party/webtunnel-client after the proxy change; an
 * older libwebtunnel.so refuses the proxy and every attempt fails with that reason.
 */
internal class TorInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "Tor"
    private val daemon = TorDaemon(context)
    private val batches: List<List<WebTunnelBridge>> by lazy { bridgeBatches() }

    override fun attempts(): List<InnerAttempt> = batches.map { batch ->
        InnerAttempt("tor:" + batch.joinToString("+") { it.label }, batch.joinToString(", ") { it.label })
    }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
        val batch = batches.firstOrNull { b -> "tor:" + b.joinToString("+") { it.label } == attempt.key }
            ?: error("unknown bridge batch")
        val settings = TorEngineStore.get(context).snapshot().validated()
        val plugin = daemon.locateWebTunnelPlugin() ?: error("WebTunnel transport missing")
        // The torrc the daemon writes must route the bridge hop through the outer leg.
        val rc = TorRcWriter.render(settings, File(context.cacheDir, "chain-tor-check"), plugin, batch, fragmentProxyPort = upstreamPort)
        check(rc.lineSequence().any { it.trim() == ChainInnerConfig.torProxyLine(upstreamPort) }) { "torrc has no Socks5Proxy line" }
        log("Tor: ${batch.size} WebTunnel bridge(s), bridge hop through 127.0.0.1:$upstreamPort")
        try {
            daemon.start(settings, batch, TorDaemon.BRIDGE_BOOTSTRAP_TIMEOUT_MS, fragmentProxyPort = upstreamPort)
        } catch (error: Throwable) {
            if (error.message.orEmpty().contains("proxy", ignoreCase = true)) {
                log("Tor: the WebTunnel transport refused the proxy; this build needs libwebtunnel.so rebuilt from third_party/webtunnel-client")
            }
            throw error
        }
        return settings.daemonSocksPort
    }

    override fun isAlive(): Boolean = daemon.isRunning()

    override suspend fun stop() {
        daemon.stop()
    }

    private fun bridgeBatches(): List<List<WebTunnelBridge>> {
        val store = TorEngineStore.get(context)
        val all = (
            WebTunnelBridgeParser.parseAll(store.snapshot().bridgeLines) +
                WebTunnelBridgeParser.parseAll(store.refreshedBridges) +
                WebTunnelBridgeCatalog.loadBundled(context)
            ).distinctBy { it.raw.lowercase() }
        return all.chunked(BATCH)
    }

    private companion object {
        const val BATCH = 3
    }
}

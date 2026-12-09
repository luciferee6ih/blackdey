package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.opera.OperaProxyArgs
import com.uacspoofer.mobile.engine.opera.OperaProxyProcess
import com.uacspoofer.mobile.engine.opera.OperaProxySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Opera Proxy inner core (`libopera_proxy.so`): runs as a child process exposing a local SOCKS5
 * proxy. When chained behind an outer leg (e.g. WARP or DIRECT), dials out through the outer leg's
 * SOCKS5 (`-proxy`) and, when [OperaProxySettings.bootstrapViaUpstream] is enabled, also reaches
 * the SurfEasy API through `-api-proxy`.
 */
internal class OperaInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
    private val settingsProvider: () -> OperaProxySettings = { OperaProxySettings.load(context) },
) : InnerLeg {
    override val name = "Opera Proxy"
    @Volatile private var process: OperaProxyProcess? = null

    override fun attempts(): List<InnerAttempt> {
        val settings = settingsProvider()
        val country = OperaProxySettings.normalizeCountry(settings.country)
            .takeIf { it in OperaProxySettings.VALID_COUNTRIES }
            ?: OperaProxySettings.DEFAULT_COUNTRY
        val bootstrap = if (settings.bootstrapViaUpstream) "upstream-api" else "direct-api"
        return listOf(
            InnerAttempt(
                key = "opera:$country:$bootstrap",
                label = "Opera Proxy ($country)",
            ),
        )
    }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int {
        stop()
        val settings = settingsProvider()
        val upstream = upstreamPort.takeIf { it > 0 }
        val bindPort = if (port <= 0 || port == OperaProxyArgs.FORBIDDEN_BIND_PORT) {
            OperaProxyProcess.pickFreeLoopbackPort()
        } else {
            port
        }
        log("opera: starting country=${settings.country}, upstream=${upstream ?: "none"}, bootstrapViaUpstream=${settings.bootstrapViaUpstream}")
        val started = try {
            OperaProxyProcess.start(
                context = context,
                settings = settings,
                bindPort = bindPort,
                upstreamSocksPort = upstream,
                readyTimeoutMs = READY_MS,
                onLine = { line -> log("opera: ${line.take(160)}") },
            )
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { stop() }
            throw cancelled
        }
        process = started
        return started.port
    }

    override fun isAlive(): Boolean = process?.isAlive == true

    override suspend fun stop(): Unit = withContext(Dispatchers.IO) {
        val current = process
        process = null
        current?.stop()
        Unit
    }

    companion object {
        const val READY_MS = 30_000L
    }
}

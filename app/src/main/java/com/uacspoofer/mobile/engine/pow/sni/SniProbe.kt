package com.uacspoofer.mobile.engine.pow.sni

import android.os.Build
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job

enum class SniFailureKind {
    NONE,
    RESET,
    TIMEOUT,
    TLS_ALERT,
    ALPN_MISMATCH,
    OTHER,
}

data class SniProbeResult(
    val ip: String,
    val port: Int,
    val sni: String,
    val ok: Boolean,
    val latencyMs: Long,
    val negotiatedAlpn: String? = null,
    val alpnUnknown: Boolean = false,
    val failure: SniFailureKind = if (ok) SniFailureKind.NONE else SniFailureKind.OTHER,
)

fun interface SniProber {
    suspend fun probe(
        ip: String,
        port: Int,
        sni: String,
        alpn: List<String>,
        timeoutMs: Int,
    ): SniProbeResult
}

open class SniProbe(
    private val rawSocketFactory: (ip: String, port: Int, timeoutMs: Int) -> Socket = ::defaultRawSocket,
    private val sslSocketFactoryProvider: () -> SSLSocketFactory = ::defaultSystemCaSslSocketFactory,
    private val apiLevelProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SniProber {

    override suspend fun probe(
        ip: String,
        port: Int,
        sni: String,
        alpn: List<String>,
        timeoutMs: Int,
    ): SniProbeResult = withContext(ioDispatcher) {
        val activeSocket = AtomicReference<Socket?>(null)
        val handle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { activeSocket.getAndSet(null)?.close() }
            }
        }
        val started = clockMs()
        var raw: Socket? = null
        var ssl: SSLSocket? = null
        try {
            raw = rawSocketFactory(ip, port, timeoutMs)
            activeSocket.set(raw)
            val sslSocket = sslSocketFactoryProvider()
                .createSocket(raw, sni, port, true) as SSLSocket
            ssl = sslSocket
            activeSocket.set(sslSocket)

            val params = sslSocket.sslParameters
            // Tolerate hostname mismatch against SNI (Cloudflare edge presents its own cert),
            // while still validating the chain against the system CA trust store.
            params.endpointIdentificationAlgorithm = null
            params.serverNames = listOf(SNIHostName(sni))

            var alpnRequested = false
            if (alpn.isNotEmpty() && apiLevelProvider() >= API_LEVEL_ALPN) {
                alpnRequested = runCatching {
                    params.applicationProtocols = alpn.toTypedArray()
                    true
                }.getOrDefault(false)
            }
            sslSocket.sslParameters = params
            sslSocket.soTimeout = timeoutMs
            sslSocket.startHandshake()

            val elapsed = (clockMs() - started).coerceAtLeast(0L)
            if (!alpnRequested) {
                return@withContext SniProbeResult(
                    ip = ip,
                    port = port,
                    sni = sni,
                    ok = true,
                    latencyMs = elapsed,
                    negotiatedAlpn = null,
                    alpnUnknown = true,
                    failure = SniFailureKind.NONE,
                )
            }

            val negotiated = runCatching { sslSocket.applicationProtocol }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
            val alpnOk = alpn.isEmpty() || (negotiated != null && negotiated in alpn)
            SniProbeResult(
                ip = ip,
                port = port,
                sni = sni,
                ok = alpnOk,
                latencyMs = elapsed,
                negotiatedAlpn = negotiated,
                alpnUnknown = false,
                failure = if (alpnOk) SniFailureKind.NONE else SniFailureKind.ALPN_MISMATCH,
            )
        } catch (t: Throwable) {
            val elapsed = (clockMs() - started).coerceAtLeast(0L)
            SniProbeResult(
                ip = ip,
                port = port,
                sni = sni,
                ok = false,
                latencyMs = elapsed,
                negotiatedAlpn = null,
                alpnUnknown = false,
                failure = classifyFailure(t),
            )
        } finally {
            handle?.dispose()
            activeSocket.set(null)
            runCatching { ssl?.close() }
            runCatching { raw?.close() }
        }
    }

    companion object : SniProbe() {
        const val DEFAULT_PORT = 443
        const val DEFAULT_TIMEOUT_MS = 2_500
        private const val API_LEVEL_ALPN = 29
        val DEFAULT_ALPN: List<String> = listOf("h2")

        internal fun classifyFailure(t: Throwable): SniFailureKind {
            val chain = generateSequence(t) { it.cause }.take(8).toList()
            for (err in chain) {
                if (err is SocketTimeoutException) return SniFailureKind.TIMEOUT
            }
            for (err in chain) {
                val msg = err.message?.lowercase().orEmpty()
                if (err is EOFException) return SniFailureKind.RESET
                if (err is SocketException) {
                    return when {
                        "timed out" in msg || "timeout" in msg -> SniFailureKind.TIMEOUT
                        "reset" in msg || "broken pipe" in msg || "abort" in msg || "refused" in msg ->
                            SniFailureKind.RESET
                        else -> SniFailureKind.OTHER
                    }
                }
                if (err is SSLHandshakeException || err is SSLException) {
                    return when {
                        "timed out" in msg || "timeout" in msg -> SniFailureKind.TIMEOUT
                        "reset" in msg || "broken pipe" in msg || "eof" in msg -> SniFailureKind.RESET
                        else -> SniFailureKind.TLS_ALERT
                    }
                }
            }
            return SniFailureKind.OTHER
        }

        private fun defaultRawSocket(ip: String, port: Int, timeoutMs: Int): Socket {
            val socket = Socket(Proxy.NO_PROXY)
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(InetAddress.getByName(ip), port), timeoutMs)
            socket.soTimeout = timeoutMs
            return socket
        }

        private fun defaultSystemCaSslSocketFactory(): SSLSocketFactory {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, tmf.trustManagers, null)
            return ctx.socketFactory
        }
    }
}

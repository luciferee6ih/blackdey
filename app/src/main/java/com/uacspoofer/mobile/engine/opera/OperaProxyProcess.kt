package com.uacspoofer.mobile.engine.opera

import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import com.uacspoofer.mobile.engine.chain.legs.CoreProcess
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OperaProxyMissingException : IllegalStateException(NativeBins.missingMessage("libopera_proxy.so"))

/**
 * Manages the `libopera_proxy.so` child process using [CoreProcess] helpers, exposing a local
 * SOCKS5 listener on loopback and piping stdout/stderr lines to [AppLogRepository] tagged `[OPERA]`.
 */
internal class OperaProxyProcess private constructor(
    private val core: CoreProcess,
    val port: Int,
) {
    val isAlive: Boolean get() = core.isAlive

    fun lastLines(): String = core.lastLines()

    fun stop() {
        val wasAlive = core.isAlive
        core.stop()
        if (wasAlive) {
            AppLogRepository.info(LogSource.PROXY, "$LOG_TAG stopped (port $port)")
        }
    }

    companion object {
        const val LIB_NAME = "libopera_proxy.so"
        const val LOG_TAG = "[OPERA]"
        const val DEFAULT_READY_TIMEOUT_MS = 30_000L

        fun binary(context: Context): File? = CoreProcess.binary(context, LIB_NAME)

        fun isBundled(context: Context): Boolean = binary(context) != null

        fun pickFreeLoopbackPort(): Int {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            repeat(8) {
                val port = ServerSocket(0, 1, loopback).use { it.localPort }
                if (port != OperaProxyArgs.FORBIDDEN_BIND_PORT) return port
            }
            error("could not allocate a free loopback port")
        }

        suspend fun start(
            context: Context,
            settings: OperaProxySettings = OperaProxySettings(),
            bindPort: Int = pickFreeLoopbackPort(),
            upstreamSocksPort: Int? = null,
            readyTimeoutMs: Long = DEFAULT_READY_TIMEOUT_MS,
            onLine: ((String) -> Unit)? = null,
        ): OperaProxyProcess {
            val bin = binary(context)
            if (bin == null) {
                AppLogRepository.error(LogSource.PROXY, "$LOG_TAG opera-proxy binary not bundled")
                throw OperaProxyMissingException()
            }
            val baseArgs = OperaProxyArgs.build(
                settings = settings,
                bindPort = bindPort,
                upstreamSocksPort = upstreamSocksPort,
            )
            // Manual firewall (Opera card): -fake-SNI and -override-proxy-address.
            val args = EngineFirewallRuntime.applied(context, FirewallEngine.OPERA)
                ?.let { ManualFirewallInject.operaArgs(baseArgs, it) } ?: baseArgs
            val country = OperaProxySettings.normalizeCountry(settings.country)
            AppLogRepository.info(
                LogSource.PROXY,
                "$LOG_TAG starting on 127.0.0.1:$bindPort (country=$country, upstream=${upstreamSocksPort ?: "none"}, bootstrapViaUpstream=${settings.bootstrapViaUpstream})",
            )
            val core = withContext(Dispatchers.IO) {
                CoreProcess.start(
                    context = context,
                    libName = LIB_NAME,
                    name = "opera",
                    args = args,
                    onLine = { line ->
                        AppLogRepository.info(LogSource.PROXY, "$LOG_TAG $line")
                        onLine?.invoke(line)
                    },
                )
            }
            try {
                withContext(Dispatchers.IO) {
                    core.awaitSocks(bindPort, readyTimeoutMs)
                }
            } catch (t: Throwable) {
                core.stop()
                if (t !is CancellationException) {
                    AppLogRepository.warning(
                        LogSource.PROXY,
                        "$LOG_TAG failed to open SOCKS5 on 127.0.0.1:$bindPort",
                        t,
                    )
                }
                throw t
            }
            AppLogRepository.success(LogSource.PROXY, "$LOG_TAG SOCKS5 listening on 127.0.0.1:$bindPort")
            return OperaProxyProcess(core, bindPort)
        }
    }
}

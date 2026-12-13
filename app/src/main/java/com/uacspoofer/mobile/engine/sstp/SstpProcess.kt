package com.uacspoofer.mobile.engine.sstp

import com.uacspoofer.mobile.engine.addon.EngineRunner
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class SstpMissingException : IllegalStateException(NativeBins.missingMessage("libsstp_proxy.so"))

internal class SstpProcess private constructor(
    private val process: Process,
    private val readerThread: Thread,
    val port: Int,
) {
    val isAlive: Boolean get() = runCatching { process.isAlive }.getOrDefault(false)

    fun stop() {
        val wasAlive = isAlive
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(2_000L, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(1_500L, TimeUnit.MILLISECONDS) }
        }
        runCatching { readerThread.join(250L) }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        runCatching { process.outputStream.close() }
        if (wasAlive) {
            AppLogRepository.info(LogSource.PROXY, "$LOG_TAG stopped (port $port)")
        }
    }

    companion object {
        const val LIB_NAME = "libsstp_proxy.so"
        const val LOG_TAG = "[SSTP]"
        /** TLS, PPP and sign-in to the server happen before the SOCKS5 port opens. */
        const val START_TIMEOUT_MS = 30_000L

        fun binary(context: Context): File? {
            return NativeBins.find(context, LIB_NAME)
        }

        fun isBundled(context: Context): Boolean = binary(context) != null

        fun pickFreeLoopbackPort(): Int {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            return ServerSocket(0, 1, loopback).use { it.localPort }
        }

        suspend fun start(
            context: Context,
            server: SstpServer,
            settings: SstpSettings,
            readyTimeoutMs: Long = START_TIMEOUT_MS,
            onLine: ((String) -> Unit)? = null,
        ): SstpProcess {
            val bin = binary(context)
            if (bin == null) {
                AppLogRepository.error(LogSource.PROXY, "$LOG_TAG sstp-proxy binary not bundled")
                throw SstpMissingException()
            }
            val port = pickFreeLoopbackPort()
            // Manual firewall (SSTP card): SNI and / or a fixed server address.
            val (dialServer, dialSettings) = EngineFirewallRuntime.applied(context, FirewallEngine.SSTP)?.let { fw ->
                val (host, fwPort, sni) = ManualFirewallInject.sstp(server.host, server.port, settings.sni, fw)
                server.copy(host = host, port = fwPort) to settings.copy(sni = sni)
            } ?: (server to settings)
            val args = SstpArgs.build(dialServer, dialSettings, port)
            val work = File(context.applicationContext.filesDir, "sstp").apply { mkdirs() }

            AppLogRepository.info(
                LogSource.PROXY,
                "$LOG_TAG starting on 127.0.0.1:$port (server=${dialServer.address}, fp=${dialSettings.fingerprint.ifBlank { "default" }})",
            )
            // Bundled / add-on binary: exec'd as before; downloaded engine: runs in an engine host.
            val proc = try {
                withContext(Dispatchers.IO) {
                    EngineRunner.start(context, LIB_NAME, "sstp", args, work, linkerFallback = false)
                }
            } catch (t: Throwable) {
                if (t !is CancellationException) AppLogRepository.error(LogSource.PROXY, "$LOG_TAG could not start: ${t.message.orEmpty().take(160)}")
                throw t
            }
            val reader = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            val line = raw.trim()
                            if (line.isNotEmpty()) {
                                AppLogRepository.info(LogSource.PROXY, "$LOG_TAG ${line.take(220)}")
                                onLine?.invoke(line)
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "sstp-log"
                start()
            }

            val wrapper = SstpProcess(proc, reader, port)
            try {
                awaitSocksPort(wrapper, port, readyTimeoutMs)
            } catch (t: Throwable) {
                wrapper.stop()
                if (t !is CancellationException) {
                    AppLogRepository.warning(
                        LogSource.PROXY,
                        "$LOG_TAG failed to open SOCKS5 on 127.0.0.1:$port",
                        t,
                    )
                }
                throw t
            }
            AppLogRepository.success(LogSource.PROXY, "$LOG_TAG SOCKS5 listening on 127.0.0.1:$port")
            return wrapper
        }

        private suspend fun awaitSocksPort(proc: SstpProcess, port: Int, timeoutMs: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                coroutineContext.ensureActive()
                if (!proc.isAlive) error("sstp-proxy exited before opening SOCKS5 port")
                val ready = withContext(Dispatchers.IO) {
                    runCatching {
                        Socket().use { s ->
                            s.connect(InetSocketAddress("127.0.0.1", port), 500)
                            s.soTimeout = 500
                            s.getOutputStream().write(byteArrayOf(5, 1, 0))
                            s.getInputStream().read() == 5 && s.getInputStream().read() == 0
                        }
                    }.getOrDefault(false)
                }
                if (ready) return
                delay(150L)
            }
            error("sstp-proxy timed out waiting for SOCKS5 on 127.0.0.1:$port")
        }
    }
}


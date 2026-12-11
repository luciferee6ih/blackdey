package com.uacspoofer.mobile.engine.openrung

import com.uacspoofer.mobile.runtime.startTracked
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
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
import org.json.JSONArray
import org.json.JSONObject

class OpenRungMissingException : IllegalStateException(NativeBins.missingMessage("libopenrung_proxy.so"))

internal class OpenRungProcess private constructor(
    private val process: Process,
    private val readerThread: Thread,
    val port: Int,
) {
    val isAlive: Boolean get() = runCatching { process.isAlive }.getOrDefault(false)

    fun stop() {
        val wasAlive = isAlive
        // Close stdin first so SingBoxStopsOnStdinClose terminates the child sing-box cleanly.
        runCatching { process.outputStream.close() }
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(2_500L, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(1_500L, TimeUnit.MILLISECONDS) }
        }
        runCatching { readerThread.join(250L) }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        if (wasAlive) {
            AppLogRepository.info(LogSource.PROXY, "$LOG_TAG stopped (port $port)")
        }
    }

    companion object {
        const val LIB_NAME = "libopenrung_proxy.so"
        const val LOG_TAG = "[OPENRUNG]"
        const val START_TIMEOUT_MS = 15_000L

        fun binary(context: Context): File? {
            return NativeBins.find(context, LIB_NAME)
        }

        fun isBundled(context: Context): Boolean = binary(context) != null

        fun stateDir(context: Context): File =
            File(context.applicationContext.filesDir, "openrung").apply { mkdirs() }

        fun pickTwoFreeLoopbackPorts(): Pair<Int, Int> {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            ServerSocket(0, 1, loopback).use { s1 ->
                ServerSocket(0, 1, loopback).use { s2 ->
                    return s1.localPort to s2.localPort
                }
            }
        }

        /** On-demand relay list via `openrung-proxy list -json`. Kills child on cancellation. */
        suspend fun fetchRelays(
            context: Context,
            upstreamProxy: String? = null,
        ): List<OpenRungRelay> = withContext(Dispatchers.IO) {
            val bin = binary(context) ?: throw OpenRungMissingException()
            val dir = stateDir(context)
            val args = OpenRungArgs.buildList(dir.absolutePath, upstreamProxy)
            val proc = ProcessBuilder(listOf(bin.absolutePath) + args)
                .directory(dir)
                .redirectErrorStream(false)
                .startTracked("openrung-list")
            try {
                val stdout = proc.inputStream.bufferedReader().use { it.readText() }
                val finished = proc.waitFor(30, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    error("openrung-proxy list timed out")
                }
                if (proc.exitValue() != 0) {
                    val err = runCatching { proc.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
                    error(err.trim().ifBlank { "openrung-proxy list failed (${proc.exitValue()})" })
                }
                parseRelaysJson(stdout)
            } catch (t: Throwable) {
                runCatching { proc.destroyForcibly() }
                throw t
            } finally {
                runCatching { proc.inputStream.close() }
                runCatching { proc.errorStream.close() }
                runCatching { proc.outputStream.close() }
            }
        }

        /**
         * Parses `openrung-proxy list -json` output.
         * Fields (relays.go relayJSON @ b165a27): id, label, country_code, country, public_host, public_port, latency_ms, reachable.
         */
        internal fun parseRelaysJson(raw: String): List<OpenRungRelay> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("relays") ?: JSONArray()
            }
            val out = mutableListOf<OpenRungRelay>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id").ifBlank { item.optString("relay_id") }
                if (id.isBlank()) continue
                val label = item.optString("label").ifBlank { id.take(16) }
                val country = item.optString("country_code").ifBlank { item.optString("country") }.uppercase()
                val endpoint = item.optString("endpoint").ifBlank {
                    val host = item.optString("public_host")
                    val port = item.optInt("public_port", 0)
                    if (host.isNotBlank() && port > 0) "$host:$port" else ""
                }
                val lat = when {
                    item.has("latency_ms") && !item.isNull("latency_ms") -> item.optLong("latency_ms", -1L).takeIf { it >= 0 }
                    item.has("latencyMs") && !item.isNull("latencyMs") -> item.optLong("latencyMs", -1L).takeIf { it >= 0 }
                    else -> null
                }
                val err = item.optString("error").trim()
                val reachable = if (item.has("reachable")) item.optBoolean("reachable") else (err.isEmpty() && lat != null)
                out += OpenRungRelay(id, label, country, endpoint, if (reachable) lat else null, reachable)
            }
            return out.sortedWith(compareBy({ !it.reachable }, { it.latencyMs ?: Long.MAX_VALUE }))
        }

        suspend fun start(
            context: Context,
            settings: OpenRungSettings = OpenRungSettings.load(context),
            readyTimeoutMs: Long = START_TIMEOUT_MS,
            onLine: ((String) -> Unit)? = null,
        ): OpenRungProcess {
            val bin = binary(context)
            if (bin == null) {
                AppLogRepository.error(LogSource.PROXY, "$LOG_TAG openrung-proxy binary not bundled")
                throw OpenRungMissingException()
            }
            val (httpPort, socksPort) = pickTwoFreeLoopbackPorts()
            val dir = stateDir(context)
            val args = OpenRungArgs.buildConnect(settings, httpPort, socksPort, dir.absolutePath)

            AppLogRepository.info(
                LogSource.PROXY,
                "$LOG_TAG starting on 127.0.0.1:$socksPort (relay=${settings.selectedRelay.ifBlank { "auto" }})",
            )
            val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
                .directory(dir)
                .redirectErrorStream(true)
            pb.environment()["HOME"] = dir.absolutePath
            pb.environment()["OPENRUNG_STATE_DIR"] = dir.absolutePath
            pb.environment()["TMPDIR"] = File(dir, "tmp").apply { mkdirs() }.absolutePath

            val proc = withContext(Dispatchers.IO) { pb.startTracked("openrung") }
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
                name = "openrung-log"
                start()
            }

            val wrapper = OpenRungProcess(proc, reader, socksPort)
            try {
                awaitSocksPort(wrapper, socksPort, readyTimeoutMs)
            } catch (t: Throwable) {
                wrapper.stop()
                if (t !is CancellationException) {
                    AppLogRepository.warning(
                        LogSource.PROXY,
                        "$LOG_TAG failed to open SOCKS5 on 127.0.0.1:$socksPort",
                        t,
                    )
                }
                throw t
            }
            AppLogRepository.success(LogSource.PROXY, "$LOG_TAG SOCKS5 listening on 127.0.0.1:$socksPort")
            return wrapper
        }

        private suspend fun awaitSocksPort(proc: OpenRungProcess, port: Int, timeoutMs: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                coroutineContext.ensureActive()
                if (!proc.isAlive) error("openrung-proxy exited before opening SOCKS5 port")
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
            error("openrung-proxy timed out waiting for SOCKS5 on 127.0.0.1:$port")
        }
    }
}


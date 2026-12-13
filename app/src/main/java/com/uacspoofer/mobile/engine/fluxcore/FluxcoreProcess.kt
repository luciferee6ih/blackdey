package com.uacspoofer.mobile.engine.fluxcore

import com.uacspoofer.mobile.engine.addon.EngineRunner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class FluxcoreMissingException : IllegalStateException(NativeBins.missingMessage("libfluxcore.so"))

internal class FluxcoreProcess private constructor(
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
        const val LIB_NAME = "libfluxcore.so"
        const val LOG_TAG = "[FLUXCORE]"
        const val START_TIMEOUT_MS = 15_000L
        /** A downloaded core starts in an engine host (decrypt + load) before it runs. */
        private const val IMPORT_TIMEOUT_S = 20L

        fun binary(context: Context): File? {
            return NativeBins.find(context, LIB_NAME)
        }

        fun isBundled(context: Context): Boolean = binary(context) != null

        fun workDir(context: Context): File =
            File(context.applicationContext.filesDir, "fluxcore").apply { mkdirs() }

        fun configFile(context: Context): File =
            File(File(workDir(context), "config/fluxcore").apply { mkdirs() }, "config.json")

        fun pickTwoFreeLoopbackPorts(): Pair<Int, Int> {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            ServerSocket(0, 1, loopback).use { s1 ->
                ServerSocket(0, 1, loopback).use { s2 ->
                    return s1.localPort to s2.localPort
                }
            }
        }

        private fun buildEnv(work: File): Map<String, String> = mapOf(
            "HOME" to work.absolutePath,
            "XDG_CONFIG_HOME" to File(work, "config").apply { mkdirs() }.absolutePath,
            "XDG_STATE_HOME" to File(work, "state").apply { mkdirs() }.absolutePath,
            "TMPDIR" to File(work, "tmp").apply { mkdirs() }.absolutePath,
        )

        suspend fun importRecoveryKey(context: Context, recoveryKey: String): Result<String> =
            withContext(Dispatchers.IO) {
                runCatching {
                    binary(context) ?: throw FluxcoreMissingException()
                    val work = workDir(context)
                    val args = FluxcoreArgs.buildIdentityImport(recoveryKey)
                    val proc = EngineRunner.start(context, LIB_NAME, "fluxcore-import", args, work, buildEnv(work), linkerFallback = false)
                    // Read on a side thread: a core that hangs must not block past the timeout.
                    val buf = StringBuilder()
                    val reader = Thread({
                        runCatching { proc.inputStream.bufferedReader().use { r -> buf.append(r.readText()) } }
                    }, "fluxcore-import-out").apply { isDaemon = true; start() }
                    val finished = proc.waitFor(IMPORT_TIMEOUT_S, TimeUnit.SECONDS)
                    if (!finished) {
                        runCatching { proc.destroyForcibly() }
                        AppLogRepository.warning(LogSource.PROXY, "$LOG_TAG identity import timed out after ${IMPORT_TIMEOUT_S}s")
                        error("identity import timed out")
                    }
                    reader.join(2_000L)
                    val output = synchronized(buf) { buf.toString() }.trim()
                    if (proc.exitValue() != 0) {
                        error(output.ifBlank { "identity import failed (${proc.exitValue()})" })
                    }
                    output
                }
            }

        suspend fun start(
            context: Context,
            settings: FluxcoreSettings = FluxcoreSettings.load(context),
            readyTimeoutMs: Long = START_TIMEOUT_MS,
            onLine: ((String) -> Unit)? = null,
        ): FluxcoreProcess {
            val bin = binary(context)
            if (bin == null) {
                AppLogRepository.error(LogSource.PROXY, "$LOG_TAG fluxcore binary not bundled")
                throw FluxcoreMissingException()
            }
            val (socksPort, httpPort) = pickTwoFreeLoopbackPorts()
            val args = FluxcoreArgs.buildRun(settings, socksPort, httpPort)
            val work = workDir(context)

            AppLogRepository.info(
                LogSource.PROXY,
                "$LOG_TAG starting on 127.0.0.1:$socksPort (transport=${settings.transport.name}, country=${settings.country.ifBlank { "auto" }})",
            )
            // Bundled / add-on binary: exec'd as before; downloaded engine: runs in an engine host.
            val proc = try {
                withContext(Dispatchers.IO) { EngineRunner.start(context, LIB_NAME, "fluxcore", args, work, buildEnv(work), linkerFallback = false) }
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
                name = "fluxcore-log"
                start()
            }

            val wrapper = FluxcoreProcess(proc, reader, socksPort)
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

        private suspend fun awaitSocksPort(proc: FluxcoreProcess, port: Int, timeoutMs: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                coroutineContext.ensureActive()
                if (!proc.isAlive) error("fluxcore exited before opening SOCKS5 port")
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
            error("fluxcore timed out waiting for SOCKS5 on 127.0.0.1:$port")
        }
    }
}


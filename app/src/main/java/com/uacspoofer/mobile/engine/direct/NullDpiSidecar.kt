package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.addon.EngineRunner
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.Process as AndroidProcess
import android.os.SystemClock
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Our own lightweight wrapper around `libnulldpi.so` used as an optional DPI-evasion SOCKS5 layer
 * inside DIRECT UAC. No background threads when idle; fully killed on stop.
 */
internal class NullDpiSidecar private constructor(
    private val process: Process,
    private val readerThread: Thread,
    val port: Int,
) {
    // Process.isAlive / waitFor(timeout) / destroyForcibly are API 26; minSdk is 24. On Android 7
    // isAlive threw NoSuchMethodError, runCatching turned it into "dead", and NullDPI always
    // "exited before opening SOCKS5 port". exitValue() works on every level.
    val isAlive: Boolean get() = processAlive(process)

    fun exitCode(): Int? = runCatching { process.exitValue() }.getOrNull()

    fun stop() {
        val wasAlive = isAlive
        runCatching { process.destroy() }
        if (!waitForExit(process, 2_000L)) {
            if (android.os.Build.VERSION.SDK_INT >= 26) runCatching { process.destroyForcibly() }
            else runCatching { process.destroy() }
            waitForExit(process, 1_500L)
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
        internal fun processAlive(process: Process): Boolean = try {
            process.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        } catch (_: Throwable) {
            false
        }

        private fun waitForExit(process: Process, timeoutMs: Long): Boolean {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (processAlive(process)) {
                if (SystemClock.elapsedRealtime() >= deadline) return false
                runCatching { Thread.sleep(40L) }
            }
            return true
        }

        const val LIB_NAME = "libnulldpi.so"
        const val LOG_TAG = "[NULLDPI]"
        const val START_TIMEOUT_MS = 15_000L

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
            settings: NullDpiSettings = NullDpiSettings.load(context),
            readyTimeoutMs: Long = START_TIMEOUT_MS,
        ): NullDpiSidecar {
            binary(context) ?: error(NativeBins.missingMessage(LIB_NAME))
            val port = pickFreeLoopbackPort()
            val args = NullDpiArgs.buildServe(
                socksPort = port,
                parentPid = AndroidProcess.myPid().toLong(),
                strategy = settings.strategy,
            )
            val work = File(context.applicationContext.filesDir, "nulldpi").apply { mkdirs() }
            val env = mapOf(
                "HOME" to work.absolutePath,
                "XDG_CONFIG_HOME" to File(work, "config").apply { mkdirs() }.absolutePath,
                "XDG_STATE_HOME" to File(work, "state").apply { mkdirs() }.absolutePath,
                "TMPDIR" to File(work, "tmp").apply { mkdirs() }.absolutePath,
            )

            AppLogRepository.info(LogSource.PROXY, "$LOG_TAG starting on 127.0.0.1:$port (strategy=${settings.strategy})")
            // Bundled / add-on binary: exec'd as before; downloaded engine: runs in an engine host.
            val proc = withContext(Dispatchers.IO) { EngineRunner.start(context, LIB_NAME, "nulldpi", args, work, env, linkerFallback = false) }
            val reader = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            val line = raw.trim()
                            if (line.isNotEmpty()) {
                                AppLogRepository.info(LogSource.PROXY, "$LOG_TAG ${line.take(200)}")
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "nulldpi-log"
                start()
            }

            val wrapper = NullDpiSidecar(proc, reader, port)
            try {
                awaitSocksPort(wrapper, port, readyTimeoutMs)
            } catch (t: Throwable) {
                wrapper.stop()
                if (t !is CancellationException) {
                    AppLogRepository.warning(LogSource.PROXY, "[DIRECT] $LOG_TAG failed to open SOCKS5 on 127.0.0.1:$port: ${t.message}", t)
                }
                throw t
            }
            AppLogRepository.success(LogSource.PROXY, "$LOG_TAG SOCKS5 listening on 127.0.0.1:$port")
            return wrapper
        }

        private suspend fun awaitSocksPort(proc: NullDpiSidecar, port: Int, timeoutMs: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                coroutineContext.ensureActive()
                if (!proc.isAlive) {
                    val code = runCatching { proc.exitCode() }.getOrNull()
                    error("nulldpi exited before opening SOCKS5 port (exit ${code ?: "?"})")
                }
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
            error("nulldpi timed out waiting for SOCKS5 on 127.0.0.1:$port")
        }
    }
}


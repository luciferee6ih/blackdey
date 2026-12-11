package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.runtime.startTracked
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
import java.util.concurrent.TimeUnit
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
            val bin = binary(context) ?: error(NativeBins.missingMessage(LIB_NAME))
            val port = pickFreeLoopbackPort()
            val args = NullDpiArgs.buildServe(
                socksPort = port,
                parentPid = AndroidProcess.myPid().toLong(),
                strategy = settings.strategy,
            )
            val work = File(context.applicationContext.filesDir, "nulldpi").apply { mkdirs() }
            val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
                .directory(work)
                .redirectErrorStream(true)
            pb.environment()["HOME"] = work.absolutePath
            pb.environment()["XDG_CONFIG_HOME"] = File(work, "config").apply { mkdirs() }.absolutePath
            pb.environment()["XDG_STATE_HOME"] = File(work, "state").apply { mkdirs() }.absolutePath
            pb.environment()["TMPDIR"] = File(work, "tmp").apply { mkdirs() }.absolutePath

            AppLogRepository.info(LogSource.PROXY, "$LOG_TAG starting on 127.0.0.1:$port (strategy=${settings.strategy})")
            val proc = withContext(Dispatchers.IO) { pb.startTracked("nulldpi", context) }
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
                    AppLogRepository.warning(LogSource.PROXY, "$LOG_TAG failed to open SOCKS5 on 127.0.0.1:$port", t)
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
                if (!proc.isAlive) error("nulldpi exited before opening SOCKS5 port")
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


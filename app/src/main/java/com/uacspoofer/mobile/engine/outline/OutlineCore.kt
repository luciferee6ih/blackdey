package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.runtime.startTracked
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.uacspoofer.mobile.engine.tor.TorExec
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

class OutlineMissingException : IllegalStateException(NativeBins.missingMessage("liboutline.so"))

/**
 * One running Outline core (`liboutline.so`, built from `core/outline` on the upstream Outline
 * SDK, see .github/workflows/build.yml), exec'd from nativeLibraryDir like the Amnezia and Geph
 * engines: a child process with the app's UID, so a crash in it never takes the app down and its
 * own TCP connections to the server never loop through the VPN (the app excludes itself from the TUN).
 *
 * It serves the access key as a loopback SOCKS5; the app's TUN relay carries the device traffic
 * to it. Progress arrives as stdout lines (see core/outline/main.go).
 */
internal class OutlineCore private constructor(
    private val process: Process,
    private val quiet: Boolean,
) {

    /** Result of the core's TCP reach to the server: ms when it opened, or the reason it did not. */
    sealed class Reach {
        data class Ok(val ms: Long) : Reach()
        data class Failed(val reason: String) : Reach()
    }

    @Volatile var reach: Reach? = null
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var listening: Boolean = false
        private set

    val isAlive: Boolean get() = runCatching { process.isAlive }.getOrDefault(false)

    /** Asks the core to exit (SIGTERM), then makes sure of it. */
    fun stop() {
        if (!isAlive) return
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(1_200, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
        }
        runCatching { process.inputStream.close() }
        runCatching { process.outputStream.close() }
    }

    /** Waits for the core's TCP reach to the server; null on timeout, cancel, or when the core exits. */
    fun awaitReach(budgetMs: Long, cancelled: () -> Boolean): Reach? {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        while (SystemClock.elapsedRealtime() < deadline && !cancelled()) {
            reach?.let { return it }
            if (!isAlive) return null
            try {
                Thread.sleep(40)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        return reach
    }

    fun awaitListening(budgetMs: Long, cancelled: () -> Boolean = { false }): Boolean {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        while (SystemClock.elapsedRealtime() < deadline && !cancelled()) {
            if (listening) return true
            if (!isAlive) return false
            try {
                Thread.sleep(40)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return listening
    }

    private fun onLine(line: String) {
        when {
            line.startsWith("listening ") -> listening = true
            line.startsWith("reach ok") -> {
                val ms = line.substringAfter("reach ok").trim().toLongOrNull() ?: 0L
                reach = Reach.Ok(ms)
                if (!quiet) {
                    AppLogRepository.info(LogSource.SERVICE, "[OUTLINE] server reached over TCP in ${ms}ms")
                }
                return
            }
            line.startsWith("reach failed") -> {
                val reason = line.substringAfter("reach failed").trim().take(200)
                reach = Reach.Failed(reason)
                if (!quiet) {
                    AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] server did not accept TCP: $reason")
                }
                return
            }
            line.startsWith("dial failed") -> {
                if (!quiet) {
                    AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core: ${line.take(200)}")
                }
                return
            }
            line.startsWith("error ") -> {
                lastError = line.removePrefix("error ").take(200)
                if (!quiet) {
                    AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] core: ${lastError.orEmpty()}")
                }
                return
            }
        }
        if (!quiet) {
            AppLogRepository.debug(LogSource.SERVICE, "[OUTLINE] " + line.take(300))
        }
    }

    companion object {
        private const val TAG = "OUTLINE"
        const val BINARY = "liboutline.so"
        private val configSeq = AtomicLong(0L)

        fun binary(context: Context): File? =
            NativeBins.find(context, BINARY)

        fun available(context: Context): Boolean = binary(context.applicationContext) != null

        fun dir(context: Context): File = File(context.applicationContext.noBackupFilesDir, "outline").apply { mkdirs() }

        /**
         * Starts the core with [runtime] (see [OutlineKey.runtimeJson]). The config file holds the
         * secret: it is written with owner-only access under a unique name so parallel probes never
         * collide, and the core deletes it once read.
         */
        fun start(
            context: Context,
            runtime: JSONObject,
            quiet: Boolean = false,
            onExit: (Int) -> Unit,
        ): OutlineCore {
            val bin = binary(context) ?: throw OutlineMissingException()
            val workDir = dir(context)
            val seq = configSeq.incrementAndGet()
            val cfg = File(workDir, "run-${SystemClock.elapsedRealtime()}-$seq.json")
            cfg.writeText(runtime.toString())
            cfg.setReadable(false, false)
            cfg.setReadable(true, true)
            val args = listOf("-config", cfg.absolutePath)
            val attempts = listOfNotNull(
                TorExec.argv(bin, args),
                TorExec.detectLinker()?.let { TorExec.argv(bin, args, linker = it) },
            ).distinct()
            var started: Process? = null
            var lastError: Throwable? = null
            for (argv in attempts) {
                val result = runCatching {
                    ProcessBuilder(argv).directory(workDir).redirectErrorStream(true).also { pb ->
                        pb.environment().apply {
                            put("HOME", workDir.absolutePath)
                            put("TMPDIR", context.cacheDir.absolutePath)
                            // Small heap target: the core is a long-running background process.
                            put("GOGC", "50")
                        }
                    }.startTracked("outline", context)
                }
                if (result.isSuccess) {
                    started = result.getOrThrow()
                    break
                }
                lastError = result.exceptionOrNull()
            }
            val process = started ?: run {
                cfg.delete()
                throw IllegalStateException("Could not start the Outline core", lastError)
            }
            val core = OutlineCore(process, quiet)
            Thread({
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { r ->
                        while (true) {
                            val line = r.readLine()?.trim() ?: break
                            if (line.isNotEmpty()) core.onLine(line)
                        }
                    }
                }
                val code = runCatching { process.waitFor() }.getOrDefault(-1)
                // Never left behind, whatever happened to the core.
                cfg.delete()
                Log.i(TAG, "core-$seq exited with $code")
                onExit(code)
            }, "outline-core-$seq").apply { isDaemon = true }.start()
            return core
        }
    }
}


package com.uacspoofer.mobile.engine.openvpn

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
import org.json.JSONObject

class OpenVpnMissingException : IllegalStateException(NativeBins.missingMessage("libopenvpn.so"))

/**
 * One running OpenVPN core (`libopenvpn.so`, built from `core/openvpn` on the minivpn client and
 * wireguard-go's userspace stack, see .github/workflows/build.yml), exec'd from nativeLibraryDir
 * like the Amnezia and Outline cores: a child process with the app's UID, so a crash in it never
 * takes the app down and its own socket never loops through the VPN (the app excludes itself).
 *
 * The core dials the server, completes the OpenVPN handshake and only then serves the tunnel as a
 * loopback SOCKS5; the app's TUN relay carries the device traffic to it. Progress arrives as
 * stdout lines (see core/openvpn/main.go).
 */
internal class OpenVpnCore private constructor(private val process: Process) {

    @Volatile var handshakeMs: Long? = null
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var listening: Boolean = false
        private set
    @Volatile var tunnelIp: String = ""
        private set

    val isAlive: Boolean get() = runCatching { process.isAlive }.getOrDefault(false)

    /** Asks the core to exit (SIGTERM closes the tunnel cleanly), then makes sure of it. */
    fun stop() {
        if (!isAlive) return
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(1_500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
        }
        runCatching { process.inputStream.close() }
        runCatching { process.outputStream.close() }
    }

    /**
     * Waits until the SOCKS5 is up, which the core only does after a completed handshake. False on
     * timeout, when the core exits (its `error` line is in [lastError]) or when [cancelled].
     */
    fun awaitReady(budgetMs: Long, cancelled: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        while (SystemClock.elapsedRealtime() < deadline && !cancelled()) {
            if (listening) return true
            if (!isAlive) return listening
            Thread.sleep(100)
        }
        return listening
    }

    private fun onLine(line: String) {
        when {
            line.startsWith("listening ") -> {
                listening = true
                return
            }
            line.startsWith("connecting ") -> {
                AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] dial ${line.removePrefix("connecting ").substringBefore(' ')}")
                return
            }
            line.startsWith("handshake ok") -> {
                val ms = line.substringAfter("handshake ok").trim().toLongOrNull() ?: 0L
                if (handshakeMs == null) handshakeMs = ms
                AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] handshake ok ${ms}ms")
                return
            }
            line.startsWith("tunnel ") -> {
                tunnelIp = line.removePrefix("tunnel ").substringBefore(' ')
                AppLogRepository.debug(LogSource.SERVICE, "[OPENVPN] tunnel address pushed, mtu ${line.substringAfter("mtu ", "?")}")
                return
            }
            line.startsWith("keepalive failed") -> {
                AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] ${line.substringAfter("failed").trim()} keepalive probe(s) unanswered through the tunnel")
                return
            }
            line.startsWith("keepalive ok") -> {
                AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] keepalive answered again")
                return
            }
            line == "closed" -> {
                AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] the server or the network ended the tunnel")
                return
            }
            line.startsWith("error ") -> {
                lastError = line.removePrefix("error ").take(200)
                AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] core: ${lastError.orEmpty()}")
                return
            }
            line.startsWith("warn ") -> {
                // A server's refusal ("server says: …") is the useful failure reason when no error follows.
                if (lastError == null && line.contains("server says")) lastError = line.removePrefix("warn ").take(200)
                AppLogRepository.debug(LogSource.SERVICE, "[OPENVPN] " + line.take(300))
                return
            }
        }
        AppLogRepository.debug(LogSource.SERVICE, "[OPENVPN] " + line.take(300))
    }

    companion object {
        private const val TAG = "OPENVPN"
        const val BINARY = "libopenvpn.so"

        fun binary(context: Context): File? =
            NativeBins.find(context, BINARY)

        fun available(context: Context): Boolean = binary(context.applicationContext) != null

        fun dir(context: Context): File = File(context.applicationContext.noBackupFilesDir, "openvpn").apply { mkdirs() }

        /**
         * Starts the core with [runtime] (see [OpenVpnProfile.runtimeJson]). The file holds the
         * client key and any password: it is written with owner-only access and the core deletes it
         * once read.
         */
        fun start(context: Context, runtime: JSONObject, onExit: (Int) -> Unit): OpenVpnCore {
            val bin = binary(context) ?: throw OpenVpnMissingException()
            val workDir = dir(context)
            val cfg = File(workDir, "run-${SystemClock.elapsedRealtime()}.json")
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
                    }.startTracked("openvpn", context)
                }
                if (result.isSuccess) {
                    started = result.getOrThrow()
                    break
                }
                lastError = result.exceptionOrNull()
            }
            val process = started ?: run {
                cfg.delete()
                throw IllegalStateException("Could not start the OpenVPN core", lastError)
            }
            val core = OpenVpnCore(process)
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
                Log.i(TAG, "core exited with $code")
                onExit(code)
            }, "openvpn-core").apply { isDaemon = true }.start()
            return core
        }
    }
}

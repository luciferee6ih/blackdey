package com.uacspoofer.mobile.engine.foxy.arman

import com.uacspoofer.mobile.runtime.startTracked
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import com.uacspoofer.mobile.engine.foxy.AppLogger
import com.uacspoofer.mobile.engine.tor.TorExec
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import org.json.JSONObject

class ArmanBinaryMissingException : IllegalStateException(NativeBins.missingMessage("libarman.so"))

class ArmanCoreStartException(
    val code: String,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Runs the unmodified Go core (`cmd/arman-vpn-core`, GPL-3.0) from `nativeLibraryDir/libarman.so`
 * as a child process bound strictly to 127.0.0.1.
 *
 * Lifecycle:
 * - Writes `config.json` in `<filesDir>/arman` with loopback-only `dashboard.listen` and
 *   `proxy.listen` ports before launching.
 * - Starts `libarman.so -data-dir <filesDir>/arman -app`.
 *   Note: `cmd/arman-vpn-core/main.go` explicitly rejects combining `-plain` and `-app`
 *   ("-plain applies to the terminal; -app logs to the log file only"), so `-app` alone is used:
 *   it keeps the core headless, logs to `<dataDir>/logs`, and watches stdin for EOF.
 * - Keeps the stdin pipe open for the lifetime of the process and closes it on [stop] so the
 *   core shuts down cleanly.
 */
internal class ArmanCore(context: Context) {
    private val appContext = context.applicationContext
    val dataDir: File = File(appContext.filesDir, "arman").apply { mkdirs() }
    private val configFile = File(dataDir, "config.json")
    private val tokenFile = File(dataDir, "local-api.token")
    private val tail = ConcurrentLinkedDeque<String>()

    @Volatile private var process: Process? = null
    @Volatile private var stdinStream: OutputStream? = null
    @Volatile private var pumpThread: Thread? = null
    @Volatile private var appErrorLine: String? = null

    @Volatile var dashboardPort: Int = 0
        private set

    @Volatile var socksPort: Int = 0
        private set

    fun binary(): File? = NativeBins.find(appContext, BINARY)

    fun isRunning(): Boolean = runCatching { process?.isAlive == true }.getOrDefault(false)

    fun dashboardBaseUrl(): String {
        val port = dashboardPort
        check(port in 1024..65535) { "Arman dashboard port is not active" }
        return "http://$LOOPBACK:$port"
    }

    fun readLocalToken(): String =
        runCatching { tokenFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }.getOrDefault("")

    fun lastLines(): String = tail.joinToString("\n")

    /**
     * Blocking; call from Dispatchers.IO.
     * Selects loopback ports on 127.0.0.1, writes `config.json`, starts `libarman.so`,
     * and waits until `local-api.token` exists and `GET /api/status` answers 200.
     */
    @Synchronized
    fun start(
        socksPort: Int = 0,
        dashboardPort: Int = 0,
        readyTimeoutMs: Long = DEFAULT_READY_TIMEOUT_MS,
    ): ArmanApi {
        stopLocked()
        val bin = binary() ?: throw ArmanBinaryMissingException()

        val chosenDashboardPort = if (dashboardPort in 1024..65535) {
            dashboardPort
        } else {
            findFreeLoopbackPort()
        }
        val chosenSocksPort = when (socksPort) {
            0 -> findFreeLoopbackPort(exclude = chosenDashboardPort)
            in 1024..65535 -> {
                require(socksPort != chosenDashboardPort) {
                    "SOCKS port $socksPort collides with dashboard port"
                }
                socksPort
            }
            else -> throw IllegalArgumentException("SOCKS port must be 0 or in 1024..65535, got $socksPort")
        }

        writeLoopbackConfig(chosenDashboardPort, chosenSocksPort)
        tail.clear()
        appErrorLine = null

        val args = listOf("-data-dir", dataDir.absolutePath, "-app")
        val attempts = listOfNotNull(
            TorExec.argv(bin, args),
            TorExec.detectLinker()?.let { TorExec.argv(bin, args, linker = it) },
        ).distinct()

        var started: Process? = null
        var lastError: Throwable? = null
        for (argv in attempts) {
            val result = runCatching {
                ProcessBuilder(argv)
                    .directory(dataDir)
                    .redirectErrorStream(true)
                    .also { pb ->
                        pb.environment()["HOME"] = dataDir.absolutePath
                        pb.environment()["TMPDIR"] = appContext.cacheDir.absolutePath
                    }
                    .startTracked("arman", appContext)
            }
            if (result.isSuccess) {
                started = result.getOrThrow()
                break
            }
            lastError = result.exceptionOrNull()
        }
        val proc = started ?: throw ArmanCoreStartException(
            code = "exec_failed",
            message = "Could not start Arman core",
            cause = lastError,
        )

        process = proc
        // Keep stdin open for the lifetime of the child; closing it signals clean shutdown.
        stdinStream = proc.outputStream
        this.dashboardPort = chosenDashboardPort
        this.socksPort = chosenSocksPort

        pumpThread = Thread({
            runCatching {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { rawLine ->
                        if (rawLine.startsWith(APP_ERROR_PREFIX) && appErrorLine == null) {
                            appErrorLine = sanitize(rawLine)
                        }
                        tail.addLast(sanitize(rawLine).take(300))
                        while (tail.size > MAX_TAIL_LINES) tail.pollFirst()
                    }
                }
            }
        }, "arman-core-log").apply {
            isDaemon = true
            start()
        }

        val api = ArmanApi(
            baseUrl = "http://$LOOPBACK:$chosenDashboardPort",
            tokenProvider = { readLocalToken() },
        )

        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readyTimeoutMs)
        while (System.nanoTime() < deadline) {
            if (!proc.isAlive) {
                val exitCode = runCatching { proc.exitValue() }.getOrDefault(-1)
                val parsed = parseAppError(appErrorLine)
                val detail = parsed?.second ?: lastLines().takeLast(300).ifBlank { "exit code $exitCode" }
                val code = parsed?.first ?: "exit_$exitCode"
                stopLocked()
                throw ArmanCoreStartException(code, "Arman core exited ($code): $detail")
            }
            val token = readLocalToken()
            if (token.isNotEmpty() && portOpen(chosenDashboardPort)) {
                val ready = runCatching {
                    api.status()
                    true
                }.getOrDefault(false)
                if (ready) {
                    AppLogger.i(
                        TAG,
                        "core ready: dashboard=$LOOPBACK:$chosenDashboardPort socks=$LOOPBACK:$chosenSocksPort",
                    )
                    return api
                }
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }

        val reason = parseAppError(appErrorLine)?.second ?: lastLines().takeLast(200)
        stopLocked()
        throw ArmanCoreStartException(
            code = "ready_timeout",
            message = "Arman core did not become ready on $LOOPBACK:$chosenDashboardPort" +
                if (reason.isNotBlank()) ": $reason" else "",
        )
    }

    @Synchronized
    fun stop() = stopLocked()

    private fun stopLocked() {
        val proc = process ?: return
        process = null
        dashboardPort = 0
        socksPort = 0

        // Closing stdin ends the -app process cleanly per cmd/arman-vpn-core/main.go.
        runCatching { stdinStream?.close() }
        stdinStream = null

        val exitedOnEof = runCatching { proc.waitFor(2_000, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!exitedOnEof) {
            runCatching { proc.destroy() }
            val exitedOnTerm = runCatching { proc.waitFor(1_500, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!exitedOnTerm) {
                runCatching { proc.destroyForcibly() }
            }
        }
        runCatching { proc.inputStream.close() }
        pumpThread?.interrupt()
        pumpThread = null
    }

    private fun writeLoopbackConfig(dashboardPort: Int, socksPort: Int) {
        val root = runCatching {
            if (configFile.isFile) JSONObject(configFile.readText()) else JSONObject()
        }.getOrElse { JSONObject() }

        // TODO: confirm exact config.json keys in upstream internal/config if more defaults are needed;
        // dashboard.enabled, dashboard.listen, and proxy.listen are documented in DASHBOARD.md/OPERATOR.md.
        val dashboard = root.optJSONObject("dashboard") ?: JSONObject()
        dashboard.put("enabled", true)
        dashboard.put("listen", "$LOOPBACK:$dashboardPort")
        root.put("dashboard", dashboard)

        val proxy = root.optJSONObject("proxy") ?: JSONObject()
        proxy.put("listen", "$LOOPBACK:$socksPort")
        root.put("proxy", proxy)

        writePrivate(configFile, root.toString(2))
    }

    private fun writePrivate(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun findFreeLoopbackPort(exclude: Int = -1): Int {
        repeat(10) {
            val port = ServerSocket(0, 1, InetAddress.getByName(LOOPBACK)).use { it.localPort }
            if (port != exclude && port in 1024..65535) return port
        }
        throw IllegalStateException("Could not allocate a free loopback port on $LOOPBACK")
    }

    private fun portOpen(port: Int): Boolean = runCatching {
        Socket(Proxy.NO_PROXY).use {
            it.connect(InetSocketAddress(LOOPBACK, port), 150)
            true
        }
    }.getOrDefault(false)

    private fun parseAppError(line: String?): Pair<String, String>? {
        val raw = line?.removePrefix(APP_ERROR_PREFIX)?.trim() ?: return null
        if (raw.isEmpty()) return null
        val space = raw.indexOf(' ')
        return if (space <= 0) raw to "" else raw.substring(0, space) to raw.substring(space + 1).trim()
    }

    private fun sanitize(line: String): String = line
        .replace(Regex("Bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer ***")
        .replace(Regex("(secret=)[^&\\s]+"), "$1***")

    companion object {
        private const val TAG = "ArmanCore"
        const val BINARY = "libarman.so"
        const val LOOPBACK = "127.0.0.1"
        private const val APP_ERROR_PREFIX = "app-error: "
        private const val DEFAULT_READY_TIMEOUT_MS = 10_000L
        private const val POLL_INTERVAL_MS = 100L
        private const val MAX_TAIL_LINES = 60
    }
}

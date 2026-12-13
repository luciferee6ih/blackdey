package com.uacspoofer.mobile.engine.chain.legs

import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import com.uacspoofer.mobile.engine.snowflake.SnowflakeTorrc
import com.uacspoofer.mobile.engine.tor.TorDaemon
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Tor Snowflake (engine 14): the app's tor with the official Snowflake client (libsnowflake.so,
 * built from core/snowflake) as its pluggable transport. Each attempt is one set of bridge lines
 * ([SnowflakeTorrc.plans]); tor serves SOCKS5 on the port it is given once it has bootstrapped.
 * Bootstrap steps and the transport's own failures come to the live log.
 */
internal class SnowflakeInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "Tor Snowflake"
    private var core: CoreProcess? = null
    @Volatile private var percent = 0
    @Volatile private var lastWarn = ""
    private val plans by lazy {
        SnowflakeTorrc.plans(CoreInputStore.get(context).of(EngineMode.SNOWFLAKE).field(FIELD_BRIDGES))
    }

    override fun attempts(): List<InnerAttempt> = plans.map { InnerAttempt(it.key, it.label) }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        val plan = plans.firstOrNull { it.key == attempt.key } ?: error("unknown snowflake attempt")
        val tor = TorDaemon(context).locateTorBinary() ?: error("Tor core missing")
        val dir = CoreProcess.workDir(context, "snowflake")
        val data = File(dir, "tor").apply { mkdirs() }
        val ptLog = File(dir, "snowflake.log").apply { delete() }
        // tor exec's the plugin by path when it is a bundled or add-on binary. A downloaded in-app
        // Snowflake cannot be exec'd: it runs in an engine host as a managed transport and tor
        // reaches it over SOCKS5.
        val plugin = NativeBins.findExecutable(context, PT)
        val ptSocks = if (plugin == null) {
            if (NativeBins.downloaded(context, PT) == null) error(NativeBins.missingMessage(PT))
            startHostedTransport(dir, ptLog)
        } else null
        val rc = File(dir, "torrc").apply {
            // Manual firewall (Snowflake card): the broker front domain on every bridge line.
            val bridges = EngineFirewallRuntime.applied(context, FirewallEngine.SNOWFLAKE, log)?.sni
                ?.let { front -> plan.bridges.map { ManualFirewallInject.snowflakeLine(it, front) } } ?: plan.bridges
            writeText(SnowflakeTorrc.render(data.absolutePath, port, listOfNotNull(plugin?.absolutePath), bridges, ptLog.absolutePath, ptSocks))
        }
        percent = 0
        lastWarn = ""
        log("Snowflake: ${plan.bridges.size} bridge line(s), broker by domain fronting, WebRTC volunteer proxies")
        val p = CoreProcess.start(context, "libtor.so", "snowflake-tor", listOf("-f", rc.absolutePath), executable = tor) { line ->
            SnowflakeTorrc.bootstrapPercent(line)?.let { pct ->
                if (pct > percent) {
                    percent = pct
                    log("Snowflake: bootstrapped $pct%" + line.substringAfter("%", "").take(80))
                }
            }
            if (line.contains("[warn]") || line.contains("[err]")) {
                lastWarn = line.substringAfter("] ").take(160)
                log("Snowflake: tor ${lastWarn}")
            }
        }
        core = p
        val deadline = SystemClock.elapsedRealtime() + BOOTSTRAP_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (!p.isAlive) break
            if (percent >= 100) return@withContext port
            delay(250)
        }
        val ptTail = runCatching { ptLog.readLines().takeLast(2).joinToString(" | ") }.getOrDefault("").take(160)
        p.stop()
        core = null
        stopTransport()
        error(
            "Snowflake stopped at $percent%" +
                lastWarn.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty() +
                ptTail.takeIf { it.isNotBlank() }?.let { " [client: $it]" }.orEmpty(),
        )
    }

    override fun isAlive(): Boolean = core?.isAlive == true && (transport == null || transport?.isAlive == true)

    override suspend fun stop() = withContext(Dispatchers.IO) {
        core?.stop()
        core = null
        stopTransport()
    }

    @Volatile private var transport: CoreProcess? = null

    private fun stopTransport() {
        transport?.stop()
        transport = null
    }

    /**
     * Starts the downloaded Snowflake client as a Tor managed transport (pt-spec: TOR_PT_*
     * environment, "CMETHOD snowflake socks5 <addr>" on stdout) and returns the SOCKS5 address it
     * listens on.
     */
    private suspend fun startHostedTransport(dir: File, ptLog: File): String {
        stopTransport()
        val state = File(dir, "pt-state").apply { mkdirs() }
        var address: String? = null
        var failure: String? = null
        val t = CoreProcess.start(
            context, PT, "snowflake-pt", listOf("-log", ptLog.absolutePath),
            env = mapOf(
                "TOR_PT_MANAGED_TRANSPORT_VER" to "1",
                "TOR_PT_CLIENT_TRANSPORTS" to "snowflake",
                "TOR_PT_STATE_LOCATION" to state.absolutePath,
            ),
        ) { line ->
            SnowflakeTorrc.cmethodAddress(line)?.let { address = it }
            if (line.startsWith("CMETHOD-ERROR") || line.startsWith("ENV-ERROR") || line.startsWith("VERSION-ERROR")) failure = line.take(160)
        }
        transport = t
        val deadline = SystemClock.elapsedRealtime() + PT_READY_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            address?.let {
                log("Snowflake: in-app client ready on $it")
                return it
            }
            if (failure != null || !t.isAlive) break
            delay(100)
        }
        val why = failure ?: if (t.isAlive) "no CMETHOD in ${PT_READY_MS / 1000}s" else "exited (${t.lastLines()})"
        stopTransport()
        error("Snowflake client did not start: $why")
    }

    companion object {
        const val PT = "libsnowflake.so"
        /** Setting: the user's own snowflake bridge lines (from bridges.torproject.org); optional. */
        const val FIELD_BRIDGES = "bridges"
        /** Broker round trip, WebRTC to a volunteer and a full tor bootstrap through it. */
        const val BOOTSTRAP_MS = 150_000L
        /** The in-app Snowflake client announcing its SOCKS5 port. */
        const val PT_READY_MS = 15_000L
    }
}

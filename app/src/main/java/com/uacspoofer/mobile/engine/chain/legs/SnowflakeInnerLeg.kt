package com.uacspoofer.mobile.engine.chain.legs

import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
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
        val plugin = CoreProcess.binary(context, PT) ?: error(NativeBins.missingMessage(PT))
        val dir = CoreProcess.workDir(context, "snowflake")
        val data = File(dir, "tor").apply { mkdirs() }
        val ptLog = File(dir, "snowflake.log").apply { delete() }
        val rc = File(dir, "torrc").apply {
            writeText(SnowflakeTorrc.render(data.absolutePath, port, listOf(plugin.absolutePath), plan.bridges, ptLog.absolutePath))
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
        error(
            "Snowflake stopped at $percent%" +
                lastWarn.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty() +
                ptTail.takeIf { it.isNotBlank() }?.let { " [client: $it]" }.orEmpty(),
        )
    }

    override fun isAlive(): Boolean = core?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) {
        core?.stop()
        core = null
    }

    companion object {
        const val PT = "libsnowflake.so"
        /** Setting: the user's own snowflake bridge lines (from bridges.torproject.org); optional. */
        const val FIELD_BRIDGES = "bridges"
        /** Broker round trip, WebRTC to a volunteer and a full tor bootstrap through it. */
        const val BOOTSTRAP_MS = 150_000L
    }
}

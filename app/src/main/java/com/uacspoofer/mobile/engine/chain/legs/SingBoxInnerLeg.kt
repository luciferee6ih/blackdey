package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.singbox.SingBoxRunConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One outbound a sing-box based engine may try, under a stable key. */
internal data class SingBoxCandidate(val key: String, val label: String, val found: SingBoxRunConfig.Found)

/**
 * A sing-box based core (lantern-box, or the bundled sing-box) running one proxy outbound behind
 * a loopback SOCKS5 ([SingBoxRunConfig]). Each attempt is one outbound; the run config holds its
 * credentials, so it is written owner-only and deleted when the core stops.
 */
internal class SingBoxInnerLeg(
    private val context: Context,
    override val name: String,
    private val libName: String,
    private val candidates: () -> List<SingBoxCandidate>,
    private val argv: (configPath: String) -> List<String>,
    private val log: (String) -> Unit,
    /** Tag of the loopback SOCKS inbound; null = untagged (see [SingBoxRunConfig.build]). */
    private val inboundTag: String? = "socks-in",
    /** Manual firewall card whose SNI / address applies to each outbound; null for none. */
    private val firewall: FirewallEngine? = null,
) : InnerLeg {
    private var core: CoreProcess? = null
    private var configFile: File? = null
    private val list by lazy { candidates() }

    override fun attempts(): List<InnerAttempt> = list.map { InnerAttempt(it.key, it.label) }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        val c = list.firstOrNull { it.key == attempt.key } ?: error("unknown $name attempt")
        val dir = CoreProcess.workDir(context, name.lowercase().filter { it.isLetterOrDigit() })
        val file = File(dir, "run.json").apply {
            val found = if (firewall == null) c.found
                else c.found.copy(outbound = EngineFirewallRuntime.singBoxOutbound(context, firewall, c.found.outbound, log))
            writeText(SingBoxRunConfig.build(port, found, inboundTag = inboundTag))
            setReadable(false, false)
            setReadable(true, true)
        }
        configFile = file
        log("$name: ${c.found.type} ${c.found.server.ifBlank { c.found.tag }}")
        val p = CoreProcess.start(context, libName, name, argv(file.absolutePath)) { line ->
            if (line.contains("ERROR", ignoreCase = false) || line.contains("FATAL") || line.contains("panic:")) log("$name core: ${line.take(200)}")
        }
        core = p
        val t0 = android.os.SystemClock.elapsedRealtime()
        try {
            p.awaitSocks(port, READY_MS)
        } catch (error: Throwable) {
            log("$name: ${attempt.label} did not start: ${error.message?.take(240)}")
            cleanup()
            throw error
        }
        log("$name: SOCKS up on 127.0.0.1:$port in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        port
    }

    override fun isAlive(): Boolean = core?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) { cleanup() }

    private fun cleanup() {
        core?.stop()
        core = null
        configFile?.delete()
        configFile = null
    }

    private companion object {
        const val READY_MS = 20_000L
    }
}

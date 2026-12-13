package com.uacspoofer.mobile.engine.v2

import android.content.Context
import com.uacspoofer.mobile.engine.chain.legs.CoreProcess
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import com.uacspoofer.mobile.engine.foxy.FoxyIranRules
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Starts the processes of one [V2Plan]: mihomo and juicity-client first (each node on its own
 * loopback SOCKS5), then sing-box with the entry port. Configs hold credentials: written
 * owner-only into the core's private work dir and deleted when the run stops. Every core is a
 * tracked child process with the app's Go runtime limits (CoreProcess / GoRuntimeEnv).
 */
internal class V2Runner(
    private val context: Context,
    /** Work-dir prefix, so a latency test and a connection never share files. */
    private val prefix: String,
    private val log: (String) -> Unit,
) {
    private val cores = ArrayList<CoreProcess>()
    private val files = ArrayList<File>()

    val isAlive: Boolean get() = cores.isNotEmpty() && cores.all { it.isAlive }

    /** Builds and starts [nodes]; returns the plan. [entryPort] null for a test run with [testPorts]. */
    suspend fun start(
        nodes: List<V2Node>,
        settings: V2Settings,
        caps: V2Caps,
        entryPort: Int?,
        group: Boolean,
        testPorts: Map<String, Int> = emptyMap(),
    ): V2Plan = withContext(Dispatchers.IO) {
        val ruleSet = if (settings.iranDirect) FoxyIranRules.build(context) else null
        // Manual firewall (V2 card): SNI / fixed address on every config of this run.
        val firewall = EngineFirewallRuntime.applied(context, FirewallEngine.V2, log)
        val runNodes = if (firewall == null) nodes else nodes.map { ManualFirewallInject.v2Node(it, firewall) }
        val plan = V2Config.build(
            runNodes, settings, caps, entryPort, group,
            freePort = { WgProbe.freePort() }, testPorts = testPorts, iranRuleSet = ruleSet,
        )
        try {
            val waits = ArrayList<Pair<CoreProcess, Int>>()
            plan.meta?.let { cfg ->
                val dir = CoreProcess.workDir(context, "${prefix}meta")
                val f = secret(File(dir, "config.yaml"), cfg)
                val meta = CoreProcess.start(context, V2Core.META.lib, "${prefix}meta", listOf("-d", dir.absolutePath, "-f", f.absolutePath)) { line ->
                    if (line.contains("level=error") || line.contains("level=fatal") || line.contains("ERRO")) log("mihomo: ${line.take(180)}")
                }
                cores += meta
                val juicityPorts = plan.juicity.map { it.first }.toSet()
                plan.helperPorts.filter { it !in juicityPorts }.forEach { waits += meta to it }
            }
            plan.juicity.forEachIndexed { i, (port, cfg) ->
                val name = "${prefix}juicity$i"
                val f = secret(File(CoreProcess.workDir(context, name), "config.json"), cfg)
                val jc = CoreProcess.start(context, V2Core.JUICITY.lib, name, listOf("run", "-c", f.absolutePath)) { line ->
                    if (line.contains("ERR") || line.contains("FTL")) log("juicity: ${line.take(180)}")
                }
                cores += jc
                waits += jc to port
            }
            // Helpers first: sing-box's socks outbounds point at them.
            waits.forEach { (core, port) -> core.awaitSocks(port, HELPER_READY_MS) }
            val boxDir = CoreProcess.workDir(context, "${prefix}box")
            val boxFile = secret(File(boxDir, "run.json"), plan.box)
            val box = CoreProcess.start(context, V2Core.BOX.lib, "${prefix}box", listOf("run", "-c", boxFile.absolutePath, "-D", boxDir.absolutePath, "--disable-color")) { line ->
                if (line.contains("ERROR") || line.contains("FATAL")) log("sing-box: ${line.take(200)}")
            }
            cores += box
            val first = entryPort ?: testPorts.values.firstOrNull()
            if (first != null) box.awaitSocks(first, BOX_READY_MS)
            if (plan.skipped.isNotEmpty()) log("V2: ${plan.skipped.size} config(s) skipped: no installed core runs them")
            plan
        } catch (error: Throwable) {
            stop()
            throw error
        }
    }

    fun lastLines(): String = cores.lastOrNull()?.lastLines().orEmpty()

    fun stop() {
        cores.asReversed().forEach { runCatching { it.stop() } }
        cores.clear()
        files.forEach { runCatching { it.delete() } }
        files.clear()
    }

    private fun secret(file: File, text: String): File {
        file.parentFile?.mkdirs()
        file.writeText(text)
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        files += file
        return file
    }

    private companion object {
        const val HELPER_READY_MS = 15_000L
        const val BOX_READY_MS = 20_000L
    }
}

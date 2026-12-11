package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.v2.V2Engine
import com.uacspoofer.mobile.engine.v2.V2Runner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The V2 engine (the user's own configs on sing-box, with mihomo / juicity-client for the
 * protocols sing-box lacks): one attempt is either the auto-select group of every config or one
 * config; [V2Runner] brings the cores up behind the loopback SOCKS5 on [start]'s port.
 */
internal class V2InnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "V2"
    private var runner: V2Runner? = null
    private val list by lazy { V2Engine.attempts(context) }

    override fun attempts(): List<InnerAttempt> = list

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        val nodes = V2Engine.nodesFor(context, attempt.key)
        require(nodes.isNotEmpty()) { "V2: config not found" }
        val group = attempt.key == V2Engine.AUTO_KEY
        log(if (group) "V2: auto-select over ${nodes.size} configs" else "V2: ${nodes.first().label}")
        val r = V2Runner(context, "v2", log)
        runner = r
        val plan = r.start(nodes, V2Engine.settings(context), V2Engine.caps(context), entryPort = port, group = group)
        if (plan.meta != null || plan.juicity.isNotEmpty()) {
            log("V2: helper cores up (${listOfNotNull("mihomo".takeIf { plan.meta != null }, "juicity×${plan.juicity.size}".takeIf { plan.juicity.isNotEmpty() }).joinToString()})")
        }
        port
    }

    override fun isAlive(): Boolean = runner?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) {
        runner?.stop()
        runner = null
    }
}

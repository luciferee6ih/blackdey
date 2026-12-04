package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.lantern.UnboundedSettings
import com.uacspoofer.mobile.vpn.LivePing
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Lantern Unbounded (engine 16): the unbounded consumer (libunbounded.so, built from
 * core/unbounded) with the signaling and egress addresses the user set. Its SOCKS5 opens before a
 * volunteer peer is found, so the leg waits for the first answered request before handing over.
 */
internal class UnboundedInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "Lantern Unbounded"
    private var core: CoreProcess? = null
    private val inputs by lazy { CoreInputStore.get(context).of(EngineMode.UNBOUNDED) }
    private val freddie get() = inputs.field(UnboundedSettings.FIELD_FREDDIE)
    private val egress get() = inputs.field(UnboundedSettings.FIELD_EGRESS)

    override fun attempts(): List<InnerAttempt> {
        if (UnboundedSettings.problem(freddie, egress) != null) return emptyList()
        return listOf(InnerAttempt(UnboundedSettings.key(freddie, egress), "volunteer peers via ${freddie.substringAfter("://").substringBefore('/')}"))
    }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        UnboundedSettings.problem(freddie, egress)?.let { error(it) }
        log("Unbounded: signaling ${freddie.substringAfter("://").substringBefore('/')}, egress ${egress.substringAfter("://").substringBefore('/')}")
        val p = CoreProcess.start(
            context, LIB, "unbounded", emptyList(),
            env = mapOf("FREDDIE" to freddie, "EGRESS" to egress, "PORT" to port.toString()),
        ) { line ->
            val l = line.lowercase()
            if ("error" in l || "fail" in l) log("Unbounded: ${line.take(160)}")
            else if ("peer" in l && ("connected" in l || "consumer" in l)) log("Unbounded: ${line.take(120)}")
        }
        core = p
        p.awaitSocks(port, SOCKS_MS)
        log("Unbounded: SOCKS5 up; waiting for a volunteer peer")
        val deadline = SystemClock.elapsedRealtime() + PEER_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (!p.isAlive) break
            if (LivePing.measure("127.0.0.1", port, 8_000) != null) return@withContext port
            delay(1_000)
        }
        val last = p.lastLines()
        p.stop()
        core = null
        error("no volunteer peer carried a request" + if (last.isNotBlank()) " ($last)" else "")
    }

    override fun isAlive(): Boolean = core?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) {
        core?.stop()
        core = null
    }

    companion object {
        const val LIB = "libunbounded.so"
        const val SOCKS_MS = 15_000L
        const val PEER_MS = 90_000L
    }
}

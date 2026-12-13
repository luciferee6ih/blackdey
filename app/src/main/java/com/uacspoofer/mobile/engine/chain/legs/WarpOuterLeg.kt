package com.uacspoofer.mobile.engine.chain.legs

import android.net.VpnService
import android.os.SystemClock
import com.uacspoofer.mobile.engine.chain.OuterLeg
import com.uacspoofer.mobile.engine.chain.Socks5Greeting
import com.uacspoofer.mobile.engine.pow.AetherNative
import com.uacspoofer.mobile.engine.pow.MasqueOverrideRuntime
import com.uacspoofer.mobile.engine.pow.PowCoreConfig
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * WARP outer leg: the aether core WARP UAC runs (MASQUE over HTTP/2 by default, then the other
 * transports the user's WARP settings allow), listening as a loopback SOCKS5 on the chain's port
 * instead of WARP UAC's fixed one. Uses WARP UAC's saved identity, endpoint cache and settings,
 * so a phone where WARP UAC connects gets the same WARP here. The aether core is one per
 * process: never run while WARP UAC is running (engines are exclusive).
 */
internal class WarpOuterLeg(
    private val service: VpnService,
    private val log: (String) -> Unit,
) : OuterLeg {
    override val name = "WARP"
    private val app = service.applicationContext
    @Volatile private var thread: Thread? = null
    @Volatile private var stopping = false

    override suspend fun start(port: Int) = withContext(Dispatchers.IO) {
        check(AetherNative.available) { AetherNative.unavailableReason }
        stopping = false
        AetherNative.attach(service)
        val settings = PowEngineStore.get(app).snapshot().validated()
        val mci = PowCoreConfig.usesMciFirewall(app, settings)
        val protocols = PowCoreConfig.outerPlan(settings, mci).protocols.take(MAX_TRANSPORTS)
        // The user's own MASQUE address (WARP UAC settings) goes first; the normal search follows.
        val customPeer = if ("masque" in protocols) MasqueOverrideRuntime.customPeer(settings) else null
        val attempts = buildList<Pair<String, String?>> {
            if (customPeer != null) add("masque" to customPeer)
            protocols.forEach { add(it to null) }
        }
        var last = "no WARP transport allowed by the WARP settings"
        for ((protocol, forcedPeer) in attempts) {
            coroutineContext.ensureActive()
            val label = PowCoreConfig.outerLabel(protocol)
            val budget = if (forcedPeer != null) {
                CUSTOM_PEER_BUDGET_MS
            } else {
                PowCoreConfig.outerBudgetMs(protocol, scanMode = settings.scanMode).coerceAtMost(MAX_BUDGET_MS)
            }
            log("$label: preparing (up to ${budget / 1000}s)" + if (forcedPeer != null) ", custom address" else "")
            val config = JSONObject(PowCoreConfig.chainOuterJson(app, protocol, settings, mci = mci))
                .put("listen", "127.0.0.1:$port")
                .apply { if (forcedPeer != null) put("forced_peer", forcedPeer) }
                .toString()
            try {
                AetherNative.prepareCancellable(config)
            } catch (cancelled: CancellationException) {
                stopAether()
                throw cancelled
            } catch (error: Throwable) {
                last = "$label could not be prepared: ${AetherNative.lastError().ifBlank { error.message.orEmpty() }}"
                log(last)
                stopAether()
                continue
            }
            // stopAether() of the previous attempt set it; this attempt's exit must be logged again.
            stopping = false
            val t = Thread({
                val result = runCatching { AetherNative.startProxy(config) }.getOrDefault(-1)
                if (result != 0 && !stopping) log("$label ended: ${AetherNative.lastError().ifBlank { "exit $result" }}")
            }, "chain-warp-$protocol").apply { isDaemon = true }
            thread = t
            t.start()
            if (awaitReady(port, budget)) {
                log("$label is carrying hop 1")
                return@withContext
            }
            last = "$label did not come up in ${budget / 1000}s"
            log(last)
            stopAether()
        }
        error(last)
    }

    private suspend fun awaitReady(port: Int, budgetMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        val started = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (SystemClock.elapsedRealtime() - started > START_GRACE_MS && !AetherNative.isRunning()) return false
            if (AetherNative.isReady() && Socks5Greeting.greets(port, 1_000)) return true
            delay(300)
        }
        return false
    }

    override fun isAlive(): Boolean = AetherNative.isRunning()

    override suspend fun stop() = withContext(Dispatchers.IO) {
        stopAether()
        runCatching { AetherNative.detach() }
        Unit
    }

    private suspend fun stopAether() {
        stopping = true
        runCatching { AetherNative.abortPrepare() }
        runCatching { AetherNative.stop() }
        val t = thread
        val deadline = SystemClock.elapsedRealtime() + STOP_GRACE_MS
        while ((AetherNative.isRunning() || t?.isAlive == true) && SystemClock.elapsedRealtime() < deadline) {
            // The thread may not have entered the core when the first stop went out; repeat it.
            runCatching { AetherNative.stop() }
            delay(200)
        }
        thread = null
    }

    private companion object {
        /** MASQUE first; at most one fallback transport so a dead network fails in reasonable time. */
        const val MAX_TRANSPORTS = 2
        const val MAX_BUDGET_MS = 60_000L
        const val CUSTOM_PEER_BUDGET_MS = 20_000L
        const val START_GRACE_MS = 4_000L
        const val STOP_GRACE_MS = 4_000L
    }
}

package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings
import com.uacspoofer.mobile.vpn.LivePing
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * URnetwork (engine 25, alone; engine 26 over DIRECT UAC): URnetwork's SOCKS5 proxy
 * (liburnetwork.so, core/urnetwork) signed in with the user's own account. Its SOCKS5 can open
 * before a provider is found, so the leg waits for the first answered request before handing over.
 * Over DIRECT, the core's API and platform connections take DIRECT UAC's SOCKS5 ([upstreamPort]).
 */
internal class UrnetworkInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "URnetwork"
    private var core: CoreProcess? = null
    private val inputs by lazy { CoreInputStore.get(context).of(EngineMode.URNETWORK) }
    private val user get() = inputs.field(UrnetworkSettings.FIELD_USER)
    private val password get() = inputs.field(UrnetworkSettings.FIELD_PASSWORD)
    private val authCode get() = inputs.field(UrnetworkSettings.FIELD_AUTH_CODE)
    private val jwt get() = inputs.field(UrnetworkSettings.FIELD_JWT)
    private val country get() = inputs.field(UrnetworkSettings.FIELD_COUNTRY)

    override fun attempts(): List<InnerAttempt> {
        if (UrnetworkSettings.problem(user, password, authCode, jwt) != null) return emptyList()
        val where = country.ifBlank { "best provider" }
        return listOf(InnerAttempt(UrnetworkSettings.key(user, authCode, jwt, country), "URnetwork · $where"))
    }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        UrnetworkSettings.problem(user, password, authCode, jwt)?.let { error(it) }
        log("URnetwork: signing in" + if (upstreamPort > 0) " over DIRECT UAC (SOCKS5 $upstreamPort)" else "")
        val p = CoreProcess.start(
            context, UrnetworkSettings.LIB, "urnetwork", UrnetworkSettings.args(port, country),
            env = UrnetworkSettings.env(user, password, authCode, jwt, upstreamPort),
        ) { line ->
            val l = line.lowercase()
            if ("error" in l || "fail" in l || "denied" in l || "unauthorized" in l) log("URnetwork: ${line.take(160)}")
        }
        core = p
        p.awaitSocks(port, SOCKS_MS)
        log("URnetwork: SOCKS5 up; waiting for a provider")
        val deadline = SystemClock.elapsedRealtime() + PROVIDER_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (!p.isAlive) break
            if (LivePing.measure("127.0.0.1", port, 10_000) != null) return@withContext port
            delay(1_500)
        }
        val last = p.lastLines()
        p.stop()
        core = null
        error("no URnetwork provider carried a request" + if (last.isNotBlank()) " ($last)" else "")
    }

    override fun isAlive(): Boolean = core?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) {
        core?.stop()
        core = null
    }

    companion object {
        const val SOCKS_MS = 30_000L
        /** Sign-in plus finding a provider; slow from Iran, slower over DIRECT. */
        const val PROVIDER_MS = 120_000L
    }
}

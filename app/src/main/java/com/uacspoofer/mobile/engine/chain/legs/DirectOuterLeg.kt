package com.uacspoofer.mobile.engine.chain.legs

import com.uacspoofer.mobile.runtime.startTracked
import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.chain.OuterLeg
import com.uacspoofer.mobile.engine.chain.Socks5Greeting
import com.uacspoofer.mobile.engine.direct.DirectEngineStore
import com.uacspoofer.mobile.engine.direct.DirectXrayConfig
import com.uacspoofer.mobile.mci.DomesticDirect
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * DIRECT UAC outer leg: DIRECT UAC's own Xray config (ClientHello fragmenting / adaptive masks,
 * its DoH resolvers, its settings) with only the loopback SOCKS5 inbound, run as the libxray.so
 * process the way DIRECT UAC runs in proxy mode. The app is outside its own VPN, so the
 * process's sockets leave on the phone's network. Not ported from DIRECT UAC: the byedpi helper
 * masks and «WireGuard over Direct».
 */
internal class DirectOuterLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : OuterLeg {
    override val name = "DIRECT UAC"
    @Volatile private var process: Process? = null

    override suspend fun start(port: Int) = withContext(Dispatchers.IO) {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libxray.so")
        check(binary.isFile) { "Xray core missing" }
        DomesticDirect.ensure(context)
        val settings = DirectEngineStore.get(context).snapshot()
        val config = DirectXrayConfig.build(
            settings, "127.0.0.1", port, TUN_MTU_UNUSED, nativeTun = false,
            noiseAllowed = true, maskPorts = emptyMap(), wireGuardSocksPort = null,
        )
        val file = File(context.filesDir, "xray-chain-direct.json").apply { writeText(config) }
        log("fragmenting=${settings.fragmentEnabled} adaptive=${settings.adaptiveClientHello}")
        val p = ProcessBuilder(binary.absolutePath, "run", "-config", file.absolutePath)
            .directory(context.filesDir).redirectErrorStream(true).startTracked("xray-chain-direct", context)
        process = p
        val tail = ArrayDeque<String>()
        Thread({
            runCatching {
                p.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> synchronized(tail) { tail.addLast(line); if (tail.size > 6) tail.removeFirst() } }
                }
            }
        }, "chain-direct-log").apply { isDaemon = true }.start()
        val deadline = SystemClock.elapsedRealtime() + READY_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (!p.isAliveCompat()) break
            if (Socks5Greeting.greets(port, 500)) return@withContext
            delay(100)
        }
        val last = synchronized(tail) { tail.joinToString(" | ") }.take(200)
        stopProcess()
        error("Xray did not open 127.0.0.1:$port" + if (last.isNotBlank()) " ($last)" else "")
    }

    override fun isAlive(): Boolean = process?.isAliveCompat() == true

    override suspend fun stop() = withContext(Dispatchers.IO) { stopProcess() }

    private fun stopProcess() {
        val p = process ?: return
        process = null
        runCatching { p.destroy() }
        val deadline = SystemClock.elapsedRealtime() + 1_500L
        while (p.isAliveCompat() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(40)
        if (p.isAliveCompat() && android.os.Build.VERSION.SDK_INT >= 26) runCatching { p.destroyForcibly() }
    }

    private fun Process.isAliveCompat(): Boolean = try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private companion object {
        const val READY_MS = 6_000L
        /** No TUN inbound in this config; the MTU argument is not read. */
        const val TUN_MTU_UNUSED = 1_400
    }
}

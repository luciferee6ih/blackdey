package com.uacspoofer.mobile.engine.chain

import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import com.uacspoofer.mobile.engine.openvpn.OpenVpnExitCheck
import com.uacspoofer.mobile.engine.tor.TorDaemon
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.LivePing
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Live-log lines of a chain engine (the runner adds the engine's tag). */
internal object ChainAppLog : ChainLog {
    override fun info(message: String) = AppLogRepository.info(LogSource.SERVICE, message)
    override fun warn(message: String) = AppLogRepository.warning(LogSource.SERVICE, message)
    override fun ok(message: String) = AppLogRepository.success(LogSource.SERVICE, message)
}

/** The real checks: SOCKS5 greeting, one HTTPS request and the exit country, all over loopback. */
internal object ChainNetProbe : ChainProbe {
    override fun socksGreets(port: Int): Boolean = Socks5Greeting.greets(port)

    override suspend fun realRequestMs(port: Int): Long? = withContext(Dispatchers.IO) {
        LivePing.measure("127.0.0.1", port, PROBE_MS)
    }

    override suspend fun exit(port: Int): ChainExit? = withContext(Dispatchers.IO) {
        OpenVpnExitCheck.lookup(port)?.let { ChainExit(it.countryCode, it.via) }
    }

    private const val PROBE_MS = 10_000
}

/** Whether this build carries the cores a chain needs; the reason when it does not. */
internal object ChainAvailability {
    fun missing(context: Context, spec: ChainSpec): String? {
        val libs = context.applicationInfo.nativeLibraryDir
        val outer = when (spec.outer) {
            // A file check: loading the aether library here would load it for every caller.
            ChainOuter.WARP -> if (File(libs, "libaether.so").isFile) null else "WARP core missing"
            ChainOuter.DIRECT -> if (File(libs, "libxray.so").isFile) null else "Xray core missing"
            ChainOuter.NONE -> null
        }
        if (outer != null) return outer
        return when (spec.inner) {
            ChainInner.PSIPHON -> null // psiphontunnel aar, always packaged
            ChainInner.TOR -> {
                val daemon = TorDaemon(context)
                when {
                    daemon.locateTorBinary() == null -> "Tor core missing"
                    daemon.locateWebTunnelPlugin() == null -> "WebTunnel transport missing"
                    else -> null
                }
            }
            ChainInner.GEPH -> "Geph cannot dial through a local proxy"
            ChainInner.LANTERN -> addonMissing(context, "liblantern.so")
            ChainInner.UNBOUNDED -> addonMissing(context, "libunbounded.so")
            ChainInner.DONATED_QUIC -> addonMissing(context, "libfoxybox.so")
            ChainInner.DNSTT -> addonMissing(context, "libdnstt.so")
            ChainInner.URNETWORK -> addonMissing(context, com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.LIB)
            ChainInner.V2 -> addonMissing(context, com.uacspoofer.mobile.engine.v2.V2Core.BOX.lib)
            ChainInner.SNOWFLAKE -> when {
                TorDaemon(context).locateTorBinary() == null -> "Tor core missing"
                NativeBins.find(context, "libsnowflake.so") == null -> NativeBins.missingMessage("libsnowflake.so")
                else -> null
            }
        }
    }

    private fun addonMissing(context: Context, lib: String): String? =
        if (NativeBins.find(context, lib) != null) null else NativeBins.missingMessage(lib)

    fun available(context: Context, spec: ChainSpec): Boolean = missing(context, spec) == null

    /**
     * Whether a single-core engine has something to run: an engine that ships empty (the user
     * or the owner supplies its servers) is skipped by Auto until it has. Chains always have.
     */
    fun hasInputs(context: Context, spec: ChainSpec): Boolean {
        val inputs = CoreInputStore.get(context).of(spec.mode)
        return when (spec.inner) {
            ChainInner.LANTERN -> inputs.items.isNotEmpty()
            ChainInner.V2 -> com.uacspoofer.mobile.engine.v2.V2Engine.attempts(context).isNotEmpty()
            ChainInner.DNSTT -> com.uacspoofer.mobile.engine.dnstt.DnsttSettings.problem(
                inputs.field(com.uacspoofer.mobile.engine.dnstt.DnsttSettings.FIELD_DOMAIN),
                inputs.field(com.uacspoofer.mobile.engine.dnstt.DnsttSettings.FIELD_PUBKEY),
            ) == null
            ChainInner.DONATED_QUIC -> com.uacspoofer.mobile.engine.donated.DonatedQuicSource.candidates(context).isNotEmpty()
            ChainInner.UNBOUNDED -> com.uacspoofer.mobile.engine.lantern.UnboundedSettings.problem(
                inputs.field(com.uacspoofer.mobile.engine.lantern.UnboundedSettings.FIELD_FREDDIE),
                inputs.field(com.uacspoofer.mobile.engine.lantern.UnboundedSettings.FIELD_EGRESS),
            ) == null
            ChainInner.URNETWORK -> CoreInputStore.get(context).of(com.uacspoofer.mobile.engine.EngineMode.URNETWORK).let { u ->
                com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.problem(
                    u.field(com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_USER),
                    u.field(com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_PASSWORD),
                    u.field(com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_AUTH_CODE),
                    u.field(com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_JWT),
                ) == null
            }
            else -> true
        }
    }
}

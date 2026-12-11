package com.uacspoofer.mobile.simorgh

import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import com.uacspoofer.mobile.simorgh.servers.FastRow

/**
 * «مکان هوشمند»: the best place the ACTIVE engine can actually connect to, and the target that
 * connects that engine there. A Mozilla country is never offered while the engine is WARP, and
 * so on: each engine only picks from its own measured places.
 *
 *  - Xray: the fastest measured config.
 *  - Firefox VPN: the fastest measured Mozilla country.
 *  - Windscribe: the tunnel with the best real handshake ping (else the first one).
 *  - WARP / Psiphon / Tor / Direct: no per-country measurement exists before connecting, so the
 *    engine's own automatic choice (which already picks the fastest exit) is the smart place.
 *  - Auto engine: the fastest measured row of any engine, never an exit in the user's country.
 */
data class SmartPick(
    /** Flag to draw, "" for none. */
    val code: String,
    val title: String,
    /** Ping or engine name. */
    val detail: String?,
    val target: Target,
    /** False while nothing has been measured yet (tapping then starts a measurement). */
    val measured: Boolean = true,
)

/** A Windscribe/WireGuard tunnel as the smart pick needs it. */
data class WgCandidate(val id: String, val countryCode: String, val name: String, val pingMs: Long?)

object SmartLocation {
    fun pick(
        engine: EngineMode,
        autoEngine: Boolean,
        rows: List<FastRow>,
        wgTunnels: List<WgCandidate>,
        powExit: String,
        homeCode: String,
        countryLabel: (String) -> String,
    ): SmartPick? {
        val home = homeCode.uppercase()
        fun fastest(filter: (FastRow) -> Boolean) = rows.filter { it.pingMs != null && !it.unsupported && filter(it) }.minByOrNull { it.pingMs!! }
        fun rowPick(r: FastRow) = SmartPick(
            code = r.countryCode.takeIf { it.length == 2 }.orEmpty(),
            title = if (r.engine.isXray) r.title.ifBlank { countryLabel(r.countryCode) } else countryLabel(r.countryCode).ifEmpty { r.title },
            detail = "${r.pingMs} ms",
            target = Target(r.engine, if (r.engine.isXray) "" else r.countryCode, r.profileId),
        )
        if (autoEngine) {
            return fastest { !it.countryCode.equals(home, ignoreCase = true) || it.engine.isXray }?.let(::rowPick)
        }
        return when (engine) {
            EngineMode.XRAY_CF -> fastest { it.engine == EngineMode.XRAY_CF }?.let(::rowPick)
            EngineMode.FOXY_FIREFOX -> fastest { it.engine == EngineMode.FOXY_FIREFOX }?.let(::rowPick)
            EngineMode.WIREGUARD -> {
                val best = wgTunnels.filter { it.pingMs != null }.minByOrNull { it.pingMs!! }
                val t = best ?: wgTunnels.firstOrNull() ?: return null
                SmartPick(
                    code = t.countryCode.takeIf { it.length == 2 }.orEmpty(),
                    title = countryLabel(t.countryCode).ifEmpty { t.name },
                    detail = t.pingMs?.let { "$it ms" } ?: engineDisplayName(engine),
                    target = Target(EngineMode.WIREGUARD, t.countryCode, t.id),
                    measured = best != null,
                )
            }
            EngineMode.UAC_POW -> SmartPick(
                code = "",
                title = if (powExit == PowEngineSettings.EXIT_WARP) "WARP (Cloudflare)" else "خودکار (سریع‌ترین)",
                detail = engineDisplayName(engine, powExit),
                target = Target(EngineMode.UAC_POW, ""),
            )
            EngineMode.TOR_WEBTUNNEL -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.TOR_WEBTUNNEL, ""))
            EngineMode.GEPH -> fastest { it.engine == EngineMode.GEPH }?.let(::rowPick)
                ?: SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.GEPH, ""), measured = false)
            EngineMode.OPERA -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.OPERA, ""), measured = false)
            EngineMode.FLUXCORE -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.FLUXCORE, ""), measured = false)
            EngineMode.OPENRUNG -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.OPENRUNG, ""), measured = false)
            EngineMode.SSTP -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.SSTP, ""), measured = false)
            EngineMode.CLOUDFLARE -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.CLOUDFLARE, ""), measured = false)
            EngineMode.UAC_DIRECT -> SmartPick("", "مستقیم (بدون سرور)", engineDisplayName(engine), Target(EngineMode.UAC_DIRECT, ""))
            EngineMode.AMNEZIA -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.AMNEZIA, ""), measured = false)
            EngineMode.OUTLINE -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.OUTLINE, ""), measured = false)
            EngineMode.OPENVPN -> SmartPick("", "خودکار (سریع‌ترین)", engineDisplayName(engine), Target(EngineMode.OPENVPN, ""), measured = false)
            EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON, EngineMode.SNOWFLAKE, EngineMode.LANTERN, EngineMode.UNBOUNDED, EngineMode.DONATED_QUIC, EngineMode.DNSTT, EngineMode.V2, EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK ->
                SmartPick("", "خودکار (خروجی غیرایرانی)", engineDisplayName(engine), Target(engine, ""), measured = false)
        }
    }

    /**
     * WARP exits through Cloudflare's network next to the user, so the IP geolocates to the
     * user's own country. Name it as WARP instead of implying the user is unprotected at home.
     */
    fun isWarpHomeExit(engine: EngineMode, powExit: String, code: String, homeCode: String): Boolean =
        engine == EngineMode.UAC_POW && powExit == PowEngineSettings.EXIT_WARP &&
            (code.isEmpty() || homeCode.isEmpty() || code.equals(homeCode, ignoreCase = true))

    const val WARP_LABEL = "WARP (Cloudflare)"
}

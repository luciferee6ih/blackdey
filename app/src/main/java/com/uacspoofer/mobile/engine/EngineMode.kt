package com.uacspoofer.mobile.engine

import com.uacspoofer.mobile.core.ConnectionState

/**
 * Every engine has one real name, used everywhere: [label] on screen, in the exported log header
 * and in notifications; [id] in settings, backups and Auto's order; [logTag] in the live log.
 * [legacyIds] are ids an older build saved, read as this engine so the user's choice survives an
 * update; the store writes [id] back the next time it saves.
 */
enum class EngineMode(
    val id: String,
    val number: Int,
    val label: String,
    val logTag: String,
    val legacyIds: Set<String> = emptySet(),
) {
    /** Engine 1: Xray, the user's own configs and subscriptions. */
    XRAY_CF("xray_cf", 1, "Xray", "XRAY"),
    /** Engine 2: Tor over WebTunnel bridges. */
    TOR_WEBTUNNEL("tor_webtunnel", 2, "Tor", "TOR"),
    /** Engine 3: WARP UAC, WARP (aether core) with Psiphon over it, WARP only or Psiphon only. */
    UAC_POW("warp_uac", 3, "WARP UAC", "WARP UAC", setOf("uac_pow")),
    /** Engine 4: DIRECT UAC, serverless direct DPI bypass on the bundled Xray core. */
    UAC_DIRECT("direct_uac", 4, "DIRECT UAC", "DIRECT UAC", setOf("uac_direct", "act_hitch")),
    /** Engine 5: Firefox VPN with the user's own Firefox account (sing-box MASQUE). */
    FOXY_FIREFOX("foxy_firefox", 5, "Firefox VPN", "FOXY"),
    /** Engine 6: WireGuard on Xray's userspace outbound (Windscribe, Proton VPN, own configs). */
    WIREGUARD("wireguard", 6, "Windscribe", "WIREGUARD"),
    /** Engine 7: Geph (geph5-client), free anonymous account made in the app, or the user's own. */
    GEPH("geph", 7, "Geph", "GEPH"),
    /** Engine 8: Amnezia, a built-in pool plus the user's own AmneziaWG configs on the amneziawg-go core. */
    AMNEZIA("amnezia", 8, "Amnezia", "AMNEZIA"),
    /** Engine 9: Outline, a built-in pool plus the user's own Outline (Shadowsocks) access keys on the Outline SDK core. */
    OUTLINE("outline", 9, "Outline", "OUTLINE"),
    /** Engine 10: OpenVPN, the public VPN Gate servers plus the user's own .ovpn profiles on the OpenVPN core. */
    OPENVPN("openvpn", 10, "OpenVPN", "OPENVPN"),
    /** Engine 11: WARP (MASQUE) outer leg, Psiphon dials through it and picks the exit. */
    WARP_PSIPHON("warp_psiphon", 11, "WARP → Psiphon", "WARP>PSIPHON"),
    /** Engine 12: DIRECT UAC outer leg carries Tor's WebTunnel bridge connection. */
    DIRECT_TOR("direct_tor", 12, "DIRECT → Tor", "DIRECT>TOR"),
    /** Engine 13: DIRECT UAC outer leg carries Psiphon's dial. */
    DIRECT_PSIPHON("direct_psiphon", 13, "DIRECT → Psiphon", "DIRECT>PSIPHON"),
    /** Engine 14: Tor through Snowflake's WebRTC volunteer proxies (official Snowflake client). */
    SNOWFLAKE("tor_snowflake", 14, "Tor Snowflake", "SNOWFLAKE"),
    /** Engine 15: Lantern, lantern-box (sing-box with Lantern's protocols) running configs an operator gave the user. */
    LANTERN("lantern", 15, "Lantern", "LANTERN"),
    /** Engine 16: Lantern Unbounded consumer, WebRTC volunteer peers of a swarm whose signaling and egress the user set. */
    UNBOUNDED("lantern_unbounded", 16, "Lantern Unbounded", "UNBOUNDED"),
    /** Engine 17: Hysteria2 / TUIC, donated UDP/QUIC servers (user links and owner-approved sources only) on the bundled sing-box. */
    DONATED_QUIC("donated_quic", 17, "Hysteria2 / TUIC", "HY2-TUIC"),
    /** Engine 18: DNS tunnel (dnstt), last resort; the user or owner supplies the server domain and public key. */
    DNSTT("dnstt", 18, "DNS Tunnel", "DNSTT"),
    /** Engine 19: Opera Proxy (libopera_proxy.so) standalone loopback SOCKS5 engine. */
    OPERA("opera", 19, "Opera Proxy", "OPERA"),
    /** Engine 20: Fluxcore (libfluxcore.so) local SOCKS5 proxy over WireGuard / AmneziaWG / WG-TLS. */
    FLUXCORE("fluxcore", 20, "Fluxcore", "FLUXCORE"),
    /** Engine 21: OpenRung Proxy (libopenrung_proxy.so) sidecar relay client (GPL-3.0). */
    OPENRUNG("openrung", 21, "OpenRung", "OPENRUNG"),
    /** Engine 22: SSTP Proxy (libsstp_proxy.so) userspace MS-SSTP / SoftEther client. */
    SSTP("sstp", 22, "SSTP Proxy", "SSTP"),
    /** Engine 23: Cloudflare (VLESS over HTTPS Worker + WARP) with optional Psiphon/Tor/Chain exit. */
    CLOUDFLARE("cloudflare", 23, "Cloudflare", "CLOUDFLARE"),
    /** Engine 24: V2, the user's own configs of every common protocol on sing-box (mihomo / juicity for the rest). */
    V2("v2", 24, "V2", "V2"),
    /** Engine 25: URnetwork, URnetwork's SOCKS5 proxy (liburnetwork.so) with the user's own account. */
    URNETWORK("urnetwork", 25, "URnetwork", "URNET"),
    /** Engine 26: URnetwork riding on DIRECT UAC (its servers are often slow or unreachable from Iran). */
    DIRECT_URNETWORK("direct_urnetwork", 26, "DIRECT → URnetwork", "DIRECT>URNET");

    /** "Engine 3 - WARP UAC": the exported log header and anywhere an engine is named with its number. */
    val numberedLabel: String get() = "Engine $number - $label"

    val isTor: Boolean get() = this == TOR_WEBTUNNEL
    val isXray: Boolean get() = this == XRAY_CF
    val isPow: Boolean get() = this == UAC_POW
    val isDirect: Boolean get() = this == UAC_DIRECT
    val isFoxy: Boolean get() = this == FOXY_FIREFOX
    val isWireGuard: Boolean get() = this == WIREGUARD
    val isGeph: Boolean get() = this == GEPH
    val isAmnezia: Boolean get() = this == AMNEZIA
    val isOutline: Boolean get() = this == OUTLINE
    val isOpenVpn: Boolean get() = this == OPENVPN
    val isOpera: Boolean get() = this == OPERA
    val isFluxcore: Boolean get() = this == FLUXCORE
    val isOpenRung: Boolean get() = this == OPENRUNG
    val isSstp: Boolean get() = this == SSTP
    val isCloudflare: Boolean get() = this == CLOUDFLARE
    /** A chain engine (engine/chain): an outer leg's local SOCKS5 carries an inner core. */
    val isChain: Boolean get() = this == WARP_PSIPHON || this == DIRECT_TOR || this == DIRECT_PSIPHON || this == DIRECT_URNETWORK
    /** A single-core engine: one core serving a loopback SOCKS5, run on the chain plumbing without hop 1. */
    val isSingleCore: Boolean get() = this in SINGLE_CORE
    /** Runs on the chain plumbing (engine/chain): the chains and the single-core engines. */
    val onChainPlumbing: Boolean get() = isChain || isSingleCore

    fun next(): EngineMode = when (this) {
        XRAY_CF -> TOR_WEBTUNNEL
        TOR_WEBTUNNEL -> UAC_POW
        UAC_POW -> UAC_DIRECT
        UAC_DIRECT -> FOXY_FIREFOX
        FOXY_FIREFOX -> WIREGUARD
        WIREGUARD -> GEPH
        GEPH -> AMNEZIA
        AMNEZIA -> OUTLINE
        OUTLINE -> OPENVPN
        OPENVPN -> WARP_PSIPHON
        WARP_PSIPHON -> DIRECT_TOR
        DIRECT_TOR -> DIRECT_PSIPHON
        DIRECT_PSIPHON -> SNOWFLAKE
        SNOWFLAKE -> LANTERN
        LANTERN -> UNBOUNDED
        UNBOUNDED -> DONATED_QUIC
        DONATED_QUIC -> DNSTT
        DNSTT -> OPERA
        OPERA -> FLUXCORE
        FLUXCORE -> OPENRUNG
        OPENRUNG -> SSTP
        SSTP -> CLOUDFLARE
        CLOUDFLARE -> V2
        V2 -> URNETWORK
        URNETWORK -> DIRECT_URNETWORK
        DIRECT_URNETWORK -> XRAY_CF
    }

    fun toggled(): EngineMode = next()

    companion object {
        private val SINGLE_CORE by lazy { setOf(DNSTT, DONATED_QUIC, UNBOUNDED, LANTERN, SNOWFLAKE, V2, URNETWORK) }

        /** The engine a saved id names, current or legacy (any case); null for anything else. */
        fun byId(raw: String?): EngineMode? {
            val key = raw?.trim().orEmpty()
            if (key.isEmpty()) return null
            return entries.firstOrNull { it.id.equals(key, ignoreCase = true) }
                ?: entries.firstOrNull { mode -> mode.legacyIds.any { it.equals(key, ignoreCase = true) } }
        }

        fun fromStored(raw: String?): EngineMode = byId(raw) ?: XRAY_CF

        /** True when [raw] names an engine by an id an older build used; the caller rewrites it. */
        fun isLegacyId(raw: String?): Boolean {
            val mode = byId(raw) ?: return false
            return !mode.id.equals(raw?.trim(), ignoreCase = true)
        }
    }
}

enum class EngineModeChangeResult {
    APPLIED,
    BLOCKED_WHILE_ACTIVE,
}

fun canChangeEngineMode(state: ConnectionState): Boolean =
    state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR

package com.uacspoofer.mobile.engine.chain

import com.uacspoofer.mobile.engine.EngineMode

/** The leg that reaches past the filter and serves a loopback SOCKS5 for the inner core. */
enum class ChainOuter(val label: String) {
    /** WARP over MASQUE (aether core), the same outer leg WARP UAC uses. */
    WARP("WARP"),
    /** DIRECT UAC: the serverless DPI bypass on the bundled Xray core, as a local SOCKS5. */
    DIRECT("DIRECT UAC"),
    /** No hop 1: a single-core engine whose core dials the phone's network itself. */
    NONE(""),
}

/** The core that picks the exit, dialing every connection through the outer leg's SOCKS5. */
enum class ChainInner(val label: String) {
    /** psiphon-tunnel-core: `UpstreamProxyURL`. */
    PSIPHON("Psiphon"),
    /** tor: `Socks5Proxy`, handed to the WebTunnel transport as TOR_PT_PROXY. */
    TOR("Tor"),
    /** geph5-client: no upstream proxy setting (see [ChainSpecs.innerAcceptsUpstream]). */
    GEPH("Geph"),
    /** tor with the official Snowflake client as its transport (single-core engine 14). */
    SNOWFLAKE("Tor Snowflake"),
    /** Lantern, lantern-box (sing-box with Lantern's protocols) running configs an operator gave the user. */
    LANTERN("lantern-box"),
    /** Lantern Unbounded consumer, WebRTC volunteer peers of a swarm whose signaling and egress the user set. */
    UNBOUNDED("Unbounded"),
    /** Hysteria2 / TUIC, donated UDP/QUIC servers (user links and owner-approved sources only) on the bundled sing-box. */
    DONATED_QUIC("sing-box QUIC"),
    /** DNS tunnel (dnstt), last resort; the user or owner supplies the server domain and public key. */
    DNSTT("dnstt"),
    /** V2: the user's own configs on sing-box, with mihomo / juicity-client for what sing-box lacks. */
    V2("sing-box"),
    /** URnetwork's SOCKS5 proxy (urnetwork/proxy ./socks); dials its API/platform through the outer leg via HTTPS_PROXY. */
    URNETWORK("URnetwork"),
}

/** One chain engine: which outer leg carries which inner core, under which engine. */
data class ChainSpec(val mode: EngineMode, val outer: ChainOuter, val inner: ChainInner) {
    /** Live-log tag, e.g. "[WARP>PSIPHON]". */
    val tag: String get() = "[${mode.logTag}]"
}

object ChainSpecs {
    val WARP_PSIPHON = ChainSpec(EngineMode.WARP_PSIPHON, ChainOuter.WARP, ChainInner.PSIPHON)
    val DIRECT_TOR = ChainSpec(EngineMode.DIRECT_TOR, ChainOuter.DIRECT, ChainInner.TOR)
    val DIRECT_PSIPHON = ChainSpec(EngineMode.DIRECT_PSIPHON, ChainOuter.DIRECT, ChainInner.PSIPHON)

    /** Single-core engines: one core dialing the network itself, on the same plumbing. */
    val SNOWFLAKE = ChainSpec(EngineMode.SNOWFLAKE, ChainOuter.NONE, ChainInner.SNOWFLAKE)

    val LANTERN = ChainSpec(EngineMode.LANTERN, ChainOuter.NONE, ChainInner.LANTERN)

    val UNBOUNDED = ChainSpec(EngineMode.UNBOUNDED, ChainOuter.NONE, ChainInner.UNBOUNDED)

    val DONATED_QUIC = ChainSpec(EngineMode.DONATED_QUIC, ChainOuter.NONE, ChainInner.DONATED_QUIC)

    val DNSTT = ChainSpec(EngineMode.DNSTT, ChainOuter.NONE, ChainInner.DNSTT)

    val V2 = ChainSpec(EngineMode.V2, ChainOuter.NONE, ChainInner.V2)

    val URNETWORK = ChainSpec(EngineMode.URNETWORK, ChainOuter.NONE, ChainInner.URNETWORK)
    val DIRECT_URNETWORK = ChainSpec(EngineMode.DIRECT_URNETWORK, ChainOuter.DIRECT, ChainInner.URNETWORK)

    /** Every chain engine shipped. WARP -> Geph is not here: see [innerAcceptsUpstream]. */
    val chains: List<ChainSpec> = listOf(WARP_PSIPHON, DIRECT_TOR, DIRECT_PSIPHON, DIRECT_URNETWORK)
    val singleCore: List<ChainSpec> = listOf(DNSTT, DONATED_QUIC, UNBOUNDED, LANTERN, SNOWFLAKE, V2, URNETWORK)
    val all: List<ChainSpec> = chains + singleCore

    fun of(mode: EngineMode): ChainSpec? = all.firstOrNull { it.mode == mode }

    /**
     * Whether the inner core can be told to dial through a local SOCKS5. geph5-client's config
     * (`#[serde(deny_unknown_fields)]`, geph5-misc-rpc client_config.rs) has no upstream proxy
     * field, so Geph cannot be an inner core without a patched geph5-client.
     */
    fun innerAcceptsUpstream(inner: ChainInner): Boolean = inner != ChainInner.GEPH
}

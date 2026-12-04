package com.uacspoofer.mobile.engine.chain

import org.json.JSONObject

/** How each inner core is told to dial through the outer leg's loopback SOCKS5. */
object ChainInnerConfig {
    /**
     * psiphon-tunnel-core: `UpstreamProxyURL` carries every tunnel dial (and, with it set, the
     * untunneled ones too). `SplitTunnelRegions` is dropped: behind an upstream proxy the "direct"
     * Iranian destinations would leave through the outer leg anyway; the app's Iran split in
     * front of the chain does that job.
     */
    fun psiphon(baseConfig: String, upstreamPort: Int): String {
        require(upstreamPort in 1..65_535) { "bad upstream port $upstreamPort" }
        return JSONObject(baseConfig).apply {
            put("UpstreamProxyURL", "socks5://127.0.0.1:$upstreamPort")
            remove("SplitTunnelRegions")
        }.toString()
    }

    /**
     * tor: `Socks5Proxy` makes tor hand the proxy to the pluggable transport as TOR_PT_PROXY, so
     * the WebTunnel bridge connection goes through the outer leg.
     */
    fun torProxyLine(upstreamPort: Int): String {
        require(upstreamPort in 1..65_535) { "bad upstream port $upstreamPort" }
        return "Socks5Proxy 127.0.0.1:$upstreamPort"
    }
}

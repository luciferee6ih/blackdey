package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.vpn.TunnelHttp
import org.json.JSONObject

/**
 * Where the tunnel comes out: the country of the exit IP, asked through the tunnel's own SOCKS
 * (remote DNS), first from Cloudflare's trace, then from ipwho.is. Empty when neither answered.
 */
internal object OutlineExitCheck {
    data class Exit(val countryCode: String, val ip: String, val via: String)

    fun lookup(socksPort: Int, timeoutMs: Int = TIMEOUT_MS): Exit? {
        runCatching {
            val body = TunnelHttp.get(TRACE_URL, "127.0.0.1", socksPort, timeoutMs, maxBytes = 4 * 1024)
            val kv = body.lineSequence().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1).trim() } }.toMap()
            val cc = kv["loc"].orEmpty().uppercase()
            if (cc.length == 2) return Exit(cc, kv["ip"].orEmpty(), "cloudflare")
        }
        runCatching {
            val json = JSONObject(TunnelHttp.get(IPWHOIS_URL, "127.0.0.1", socksPort, timeoutMs, maxBytes = 32 * 1024))
            val cc = json.optString("country_code").uppercase()
            if (json.optBoolean("success", false) && cc.length == 2) return Exit(cc, json.optString("ip"), "ipwho.is")
        }
        return null
    }

    /** The exit the spec calls bad: traffic would come out in Iran, so nothing is unblocked. */
    fun isBad(exit: Exit?): Boolean = exit?.countryCode.equals(IRAN, ignoreCase = true)

    private const val IRAN = "IR"
    private const val TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace"
    private const val IPWHOIS_URL = "https://ipwho.is/"
    private const val TIMEOUT_MS = 8_000
}

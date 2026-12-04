package com.uacspoofer.mobile.engine.dnstt

/**
 * DNS tunnel (dnstt) settings, all supplied by the user or the owner; nothing is hardcoded. The
 * dnstt server must forward its streams to a SOCKS5 proxy, because the app speaks SOCKS5 through
 * the tunnel. Resolver: "udp:IP:53", "dot:HOST:853", an https:// DoH URL, or empty for the
 * phone's own DNS server over UDP (the case where only DNS gets out).
 */
object DnsttSettings {
    const val FIELD_DOMAIN = "domain"
    const val FIELD_PUBKEY = "pubkey"
    const val FIELD_RESOLVER = "resolver"

    fun problem(domain: String, pubkey: String): String? = when {
        domain.isBlank() || pubkey.isBlank() -> "دامنهٔ تونل و کلید عمومی سرور dnstt را وارد کنید"
        !Regex("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(domain.trim()) -> "دامنه معتبر نیست"
        !Regex("^[0-9a-fA-F]{64}$").matches(pubkey.trim()) -> "کلید عمومی باید ۶۴ رقم hex باشد"
        else -> null
    }

    /** dnstt-client resolver flags for [resolver]; [systemDns] is used when it is blank. Null when none is usable. */
    fun resolverArgs(resolver: String, systemDns: String?): List<String>? {
        val r = resolver.trim()
        return when {
            r.startsWith("https://") -> listOf("-doh", r)
            r.startsWith("dot:") -> listOf("-dot", r.removePrefix("dot:"))
            r.startsWith("udp:") -> listOf("-udp", r.removePrefix("udp:"))
            r.isEmpty() && !systemDns.isNullOrBlank() -> listOf("-udp", if (':' in systemDns) "[$systemDns]:53" else "$systemDns:53")
            else -> null
        }
    }

    fun args(domain: String, pubkey: String, resolverArgs: List<String>, port: Int): List<String> =
        resolverArgs + listOf("-pubkey", pubkey.trim().lowercase(), domain.trim(), "127.0.0.1:$port")
}

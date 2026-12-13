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
            r.startsWith("dot:") -> withPort(r.removePrefix("dot:"), 853)?.let { listOf("-dot", it) }
            r.startsWith("udp:") -> withPort(r.removePrefix("udp:"), 53)?.let { listOf("-udp", it) }
            r.isEmpty() && !systemDns.isNullOrBlank() -> listOf("-udp", if (':' in systemDns) "[$systemDns]:53" else "$systemDns:53")
            else -> null
        }
    }

    /** "host" or "host:port" / "[v6]:port"; dnstt-client needs the port, so a bare host gets [port]. */
    internal fun withPort(hostPort: String, port: Int): String? {
        val h = hostPort.trim()
        if (h.isEmpty()) return null
        if (h.startsWith("[")) return if ("]:" in h) h else "${h.removeSuffix("]")}]:$port"
        val colons = h.count { it == ':' }
        return when {
            colons == 0 -> "$h:$port"
            colons == 1 -> h
            else -> "[$h]:$port" // bare IPv6
        }
    }

    fun args(domain: String, pubkey: String, resolverArgs: List<String>, port: Int): List<String> =
        resolverArgs + listOf("-pubkey", pubkey.trim().lowercase(), domain.trim(), "127.0.0.1:$port")
}

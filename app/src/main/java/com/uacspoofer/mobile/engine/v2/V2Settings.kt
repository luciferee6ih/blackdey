package com.uacspoofer.mobile.engine.v2

/**
 * The V2 engine's options, kept as named fields of its CoreInputStore section (encrypted with the
 * configs). Every option applies from the next connect.
 */
data class V2Settings(
    /** Run every config in one urltest group and let the core keep the fastest. */
    val autoSelect: Boolean = true,
    /** The config to try first when [autoSelect] is off (a stored entry id). */
    val selectedId: String = "",
    /** TLS ClientHello / record fragmentation on TCP+TLS configs (not Reality, not QUIC). */
    val fragment: String = FRAGMENT_OFF,
    val fragmentDelayMs: Int = 0,
    /** Junk packets before the WireGuard handshake (runs WireGuard on mihomo). */
    val noise: Boolean = false,
    /** sing-mux protocol, or [MUX_OFF]; the server has to support it. */
    val mux: String = MUX_OFF,
    val muxConnections: Int = 4,
    val muxPadding: Boolean = false,
    /** Resolver for server names and direct traffic: blank = the phone's DNS; https://, tls://, quic://, udp:// or an IP. */
    val dns: String = "",
    /** Iranian sites and IPs leave directly inside the core too (domains and geoip:ir). */
    val iranDirect: Boolean = true,
    /** URL every latency test and the auto-select group fetch. */
    val testUrl: String = DEFAULT_TEST_URL,
    /** Subscription URLs, one per line. */
    val subscriptions: List<String> = emptyList(),
) {
    fun toFields(): Map<String, String> = buildMap {
        put(F_AUTO, if (autoSelect) "1" else "0")
        put(F_SELECTED, selectedId)
        put(F_FRAGMENT, fragment)
        put(F_FRAGMENT_DELAY, if (fragmentDelayMs > 0) fragmentDelayMs.toString() else "")
        put(F_NOISE, if (noise) "1" else "")
        put(F_MUX, mux)
        put(F_MUX_CONN, muxConnections.toString())
        put(F_MUX_PADDING, if (muxPadding) "1" else "")
        put(F_DNS, dns)
        put(F_IRAN, if (iranDirect) "1" else "0")
        put(F_TEST_URL, if (testUrl == DEFAULT_TEST_URL) "" else testUrl)
        put(F_SUBS, subscriptions.joinToString("\n"))
    }

    companion object {
        const val FRAGMENT_OFF = "off"
        const val FRAGMENT_TLS = "tls"
        const val FRAGMENT_RECORD = "record"
        const val FRAGMENT_BOTH = "both"
        const val MUX_OFF = "off"
        val MUX_PROTOCOLS = listOf("h2mux", "smux", "yamux")
        const val DEFAULT_TEST_URL = "https://www.gstatic.com/generate_204"

        const val F_AUTO = "v2.auto"
        const val F_SELECTED = "v2.selected"
        const val F_FRAGMENT = "v2.fragment"
        const val F_FRAGMENT_DELAY = "v2.fragment_delay"
        const val F_NOISE = "v2.noise"
        const val F_MUX = "v2.mux"
        const val F_MUX_CONN = "v2.mux_conn"
        const val F_MUX_PADDING = "v2.mux_padding"
        const val F_DNS = "v2.dns"
        const val F_IRAN = "v2.iran"
        const val F_TEST_URL = "v2.test_url"
        const val F_SUBS = "v2.subs"

        fun from(fields: Map<String, String>): V2Settings {
            fun f(k: String) = fields[k].orEmpty().trim()
            return V2Settings(
                autoSelect = f(F_AUTO) != "0",
                selectedId = f(F_SELECTED),
                fragment = f(F_FRAGMENT).takeIf { it in setOf(FRAGMENT_TLS, FRAGMENT_RECORD, FRAGMENT_BOTH) } ?: FRAGMENT_OFF,
                fragmentDelayMs = f(F_FRAGMENT_DELAY).toIntOrNull()?.coerceIn(0, 5_000) ?: 0,
                noise = f(F_NOISE) == "1",
                mux = f(F_MUX).takeIf { it in MUX_PROTOCOLS } ?: MUX_OFF,
                muxConnections = f(F_MUX_CONN).toIntOrNull()?.coerceIn(1, 16) ?: 4,
                muxPadding = f(F_MUX_PADDING) == "1",
                dns = f(F_DNS),
                iranDirect = f(F_IRAN) != "0",
                testUrl = f(F_TEST_URL).takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: DEFAULT_TEST_URL,
                subscriptions = f(F_SUBS).lines().map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") },
            )
        }
    }
}

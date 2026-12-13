package com.uacspoofer.mobile.engine.snowflake

/**
 * The torrc of the Tor Snowflake engine: tor with the official Snowflake client as its pluggable
 * transport, reaching the Tor network through short-lived WebRTC volunteer proxies that the
 * Snowflake broker hands out, instead of a fixed bridge address a censor can list.
 *
 * [OFFICIAL] are the two bridge lines the Snowflake project ships in client/torrc (tag v2.15.4).
 * The 192.0.2.x addresses are the documentation range on purpose: tor needs an address on every
 * Bridge line, but Snowflake reaches its broker by the domain-fronted URL and never dials it.
 * [WIDE_ICE] is a second STUN set for networks that block STUN's well-known port 3478 (it adds
 * servers answering on 443 and 10000); the bridges themselves are the same official ones.
 */
object SnowflakeTorrc {
    private const val OFFICIAL_ICE =
        "stun:stun.antisip.com:3478,stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478," +
            "stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478," +
            "stun:stun.bethesda.net:3478,stun:stun.nextcloud.com:443"

    const val WIDE_ICE =
        "stun:stun.nextcloud.com:443,stun:stun.sipgate.net:10000,stun:stun.antisip.com:3478," +
            "stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478," +
            "stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478,stun:stun.bethesda.net:3478," +
            "stun:stun.sipgate.net:3478,stun:stun.sonetel.com:3478,stun:stun.voipia.net:3478"

    val OFFICIAL: List<String> = listOf(
        "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 " +
            "url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=$OFFICIAL_ICE utls-imitate=hellorandomizedalpn",
        "snowflake 192.0.2.4:80 8838024498816A039FCBBAB14E6F40A0843051FA fingerprint=8838024498816A039FCBBAB14E6F40A0843051FA " +
            "url=https://1098762253.rsc.cdn77.org/ fronts=www.cdn77.com,www.phpmyadmin.net ice=$OFFICIAL_ICE utls-imitate=hellorandomizedalpn",
    )

    /** One way to try: which bridge lines, under a stable key for the chain memory. */
    data class Plan(val key: String, val label: String, val bridges: List<String>)

    /** The user's own snowflake lines first (from bridges.torproject.org), then the official ones, then those with the wider STUN set. */
    fun plans(userLines: String): List<Plan> {
        val own = parse(userLines)
        return buildList {
            if (own.isNotEmpty()) add(Plan("snowflake:own:" + own.joinToString("+") { it.split(' ').getOrElse(2) { "" }.take(8) }, "your bridge lines", own))
            add(Plan("snowflake:official", "official Snowflake bridges", OFFICIAL))
            add(Plan("snowflake:wide-ice", "official bridges, wider STUN list", OFFICIAL.map { withIce(it, WIDE_ICE) }))
        }
    }

    /** Snowflake bridge lines in [text] (with or without the leading "Bridge"); anything else is ignored. */
    fun parse(text: String): List<String> = text.lineSequence()
        .map { it.trim().removePrefix("Bridge ").removePrefix("bridge ").trim() }
        .filter { it.startsWith("snowflake ") && it.split(Regex("\\s+")).size >= 3 && "url=" in it }
        .distinct().toList()

    fun withIce(line: String, ice: String): String =
        line.split(' ').joinToString(" ") { if (it.startsWith("ice=")) "ice=$ice" else it }

    /**
     * [ptSocks] set ("127.0.0.1:port"): the Snowflake client already runs (an in-app engine in its
     * own host process, which tor cannot exec) and tor reaches it as a SOCKS5 transport;
     * otherwise tor starts [plugin] itself.
     */
    fun render(dataDir: String, socksPort: Int, plugin: List<String>, bridges: List<String>, ptLog: String, ptSocks: String? = null): String = buildString {
        require(bridges.isNotEmpty()) { "no snowflake bridge line" }
        appendLine("DataDirectory $dataDir")
        appendLine("RunAsDaemon 0")
        appendLine("ClientOnly 1")
        appendLine("AvoidDiskWrites 0")
        appendLine("SocksPort 127.0.0.1:$socksPort")
        appendLine("Log notice stdout")
        appendLine("SafeLogging 1")
        appendLine("UseBridges 1")
        appendLine("UpdateBridgesFromAuthority 0")
        appendLine("ClientUseIPv6 0")
        // A snowflake circuit is slow to build: WebRTC setup plus the broker round trip.
        appendLine("LearnCircuitBuildTimeout 1")
        appendLine("CircuitBuildTimeout 120")
        appendLine("KeepalivePeriod 60")
        if (ptSocks != null) appendLine("ClientTransportPlugin snowflake socks5 $ptSocks")
        else appendLine("ClientTransportPlugin snowflake exec ${plugin.joinToString(" ")} -log $ptLog")
        bridges.forEach { appendLine("Bridge $it") }
    }

    /** "Bootstrapped 45% (...)" -> 45. */
    fun bootstrapPercent(line: String): Int? =
        Regex("Bootstrapped (\\d{1,3})%").find(line)?.groupValues?.get(1)?.toIntOrNull()

    /** "CMETHOD snowflake socks5 127.0.0.1:43123" (managed transport protocol) -> "127.0.0.1:43123". */
    fun cmethodAddress(line: String): String? =
        Regex("^CMETHOD snowflake socks5 (127\\.0\\.0\\.1:\\d{1,5})\\s*$").find(line.trim())?.groupValues?.get(1)
}

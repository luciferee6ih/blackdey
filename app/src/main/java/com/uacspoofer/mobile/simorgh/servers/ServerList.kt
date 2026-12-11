package com.uacspoofer.mobile.simorgh.servers

import java.util.Locale

/** How a list of configs is ordered on the servers screen. */
enum class ConfigSort { PING, NAME, ADDED }

/**
 * The servers screen's list rules, kept apart from Compose so each one is unit tested:
 * protocol names, search and protocol filter, sort, the best config, dead and duplicate configs.
 */
object ServerList {
    /** Protocols in the order their filter chips appear. */
    val PROTOCOLS = listOf("vless", "vmess", "trojan", "socks", "ss")

    fun protocolLabel(protocol: String): String = when (protocol.lowercase(Locale.ROOT)) {
        "vless" -> "VLESS"
        "vmess" -> "VMess"
        "trojan" -> "Trojan"
        "socks", "socks5" -> "SOCKS"
        "ss", "shadowsocks" -> "Shadowsocks"
        "" -> ""
        else -> protocol.uppercase(Locale.ROOT)
    }

    /** Configs only (engine countries and the live row are not configs). */
    fun configs(rows: List<FastRow>): List<FastRow> =
        rows.filter { it.source == RowSource.CONFIG || it.source == RowSource.SUBSCRIPTION }

    /**
     * Rows whose title, country (either language), code, protocol or host contain [query], and of
     * [protocol] when one is chosen. [countryName] maps a code to every name it may be searched by.
     */
    fun filter(
        rows: List<FastRow>,
        query: String,
        protocol: String?,
        countryName: (String) -> String = { "" },
    ): List<FastRow> {
        val q = query.trim()
        return rows.filter { r ->
            (protocol == null || r.protocol.equals(protocol, true)) &&
                (
                    q.isEmpty() || r.title.contains(q, true) || r.countryCode.equals(q, true) ||
                        countryName(r.countryCode).contains(q, true) || protocolLabel(r.protocol).contains(q, true) ||
                        r.host.contains(q, true)
                    )
        }
    }

    /** Ping: measured first (real delay, then TCP), then untested, dead last. Name: A-Z. Added: newest first. */
    fun sort(rows: List<FastRow>, sort: ConfigSort): List<FastRow> = when (sort) {
        ConfigSort.PING -> rows.sortedWith(
            compareBy<FastRow>(
                { if (it.unsupported) 4 else if (it.pingMs != null) 0 else if (it.tcpMs != null) 1 else if (it.dead) 3 else 2 },
                { it.pingMs ?: it.tcpMs ?: Long.MAX_VALUE },
                { it.order },
            ),
        )
        ConfigSort.NAME -> rows.sortedWith(compareBy<FastRow, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.order })
        ConfigSort.ADDED -> rows.sortedBy { it.order }
    }

    /** Protocols present in [rows], in [PROTOCOLS] order (unknown ones after). */
    fun protocolsIn(rows: List<FastRow>): List<String> {
        val present = rows.mapTo(linkedSetOf()) { it.protocol.lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        return PROTOCOLS.filter { it in present } + present.filter { it !in PROTOCOLS }
    }

    /** The fastest usable config: lowest real delay, else lowest TCP time; null when none answered. */
    fun best(rows: List<FastRow>): FastRow? {
        val usable = rows.filter { !it.unsupported }
        return usable.filter { it.pingMs != null }.minByOrNull { it.pingMs!! }
            ?: usable.filter { it.tcpMs != null }.minByOrNull { it.tcpMs!! }
    }

    /** Configs a test found dead (or the core cannot run): the ones «remove dead» deletes. */
    fun deadIds(rows: List<FastRow>): Set<String> =
        rows.filter { it.profileId.isNotEmpty() && it.dead }.mapTo(linkedSetOf()) { it.profileId }

    /**
     * Every config that repeats an earlier one (same server and credentials). Of each set the one
     * kept is the user's own config before a subscription's, then the fastest, then the newest.
     */
    fun duplicateIds(rows: List<FastRow>): Set<String> {
        val out = linkedSetOf<String>()
        rows.filter { it.profileId.isNotEmpty() && it.dupKey.isNotEmpty() }
            .groupBy { it.dupKey }
            .values
            .filter { it.size > 1 }
            .forEach { same ->
                val keep = same.minWithOrNull(
                    compareBy<FastRow>({ if (it.subscriptionId.isEmpty()) 0 else 1 }, { it.bestMs ?: Long.MAX_VALUE }, { it.order }),
                )
                same.forEach { if (it !== keep) out += it.profileId }
            }
        return out
    }
}

package com.uacspoofer.mobile.engine.wireguard

/**
 * Windscribe connection protocols and per-protocol port lists.
 *
 * Ports are ONLY populated where derivable from the existing Windscribe server-list / tunnel
 * models (`WsApi.WG_PORT`).
 *
 * Note on `WIREGUARD_TCP_XRAY`: omitted because [WgXrayConfig] only wraps Xray's UDP `wireguard`
 * outbound (represented by [WIREGUARD_UDP]) and does not implement a WG-over-TCP Xray transport,
 * nor do `WsApi.Location`/`WsApi.Node` parse WG-over-TCP endpoints.
 * TODO: add `WIREGUARD_TCP_XRAY` if/when Xray WG-over-TCP wrapping and server-list endpoints exist.
 */
enum class WindscribeProtocol(
    val id: String,
    val label: String,
    val ports: List<Int>,
) {
    /** Standard WireGuard over UDP using [WsApi.WG_PORT] on `WsApi.Node.ip3`. */
    WIREGUARD_UDP("wireguard_udp", "WireGuard (UDP)", listOf(WsApi.WG_PORT)),

    /**
     * Windscribe Stealth (OpenVPN over TLS/stunnel).
     * TODO: derive Stealth ports and endpoints (e.g. `info.ports`, `ip`/`ip2`, `ovpn_x509`) from
     * `serverlist/mob-v2` once parsed into `WsApi.Location`/`WsApi.Node`; do not invent ports.
     */
    STEALTH("stealth", "Stealth", emptyList()),

    /**
     * Windscribe WStunnel (OpenVPN over WebSocket/TLS).
     * TODO: derive WStunnel ports and endpoints from `serverlist/mob-v2` once parsed into
     * `WsApi.Location`/`WsApi.Node`; do not invent ports.
     */
    WSTUNNEL("wstunnel", "WStunnel", emptyList()),
    ;

    companion object {
        val DEFAULT_FALLBACK_ORDER: List<WindscribeProtocol> = listOf(
            WIREGUARD_UDP,
            STEALTH,
            WSTUNNEL,
        )

        fun fromId(id: String?): WindscribeProtocol? = entries.firstOrNull { it.id == id }

        fun portsFor(protocol: WindscribeProtocol): List<Int> = protocol.ports
    }
}

data class WindscribeSettings(
    val protocol: WindscribeProtocol = WindscribeProtocol.WIREGUARD_UDP,
    val port: Int? = null,
    val autoFallbackOrder: List<WindscribeProtocol> = WindscribeProtocol.DEFAULT_FALLBACK_ORDER,
) {
    companion object {
        fun encodeFallbackOrder(order: List<WindscribeProtocol>): String =
            order.distinct().joinToString(",") { it.id }

        fun decodeFallbackOrder(raw: String?): List<WindscribeProtocol> {
            if (raw == null) return WindscribeProtocol.DEFAULT_FALLBACK_ORDER
            if (raw.isBlank()) return emptyList()
            val parsed = raw.split(',')
                .mapNotNull { WindscribeProtocol.fromId(it.trim()) }
                .distinct()
            return if (parsed.isEmpty()) WindscribeProtocol.DEFAULT_FALLBACK_ORDER else parsed
        }
    }
}

/**
 * Pure protocol/port fallback planner for Windscribe connections.
 */
object WindscribeProtocolPlanner {
    data class Attempt(
        val protocol: WindscribeProtocol,
        val port: Int?,
        val executable: Boolean,
        val skipReason: String? = null,
    )

    fun defaultPorts(): Map<WindscribeProtocol, List<Int>> =
        WindscribeProtocol.entries.associateWith { it.ports }

    /**
     * Returns the deduplicated protocol attempt order: [WindscribeSettings.protocol] first,
     * followed by [WindscribeSettings.autoFallbackOrder].
     */
    fun planOrder(settings: WindscribeSettings): List<WindscribeProtocol> =
        (listOf(settings.protocol) + settings.autoFallbackOrder).distinct()

    /**
     * Produces the full ordered sequence of protocol/port attempts. Protocols without a supported
     * transport or without derivable ports produce a non-executable [Attempt] with an explicit TODO
     * [Attempt.skipReason] instead of inventing hosts or ports.
     */
    fun planAttempts(
        settings: WindscribeSettings,
        availablePorts: Map<WindscribeProtocol, List<Int>> = defaultPorts(),
        supportedProtocols: Set<WindscribeProtocol> = setOf(WindscribeProtocol.WIREGUARD_UDP),
    ): List<Attempt> {
        val out = mutableListOf<Attempt>()
        for (protocol in planOrder(settings)) {
            val derived = availablePorts[protocol].orEmpty().filter { it in 1..65535 }.distinct()
            val candidatePorts = if (protocol == settings.protocol && settings.port != null && settings.port in 1..65535) {
                (listOf(settings.port) + derived).distinct()
            } else {
                derived
            }
            if (protocol !in supportedProtocols) {
                if (candidatePorts.isEmpty()) {
                    out += Attempt(
                        protocol = protocol,
                        port = null,
                        executable = false,
                        skipReason = "TODO: ${protocol.id} transport and server-list ports not yet implemented",
                    )
                } else {
                    for (p in candidatePorts) {
                        out += Attempt(
                            protocol = protocol,
                            port = p,
                            executable = false,
                            skipReason = "TODO: ${protocol.id} transport not yet implemented",
                        )
                    }
                }
                continue
            }
            if (candidatePorts.isEmpty()) {
                out += Attempt(
                    protocol = protocol,
                    port = null,
                    executable = false,
                    skipReason = "TODO: no derivable ports for ${protocol.id}",
                )
            } else {
                for (p in candidatePorts) {
                    out += Attempt(protocol = protocol, port = p, executable = true)
                }
            }
        }
        return out
    }

    fun executableAttempts(
        settings: WindscribeSettings,
        availablePorts: Map<WindscribeProtocol, List<Int>> = defaultPorts(),
        supportedProtocols: Set<WindscribeProtocol> = setOf(WindscribeProtocol.WIREGUARD_UDP),
    ): List<Attempt> = planAttempts(settings, availablePorts, supportedProtocols).filter { it.executable && it.port != null }
}

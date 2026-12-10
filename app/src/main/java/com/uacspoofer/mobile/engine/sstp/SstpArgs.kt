package com.uacspoofer.mobile.engine.sstp

import java.util.Locale

/**
 * Pure CLI argument builder for `sstp-proxy` (`libsstp_proxy.so`).
 * Flags verified against `repos/sstp-proxy/client/main.go`.
 */
object SstpArgs {
    fun build(
        server: SstpServer,
        settings: SstpSettings,
        socksPort: Int,
    ): List<String> {
        require(server.host.isNotBlank()) { "server host must not be blank" }
        require(!server.host.startsWith("-")) { "server host must not start with '-'" }
        require(server.port in 1..65535) { "server port must be in 1..65535, got ${server.port}" }
        require(socksPort in 1..65535) { "socksPort must be in 1..65535, got $socksPort" }
        SstpSettings.problem(settings.fingerprint, settings.upstreamProxy, settings.sni)?.let {
            throw IllegalArgumentException(it)
        }

        val args = mutableListOf(
            "-server", server.host.trim(),
            "-port", server.port.toString(),
            "-user", server.user.ifBlank { "vpn" },
            "-pass", server.pass.ifBlank { "vpn" },
            "-socks", "127.0.0.1:$socksPort",
            "-http", "",
            "-auth", "auto",
            "-insecure=${settings.insecure}",
            "-mtu", "1400",
        )
        val hub = server.hub.trim()
        if (hub.isNotEmpty()) {
            args += listOf("-hub", hub)
        }
        val fp = settings.fingerprint.trim().lowercase(Locale.US)
        if (fp.isNotEmpty()) {
            args += listOf("-fingerprint", fp)
        }
        val up = settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() }
        if (up != null) {
            args += listOf("-proxy", up)
        }
        val sni = settings.sni?.trim()?.takeIf { it.isNotEmpty() }
        if (sni != null) {
            args += listOf("-sni", sni)
        }
        return args
    }
}


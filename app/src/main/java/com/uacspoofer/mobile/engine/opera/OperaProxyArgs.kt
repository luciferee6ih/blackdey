package com.uacspoofer.mobile.engine.opera

/**
 * Pure CLI argument builder for `opera-proxy` (`libopera_proxy.so`).
 * Never includes credentials or secrets; validates country, ports, and optional fake SNI.
 */
object OperaProxyArgs {
    /** Upstream default port of opera-proxy; reserved by LanSharePolicy and must not be used. */
    const val FORBIDDEN_BIND_PORT = 18080
    const val DEFAULT_INIT_RETRIES = 3
    const val DEFAULT_INIT_RETRY_INTERVAL = "5s"
    const val DEFAULT_VERBOSITY = 20

    fun build(
        settings: OperaProxySettings,
        bindPort: Int,
        upstreamSocksPort: Int? = null,
    ): List<String> {
        require(bindPort in 1..65535) { "bindPort must be in 1..65535, got $bindPort" }
        require(bindPort != FORBIDDEN_BIND_PORT) {
            "bindPort must not be $FORBIDDEN_BIND_PORT (reserved by LanSharePolicy)"
        }
        if (upstreamSocksPort != null) {
            require(upstreamSocksPort in 1..65535) {
                "upstreamSocksPort must be in 1..65535, got $upstreamSocksPort"
            }
        }
        OperaProxySettings.problem(settings.country, settings.fakeSni, settings.bootstrapDns)?.let {
            throw IllegalArgumentException(it)
        }
        val country = OperaProxySettings.normalizeCountry(settings.country)
        val args = mutableListOf(
            "-socks-mode",
            "-bind-address", "127.0.0.1:$bindPort",
            "-country", country,
            "-init-retries", DEFAULT_INIT_RETRIES.toString(),
            "-init-retry-interval", DEFAULT_INIT_RETRY_INTERVAL,
            "-verbosity", DEFAULT_VERBOSITY.toString(),
        )
        val sni = settings.fakeSni?.trim()?.takeIf { it.isNotEmpty() }
        if (sni != null) {
            args += listOf("-fake-SNI", sni)
        }
        val dns = settings.bootstrapDns?.trim()?.takeIf { it.isNotEmpty() }
        if (dns != null) {
            // TODO(verify): confirm -bootstrap-dns flag name on Alexey71/opera-proxy v1.32.0 binary
            args += listOf("-bootstrap-dns", dns)
        }
        if (upstreamSocksPort != null) {
            val proxyUrl = "socks5://127.0.0.1:$upstreamSocksPort"
            if (settings.bootstrapViaUpstream) {
                args += listOf("-api-proxy", proxyUrl)
            }
            args += listOf("-proxy", proxyUrl)
        }
        return args
    }
}

package com.uacspoofer.mobile.engine.openrung

/**
 * Pure CLI argument builder for `openrung-proxy` (`libopenrung_proxy.so`).
 * Flags verified against `repos/openrung-proxy/main.go`.
 */
object OpenRungArgs {
    fun buildConnect(
        settings: OpenRungSettings,
        httpPort: Int,
        socksPort: Int,
        stateDir: String,
    ): List<String> {
        require(httpPort in 1..65535) { "httpPort must be in 1..65535, got $httpPort" }
        require(socksPort in 1..65535) { "socksPort must be in 1..65535, got $socksPort" }
        require(httpPort != socksPort) { "httpPort and socksPort must differ" }
        require(stateDir.isNotBlank()) { "stateDir must not be blank" }
        OpenRungSettings.problem(settings.selectedRelay, settings.upstreamProxy)?.let {
            throw IllegalArgumentException(it)
        }

        val args = mutableListOf(
            "connect",
            "-http-port", httpPort.toString(),
            "-socks-port", socksPort.toString(),
            "-state-dir", stateDir,
        )
        val up = settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() }
        if (up != null) {
            args += listOf("-proxy", up)
        }
        val sel = settings.selectedRelay.trim()
        if (sel.isNotEmpty()) {
            args += sel
        }
        return args
    }

    fun buildList(
        stateDir: String,
        upstreamProxy: String? = null,
        limit: Int = 20,
        probeTimeout: String = "3s",
    ): List<String> {
        require(stateDir.isNotBlank()) { "stateDir must not be blank" }
        require(limit >= 1) { "limit must be >= 1" }
        OpenRungSettings.problem("", upstreamProxy)?.let { throw IllegalArgumentException(it) }

        val args = mutableListOf(
            "list",
            "-json",
            "-state-dir", stateDir,
            "-limit", limit.toString(),
            "-probe-timeout", probeTimeout,
        )
        val up = upstreamProxy?.trim()?.takeIf { it.isNotEmpty() }
        if (up != null) {
            args += listOf("-proxy", up)
        }
        return args
    }
}


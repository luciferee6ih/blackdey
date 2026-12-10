package com.uacspoofer.mobile.engine.fluxcore

/**
 * Pure CLI argument builder for `fluxcore` (`libfluxcore.so`).
 * Flags verified against `repos/fluxcore/run.go` and `repos/fluxcore/cli.go`.
 */
object FluxcoreArgs {
    fun buildRun(
        settings: FluxcoreSettings,
        socksPort: Int,
        httpPort: Int,
    ): List<String> {
        require(socksPort in 1..65535) { "socksPort must be in 1..65535, got $socksPort" }
        require(httpPort in 1..65535) { "httpPort must be in 1..65535, got $httpPort" }
        require(socksPort != httpPort) { "socksPort and httpPort must differ" }
        FluxcoreSettings.problem(settings.country, settings.upstreamProxy)?.let {
            throw IllegalArgumentException(it)
        }

        val args = mutableListOf(
            "run",
            "--listen", "127.0.0.1:$socksPort",
            "--http-listen", "127.0.0.1:$httpPort",
            settings.transport.cliFlag,
        )
        val country = FluxcoreSettings.normalizeCountry(settings.country)
        if (country.isNotEmpty()) {
            args += listOf("--country", country)
        }
        val upstream = settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() }
        if (upstream != null) {
            args += listOf("--upstream", upstream)
        } else {
            args += "--no-upstream"
        }
        return args
    }

    fun buildIdentityImport(recoveryKey: String): List<String> {
        val clean = recoveryKey.trim()
        require(clean.isNotEmpty()) { "recoveryKey must not be empty" }
        require(!clean.startsWith("-")) { "recoveryKey must not start with '-'" }
        return listOf("identity", "import", clean)
    }
}


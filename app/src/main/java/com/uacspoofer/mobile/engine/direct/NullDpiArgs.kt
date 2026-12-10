package com.uacspoofer.mobile.engine.direct

/**
 * Pure CLI argument builder for `nulldpi` (`libnulldpi.so`).
 * Flags verified against `repos/nulldpi/internal/cli/daemon.go` (`cmdServe`).
 */
object NullDpiArgs {
    fun buildServe(
        socksPort: Int,
        parentPid: Long,
        strategy: String = NullDpiSettings.DEFAULT_STRATEGY,
    ): List<String> {
        require(socksPort in 1..65535) { "socksPort must be in 1..65535, got $socksPort" }
        require(parentPid > 0L) { "parentPid must be positive" }
        NullDpiSettings.problem(strategy)?.let { throw IllegalArgumentException(it) }

        return listOf(
            "serve",
            "--port", "0",
            "--socks-port", socksPort.toString(),
            "--strategy", strategy.trim(),
            "--parent-pid", parentPid.toString(),
        )
    }
}


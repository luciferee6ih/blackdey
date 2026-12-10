package com.uacspoofer.mobile.tools

/**
 * Pure CLI argument builder for `proxyharvest` (`libproxyharvest.so`).
 * Flags verified against `repos/proxyharvest/main.go`.
 */
object ProxyHarvestArgs {
    fun build(
        outFilePath: String,
        upstreamSocksPort: Int? = null,
        top: Int = 20,
        concurrency: Int = 50,
    ): List<String> {
        require(outFilePath.isNotBlank()) { "outFilePath must not be blank" }
        require(top >= 1) { "top must be >= 1" }
        require(concurrency in 1..200) { "concurrency must be in 1..200" }
        if (upstreamSocksPort != null) {
            require(upstreamSocksPort in 1..65535) { "upstreamSocksPort must be in 1..65535" }
        }

        val args = mutableListOf(
            "-types", "socks5",
            "-top", top.toString(),
            "-out", outFilePath,
            "-c", concurrency.toString(),
        )
        if (upstreamSocksPort != null) {
            args += listOf("-upstream", "socks5://127.0.0.1:$upstreamSocksPort")
        }
        return args
    }
}


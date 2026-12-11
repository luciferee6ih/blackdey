package com.uacspoofer.mobile.simorgh.servers

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Plain TCP handshake time to a config's server: quick and cheap (no core started), but it only
 * says the server port answers, not that the config works. The servers screen labels it «TCP»
 * and always prefers a real delay test when there is one.
 */
object TcpPing {
    const val TIMEOUT_MS = 3_000

    /** Milliseconds for the TCP connect (name lookup not counted), or null when it did not answer. */
    fun measure(host: String, port: Int, timeoutMs: Int = TIMEOUT_MS): Long? {
        if (host.isBlank() || port !in 1..65_535) return null
        return runCatching {
            val address = InetAddress.getByName(host.trim().removePrefix("[").removeSuffix("]"))
            Socket().use { socket ->
                socket.tcpNoDelay = true
                val start = System.nanoTime()
                socket.connect(InetSocketAddress(address, port), timeoutMs)
                ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            }
        }.getOrNull()
    }
}

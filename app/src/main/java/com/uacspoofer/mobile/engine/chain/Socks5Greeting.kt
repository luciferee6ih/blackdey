package com.uacspoofer.mobile.engine.chain

import java.net.InetSocketAddress
import java.net.Socket

/** Whether a loopback SOCKS5 server answers: greeting with "no auth" and expecting it accepted. */
object Socks5Greeting {
    fun greets(port: Int, timeoutMs: Int = 2_000): Boolean {
        if (port !in 1..65_535) return false
        return runCatching {
            Socket().use { s ->
                s.soTimeout = timeoutMs
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                s.getOutputStream().apply { write(byteArrayOf(5, 1, 0)); flush() }
                val input = s.getInputStream()
                input.read() == 5 && input.read() == 0
            }
        }.getOrDefault(false)
    }
}

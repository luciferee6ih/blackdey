package com.uacspoofer.mobile.engine.chain

import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Socks5GreetingTest {
    private fun server(reply: ByteArray): ServerSocket {
        val ss = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        Thread {
            runCatching {
                ss.accept().use { c ->
                    val greet = ByteArray(3)
                    c.getInputStream().read(greet)
                    c.getOutputStream().write(reply)
                }
            }
        }.apply { isDaemon = true }.start()
        return ss
    }

    @Test
    fun acceptsNoAuthSocks5() {
        server(byteArrayOf(5, 0)).use { assertTrue(Socks5Greeting.greets(it.localPort)) }
    }

    @Test
    fun refusesOtherAnswersAndClosedPorts() {
        server(byteArrayOf(5, 0xFF.toByte())).use { assertFalse(Socks5Greeting.greets(it.localPort)) }
        server("HTTP".toByteArray()).use { assertFalse(Socks5Greeting.greets(it.localPort)) }
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertFalse(Socks5Greeting.greets(closed, timeoutMs = 300))
        assertFalse(Socks5Greeting.greets(0))
    }
}

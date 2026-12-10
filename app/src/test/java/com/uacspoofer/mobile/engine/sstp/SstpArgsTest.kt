package com.uacspoofer.mobile.engine.sstp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SstpArgsTest {
    @Test
    fun buildsSocksOnlyArgsWithDefaults() {
        val srv = SstpServer(id = "vpn.example.net:1423", host = "vpn.example.net", port = 1423)
        val args = SstpArgs.build(srv, SstpSettings(), socksPort = 18123)
        assertEquals(
            listOf(
                "-server", "vpn.example.net",
                "-port", "1423",
                "-user", "vpn",
                "-pass", "vpn",
                "-socks", "127.0.0.1:18123",
                "-http", "",
                "-auth", "auto",
                "-insecure=true",
                "-mtu", "1400",
                "-fingerprint", "chrome",
            ),
            args,
        )
    }

    @Test
    fun includesOptionalHubProxyAndSni() {
        val srv = SstpServer("1.2.3.4:443", "1.2.3.4", 443, "alice", "secret", "vpngate")
        val settings = SstpSettings(
            fingerprint = "firefox",
            upstreamProxy = "socks5://127.0.0.1:10808",
            sni = "-",
            insecure = false,
        )
        val args = SstpArgs.build(srv, settings, socksPort = 19000)
        assertEquals(
            listOf(
                "-server", "1.2.3.4",
                "-port", "443",
                "-user", "alice",
                "-pass", "secret",
                "-socks", "127.0.0.1:19000",
                "-http", "",
                "-auth", "auto",
                "-insecure=false",
                "-mtu", "1400",
                "-hub", "vpngate",
                "-fingerprint", "firefox",
                "-proxy", "socks5://127.0.0.1:10808",
                "-sni", "-",
            ),
            args,
        )
    }

    @Test
    fun rejectsBadFingerprintOrPort() {
        val srv = SstpServer("a:443", "a", 443)
        assertThrows(IllegalArgumentException::class.java) {
            SstpArgs.build(srv, SstpSettings(fingerprint = "invalid"), 18000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SstpArgs.build(srv, SstpSettings(), 0)
        }
    }
}


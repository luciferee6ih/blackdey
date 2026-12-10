package com.uacspoofer.mobile.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProxyHarvestArgsTest {
    @Test
    fun buildsDirectHarvestArgs() {
        assertEquals(
            listOf("-types", "socks5", "-top", "20", "-out", "/cache/proxies.txt", "-c", "50"),
            ProxyHarvestArgs.build("/cache/proxies.txt"),
        )
    }

    @Test
    fun appendsUpstreamWhenConnected() {
        assertEquals(
            listOf(
                "-types", "socks5",
                "-top", "20",
                "-out", "/cache/proxies.txt",
                "-c", "50",
                "-upstream", "socks5://127.0.0.1:10808",
            ),
            ProxyHarvestArgs.build("/cache/proxies.txt", upstreamSocksPort = 10808),
        )
    }

    @Test
    fun rejectsBadPortOrPath() {
        assertThrows(IllegalArgumentException::class.java) {
            ProxyHarvestArgs.build("   ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProxyHarvestArgs.build("/cache/proxies.txt", upstreamSocksPort = 70000)
        }
    }
}


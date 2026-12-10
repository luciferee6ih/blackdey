package com.uacspoofer.mobile.engine.openrung

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OpenRungArgsTest {
    @Test
    fun buildsAutoConnectArgs() {
        val args = OpenRungArgs.buildConnect(
            settings = OpenRungSettings(),
            httpPort = 17890,
            socksPort = 17891,
            stateDir = "/tmp/openrung",
        )
        assertEquals(
            listOf(
                "connect",
                "-http-port", "17890",
                "-socks-port", "17891",
                "-state-dir", "/tmp/openrung",
            ),
            args,
        )
    }

    @Test
    fun buildsConnectWithRelayAndUpstream() {
        val args = OpenRungArgs.buildConnect(
            settings = OpenRungSettings(
                selectedRelay = "arctic-swan",
                upstreamProxy = "socks5://127.0.0.1:10808",
            ),
            httpPort = 17890,
            socksPort = 17891,
            stateDir = "/tmp/openrung",
        )
        assertEquals(
            listOf(
                "connect",
                "-http-port", "17890",
                "-socks-port", "17891",
                "-state-dir", "/tmp/openrung",
                "-proxy", "socks5://127.0.0.1:10808",
                "arctic-swan",
            ),
            args,
        )
    }

    @Test
    fun buildsListArgs() {
        assertEquals(
            listOf("list", "-json", "-state-dir", "/tmp/or", "-limit", "20", "-probe-timeout", "3s"),
            OpenRungArgs.buildList("/tmp/or"),
        )
    }

    @Test
    fun rejectsSamePortsOrBadSelector() {
        assertThrows(IllegalArgumentException::class.java) {
            OpenRungArgs.buildConnect(OpenRungSettings(), 17890, 17890, "/tmp/or")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpenRungArgs.buildConnect(OpenRungSettings(selectedRelay = "-bad"), 17890, 17891, "/tmp/or")
        }
    }
}


package com.uacspoofer.mobile.engine.fluxcore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FluxcoreArgsTest {
    @Test
    fun buildsDefaultAutoArgs() {
        val args = FluxcoreArgs.buildRun(
            settings = FluxcoreSettings(),
            socksPort = 19050,
            httpPort = 19051,
        )
        assertEquals(
            listOf(
                "run",
                "--listen", "127.0.0.1:19050",
                "--http-listen", "127.0.0.1:19051",
                "--auto",
                "--no-upstream",
            ),
            args,
        )
    }

    @Test
    fun buildsStealthWithCountryAndUpstream() {
        val args = FluxcoreArgs.buildRun(
            settings = FluxcoreSettings(
                transport = FluxcoreTransport.STEALTH,
                country = "DE",
                upstreamProxy = "socks5://127.0.0.1:10808",
            ),
            socksPort = 20080,
            httpPort = 20081,
        )
        assertEquals(
            listOf(
                "run",
                "--listen", "127.0.0.1:20080",
                "--http-listen", "127.0.0.1:20081",
                "--stealth",
                "--country", "DE",
                "--upstream", "socks5://127.0.0.1:10808",
            ),
            args,
        )
    }

    @Test
    fun rejectsIdenticalPortsOrBadUpstream() {
        assertThrows(IllegalArgumentException::class.java) {
            FluxcoreArgs.buildRun(FluxcoreSettings(), socksPort = 1080, httpPort = 1080)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FluxcoreArgs.buildRun(
                FluxcoreSettings(upstreamProxy = "--bad"),
                socksPort = 1080,
                httpPort = 1081,
            )
        }
    }

    @Test
    fun buildsIdentityImportArgs() {
        assertEquals(
            listOf("identity", "import", "CVPN-TEST-KEY"),
            FluxcoreArgs.buildIdentityImport("  CVPN-TEST-KEY  "),
        )
    }
}


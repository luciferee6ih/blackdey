package com.uacspoofer.mobile.engine.opera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperaProxyArgsTest {

    private fun flagValue(args: List<String>, flag: String): String? {
        val idx = args.indexOf(flag)
        return if (idx >= 0 && idx + 1 < args.size) args[idx + 1] else null
    }

    @Test
    fun defaultSettingsWithoutUpstreamBuildsSocksArgs() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(),
            bindPort = 18090,
            upstreamSocksPort = null,
        )

        assertTrue(args.contains("-socks-mode"))
        assertEquals("127.0.0.1:18090", flagValue(args, "-bind-address"))
        assertEquals("EU", flagValue(args, "-country"))
        assertEquals("3", flagValue(args, "-init-retries"))
        assertEquals("5s", flagValue(args, "-init-retry-interval"))
        assertEquals("20", flagValue(args, "-verbosity"))
        assertFalse(args.contains("-fake-SNI"))
        assertFalse(args.contains("-api-proxy"))
        assertFalse(args.contains("-proxy"))
    }

    @Test
    fun acceptsAndNormalizesAllValidCountries() {
        for ((input, expected) in listOf("EU" to "EU", "AS" to "AS", "AM" to "AM", " as " to "AS", "am" to "AM")) {
            val args = OperaProxyArgs.build(
                settings = OperaProxySettings(country = input),
                bindPort = 18091,
            )
            assertEquals(expected, flagValue(args, "-country"))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidCountry() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(country = "US"),
            bindPort = 18091,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankCountry() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(country = "  "),
            bindPort = 18091,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsReservedLanSharePort18080() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(),
            bindPort = 18080,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeBindPort() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(),
            bindPort = 0,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeUpstreamPort() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(bootstrapViaUpstream = true),
            bindPort = 18092,
            upstreamSocksPort = 70000,
        )
    }

    @Test
    fun includesFakeSniWhenProvidedAndIgnoresBlank() {
        val withSni = OperaProxyArgs.build(
            settings = OperaProxySettings(fakeSni = " cdn.example.com "),
            bindPort = 18092,
        )
        assertEquals("cdn.example.com", flagValue(withSni, "-fake-SNI"))

        val blankSni = OperaProxyArgs.build(
            settings = OperaProxySettings(fakeSni = "   "),
            bindPort = 18092,
        )
        assertFalse(blankSni.contains("-fake-SNI"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFakeSniWithWhitespace() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(fakeSni = "bad host.com"),
            bindPort = 18092,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFakeSniStartingWithDash() {
        OperaProxyArgs.build(
            settings = OperaProxySettings(fakeSni = "-proxy"),
            bindPort = 18092,
        )
    }

    @Test
    fun upstreamWithBootstrapTruePassesBothApiProxyAndProxy() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(country = "AM", bootstrapViaUpstream = true),
            bindPort = 18095,
            upstreamSocksPort = 10808,
        )

        assertEquals("socks5://127.0.0.1:10808", flagValue(args, "-api-proxy"))
        assertEquals("socks5://127.0.0.1:10808", flagValue(args, "-proxy"))
        assertTrue(args.none { "@" in it })
    }

    @Test
    fun upstreamWithBootstrapFalsePassesProxyOnly() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(country = "AS", bootstrapViaUpstream = false),
            bindPort = 18096,
            upstreamSocksPort = 10809,
        )

        assertFalse(args.contains("-api-proxy"))
        assertEquals("socks5://127.0.0.1:10809", flagValue(args, "-proxy"))
    }

    @Test
    fun noUpstreamOmitsApiProxyEvenWhenBootstrapTrue() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(bootstrapViaUpstream = true),
            bindPort = 18097,
            upstreamSocksPort = null,
        )

        assertFalse(args.contains("-api-proxy"))
        assertFalse(args.contains("-proxy"))
    }
}

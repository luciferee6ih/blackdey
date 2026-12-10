package com.uacspoofer.mobile.engine.opera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperaProxyArgsTest {

    @Test
    fun buildsMinimalLoopbackSocksArgs() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(country = "eu"),
            bindPort = 21080,
        )
        assertEquals(
            listOf(
                "-socks-mode",
                "-bind-address", "127.0.0.1:21080",
                "-country", "EU",
                "-init-retries", "3",
                "-init-retry-interval", "5s",
                "-verbosity", "20",
            ),
            args,
        )
        assertFalse(args.contains("-bootstrap-dns"))
        assertFalse(args.contains("-fake-SNI"))
        assertFalse(args.contains("-proxy"))
    }

    @Test
    fun includesBootstrapDnsFakeSniAndUpstreamProxyWhenSet() {
        val args = OperaProxyArgs.build(
            settings = OperaProxySettings(
                country = "as",
                fakeSni = "example.com",
                bootstrapViaUpstream = true,
                bootstrapDns = "https://1.1.1.1/dns-query",
            ),
            bindPort = 21081,
            upstreamSocksPort = 1820,
        )
        assertTrue(args.containsAll(listOf("-country", "AS")))
        assertTrue(args.containsAll(listOf("-fake-SNI", "example.com")))
        assertTrue(args.containsAll(listOf("-bootstrap-dns", "https://1.1.1.1/dns-query")))
        assertTrue(args.containsAll(listOf("-api-proxy", "socks5://127.0.0.1:1820")))
        assertTrue(args.containsAll(listOf("-proxy", "socks5://127.0.0.1:1820")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForbiddenBindPort() {
        OperaProxyArgs.build(OperaProxySettings(), OperaProxyArgs.FORBIDDEN_BIND_PORT)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidBootstrapDnsStartingWithDash() {
        OperaProxyArgs.build(
            OperaProxySettings(bootstrapDns = "-bad"),
            bindPort = 21082,
        )
    }
}


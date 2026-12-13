package com.uacspoofer.mobile.engine.dnstt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DnsttSettingsTest {
    @Test fun udpAndDotGetDefaultPorts() {
        assertEquals(listOf("-udp", "1.1.1.1:53"), DnsttSettings.resolverArgs("udp:1.1.1.1", null))
        assertEquals(listOf("-udp", "1.1.1.1:5353"), DnsttSettings.resolverArgs("udp:1.1.1.1:5353", null))
        assertEquals(listOf("-dot", "dns.example.com:853"), DnsttSettings.resolverArgs("dot:dns.example.com", null))
        assertEquals(listOf("-dot", "dns.example.com:8853"), DnsttSettings.resolverArgs("dot:dns.example.com:8853", null))
    }

    @Test fun ipv6Resolvers() {
        assertEquals(listOf("-udp", "[2001:db8::1]:53"), DnsttSettings.resolverArgs("udp:2001:db8::1", null))
        assertEquals(listOf("-udp", "[2001:db8::1]:53"), DnsttSettings.resolverArgs("udp:[2001:db8::1]", null))
        assertEquals(listOf("-udp", "[2001:db8::1]:5353"), DnsttSettings.resolverArgs("udp:[2001:db8::1]:5353", null))
        assertEquals(listOf("-udp", "[fe80::1]:53"), DnsttSettings.resolverArgs("", "fe80::1"))
    }

    @Test fun dohAndSystemDns() {
        assertEquals(listOf("-doh", "https://dns.example/dns-query"), DnsttSettings.resolverArgs("https://dns.example/dns-query", null))
        assertEquals(listOf("-udp", "10.0.0.1:53"), DnsttSettings.resolverArgs("", "10.0.0.1"))
        assertNull(DnsttSettings.resolverArgs("", null))
        assertNull(DnsttSettings.resolverArgs("udp:", null))
        assertNull(DnsttSettings.resolverArgs("tcp:1.1.1.1", null))
    }

    @Test fun problemAndArgs() {
        val key = "a".repeat(64)
        assertNull(DnsttSettings.problem("t.example.com", key))
        assertNotNull(DnsttSettings.problem("", key))
        assertNotNull(DnsttSettings.problem("t.example.com", "xyz"))
        assertEquals(
            listOf("-udp", "1.1.1.1:53", "-pubkey", key, "t.example.com", "127.0.0.1:1080"),
            DnsttSettings.args(" t.example.com ", key.uppercase(), listOf("-udp", "1.1.1.1:53"), 1080),
        )
    }
}

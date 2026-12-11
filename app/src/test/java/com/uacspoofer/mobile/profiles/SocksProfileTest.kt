package com.uacspoofer.mobile.profiles

import com.uacspoofer.mobile.mci.MciEdge
import com.uacspoofer.mobile.mci.MciXrayConfigBuilder
import com.uacspoofer.mobile.settings.AdvancedSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SocksProfileTest {
    @Test
    fun parsesPlainSocksLink() {
        val profile = ProfileUriParser.parse("socks://192.168.1.50:18080#Blackdey%20Jump", id = "socks-1")
        assertEquals(ProxyProtocol.SOCKS, profile.protocol)
        assertEquals("192.168.1.50", profile.serverHost)
        assertEquals(18080, profile.serverPort)
        assertEquals("", profile.credential)
        assertEquals("tcp", profile.network)
        assertEquals("none", profile.security)
        assertEquals("", profile.sni)
        assertEquals("", profile.host)
        assertEquals("", profile.path)
        assertEquals("", profile.alpn)
        assertEquals("", profile.fingerprint)
        assertFalse(profile.allowInsecure)
        assertEquals("Blackdey Jump", profile.name)
        assertNull(DirectCompatProfileParser.parse(profile))
        assertNull(DirectCompatProfileParser.parseIdentity(profile))
    }

    @Test
    fun parsesSocks5Alias() {
        val profile = ProfileUriParser.parse("socks5://10.0.0.2:1080#Office", id = "socks-2")
        assertEquals(ProxyProtocol.SOCKS, profile.protocol)
        assertEquals("10.0.0.2", profile.serverHost)
        assertEquals(1080, profile.serverPort)
        assertEquals("Office", profile.name)
        assertEquals("tcp", profile.network)
        assertEquals("none", profile.security)
    }

    @Test
    fun parsesUserPassCredentials() {
        val profile = ProfileUriParser.parse("socks://alice:s3cr3t@proxy.example.com:1080#Auth", id = "socks-3")
        assertEquals(ProxyProtocol.SOCKS, profile.protocol)
        assertEquals("proxy.example.com", profile.serverHost)
        assertEquals(1080, profile.serverPort)
        assertEquals("alice:s3cr3t", profile.credential)
        assertEquals("Auth", profile.name)
    }

    @Test
    fun parsesBase64CredentialsAsWrittenByCommonClients() {
        // "alice:s3cr3t" in UTF-8 base64 is "YWxpY2U6czNjcjN0"
        val profile = ProfileUriParser.parse("socks://YWxpY2U6czNjcjN0@proxy.example.com:1080#Shared", id = "socks-4")
        assertEquals(ProxyProtocol.SOCKS, profile.protocol)
        assertEquals("alice:s3cr3t", profile.credential)
        assertEquals("proxy.example.com", profile.serverHost)
        assertEquals(1080, profile.serverPort)
        assertEquals("Shared", profile.name)
    }

    @Test
    fun rejectsBadPort() {
        val badUris = listOf(
            "socks://192.168.1.50:0#Zero",
            "socks://192.168.1.50:65536#TooHigh",
            "socks5://192.168.1.50:70000#WayTooHigh",
            "socks://192.168.1.50#MissingPort",
        )
        for (uri in badUris) {
            try {
                ProfileUriParser.parse(uri)
                fail("Expected IllegalArgumentException for $uri")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun roundTripsThroughMciXrayConfigBuilderWithoutTlsFinalmaskOrMux() {
        val plain = ProfileUriParser.parse("socks://192.168.1.50:18080#Blackdey%20Jump")
        val plainJson = MciXrayConfigBuilder.build(
            edge = MciEdge(address = plain.serverHost, port = plain.serverPort, role = "jump"),
            settings = AdvancedSettingsData.DEFAULT,
            profile = plain,
            nativeTun = false,
        )
        assertTrue(plainJson.contains("\"protocol\":\"socks\""))
        assertTrue(plainJson.contains("\"address\":\"192.168.1.50\",\"port\":18080"))
        assertTrue(plainJson.contains("\"streamSettings\":{\"network\":\"tcp\",\"security\":\"none\"}"))
        assertFalse(plainJson.contains("\"tlsSettings\""))
        assertFalse(plainJson.contains("\"finalmask\""))
        assertFalse(plainJson.contains("\"mux\""))
        assertFalse(plainJson.contains("\"users\""))

        val authed = ProfileUriParser.parse("socks://alice:s3cr3t@192.168.1.50:18080#Authed")
        val authedJson = MciXrayConfigBuilder.build(
            edge = MciEdge(address = authed.serverHost, port = authed.serverPort, role = "jump"),
            settings = AdvancedSettingsData.DEFAULT,
            profile = authed,
            nativeTun = false,
        )
        assertTrue(authedJson.contains("\"protocol\":\"socks\""))
        assertTrue(authedJson.contains("\"users\":[{\"user\":\"alice\",\"pass\":\"s3cr3t\"}]"))
        assertFalse(authedJson.contains("\"tlsSettings\""))
        assertFalse(authedJson.contains("\"finalmask\""))
        assertFalse(authedJson.contains("\"mux\""))
    }
}

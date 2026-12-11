package com.uacspoofer.mobile.simorgh.servers

import com.uacspoofer.mobile.profiles.ProfileUriParser
import com.uacspoofer.mobile.profiles.ProxyProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ManualConfigTest {
    private val uuid = "5b1c9a5e-1f0e-4c2b-9d9e-2f3c4b5a6d7e"

    @Test fun vlessWsTlsParsesBack() {
        val c = ManualConfig(protocol = "vless", name = "سرور آلمان", address = "de.example.net", port = "443", secret = uuid, transport = "ws", security = "tls", sni = "de.example.net", path = "/ws", hostHeader = "cdn.example.net")
        assertNull(c.problem())
        val p = ProfileUriParser.parse(c.toUri())
        assertEquals(ProxyProtocol.VLESS, p.protocol)
        assertEquals("de.example.net" to 443, FastestRepository.realEndpoint(p))
        assertEquals(uuid, p.credential)
        assertEquals("ws", p.network)
        assertEquals("/ws", p.path)
        assertEquals("cdn.example.net", p.host)
        assertEquals("سرور آلمان", p.name)
    }

    @Test fun vlessRealityVision() {
        val c = ManualConfig(protocol = "vless", address = "1.2.3.4", port = "8443", secret = uuid, transport = "tcp", security = "reality", sni = "www.microsoft.com", publicKey = "Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw", shortId = "ab12", flow = "xtls-rprx-vision")
        val p = ProfileUriParser.parse(c.toUri())
        assertEquals("reality", p.security)
        assertEquals("Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw", p.realityPublicKey)
        assertEquals("ab12", p.realityShortId)
        assertEquals("xtls-rprx-vision", p.flow)
        assertNotNull(ManualConfig(protocol = "vless", address = "a", secret = uuid, security = "reality").problem())
    }

    @Test fun vmessAndTrojanAndSocksParse() {
        val vm = ProfileUriParser.parse(ManualConfig(protocol = "vmess", address = "jp.example.com", port = "443", secret = uuid, transport = "ws", security = "tls", path = "/").toUri())
        assertEquals(ProxyProtocol.VMESS, vm.protocol)
        assertEquals("jp.example.com", FastestRepository.realEndpoint(vm).first)
        val tr = ProfileUriParser.parse(ManualConfig(protocol = "trojan", address = "nl.example.org", port = "443", secret = "p@ss word", transport = "grpc", path = "svc").toUri())
        assertEquals(ProxyProtocol.TROJAN, tr.protocol)
        assertEquals("p@ss word", tr.credential)
        assertEquals("svc", tr.serviceName)
        val so = ProfileUriParser.parse(ManualConfig(protocol = "socks", address = "10.0.0.1", port = "1080", secret = "u", password = "p").toUri())
        assertEquals(ProxyProtocol.SOCKS, so.protocol)
        assertEquals(1080, FastestRepository.realEndpoint(so).second)
    }

    @Test fun shadowsocksLinkIsSip002() {
        val uri = ManualConfig(protocol = "ss", name = "SS", address = "ss.example.com", port = "8388", secret = "pw", method = "aes-256-gcm").toUri()
        assertTrue(uri, uri.startsWith("ss://") && uri.contains("@ss.example.com:8388#SS"))
        val user = uri.removePrefix("ss://").substringBefore('@')
        assertEquals("aes-256-gcm:pw", String(com.uacspoofer.mobile.profiles.Base64Codec.decode(user)))
    }

    @Test fun problemsAreReported() {
        assertNotNull(ManualConfig(address = "").problem())
        assertNotNull(ManualConfig(address = "a.b", port = "70000", secret = uuid).problem())
        assertNotNull(ManualConfig(protocol = "trojan", address = "a.b", secret = "").problem())
        assertNull(ManualConfig(protocol = "socks", address = "a.b", port = "1080").problem())
    }
}

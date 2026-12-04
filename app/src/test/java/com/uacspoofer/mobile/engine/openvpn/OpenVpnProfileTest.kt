package com.uacspoofer.mobile.engine.openvpn

import java.io.File
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpenVpnProfileTest {
    // Placeholders: the parser only checks the PEM markers; the core does the real parsing.
    private val ca = "-----BEGIN CERTIFICATE-----\nTUlJQ0FfcGxhY2Vob2xkZXI=\n-----END CERTIFICATE-----"
    private val cert = "-----BEGIN CERTIFICATE-----\nTUlJQ2VydF9wbGFjZWhvbGRlcg==\n-----END CERTIFICATE-----"
    private val key = "-----BEGIN PRIVATE KEY-----\nTUlJS2V5X3BsYWNlaG9sZGVy\n-----END PRIVATE KEY-----"

    private fun ovpn(remote: String = "198.51.100.7 443", extra: String = "", withCert: Boolean = true) = buildString {
        appendLine("client")
        appendLine("dev tun")
        appendLine("proto tcp")
        appendLine("remote $remote")
        appendLine("cipher AES-128-CBC")
        appendLine("auth SHA1")
        appendLine("nobind")
        if (extra.isNotEmpty()) appendLine(extra)
        appendLine("<ca>"); appendLine(ca); appendLine("</ca>")
        if (withCert) {
            appendLine("<cert>"); appendLine(cert); appendLine("</cert>")
            appendLine("<key>"); appendLine(key); appendLine("</key>")
        }
    }

    private fun csvRow(host: String, cc: String, profile: String) =
        "$host,${host.hashCode() and 0xff}.0.0.1,100,10,1000,Japan,$cc,1,1,1,1,2weeks,op,," +
            Base64.getEncoder().encodeToString(profile.toByteArray())

    @Test
    fun parsesAVpnGateStyleProfile() {
        val p = OpenVpnProfileParser.parse(ovpn(), "test", now = 1L)
        assertEquals("198.51.100.7", p.remoteHost)
        assertEquals(443, p.port)
        assertEquals("tcp", p.proto)
        assertEquals("AES-128-CBC", p.cipher)
        assertEquals("SHA1", p.auth)
        assertEquals("", p.compress)
        assertTrue(p.usesCertificate)
        assertTrue(p.ca.contains("BEGIN CERTIFICATE"))
        val json = p.runtimeJson(1080, "198.51.100.7", 15)
        assertEquals("127.0.0.1:1080", json.getString("socks"))
        assertEquals("tcp", json.getString("proto"))
        assertFalse(p.toString().contains("PRIVATE"))
    }

    @Test
    fun remoteProtoDataCiphersAndCompression() {
        val p = OpenVpnProfileParser.parse(
            ovpn(remote = "vpn.example.org 1194 udp", extra = "data-ciphers CHACHA20-POLY1305:AES-256-GCM\ncomp-lzo no").replace("cipher AES-128-CBC\n", ""),
            null,
        )
        assertEquals("udp", p.proto)
        assertEquals("AES-256-GCM", p.cipher)
        assertEquals("lzo-no", p.compress)
        assertEquals("vpn.example.org", p.name)
    }

    @Test
    fun inlinePasswordProfileWithoutClientCertificate() {
        val text = ovpn(withCert = false, extra = "auth-user-pass") + "<auth-user-pass>\nuser1\nsecret1\n</auth-user-pass>\n"
        val p = OpenVpnProfileParser.parse(text, "pw")
        assertEquals("user1", p.username)
        assertEquals("secret1", p.password)
        assertFalse(p.usesCertificate)
    }

    @Test
    fun refusesWhatTheCoreCannotRun() {
        val bad = listOf(
            ovpn(extra = "tls-auth ta.key 1"),
            ovpn() + "<tls-crypt>\nx\n</tls-crypt>\n",
            ovpn(extra = "cipher BF-CBC").replace("cipher AES-128-CBC\n", ""),
            ovpn(extra = "compress lz4-v2"),
            ovpn(withCert = false),
            ovpn(withCert = false, extra = "auth-user-pass"),
            ovpn().replace("remote 198.51.100.7 443\n", ""),
        )
        bad.forEach { text ->
            try {
                OpenVpnProfileParser.parse(text, null)
                fail("accepted: ${text.lines().take(8)}")
            } catch (_: OpenVpnParseException) {
            }
        }
    }

    @Test
    fun parsesVpnGateCsvWithStableIdsAndSkipsBrokenRows() {
        val csv = buildString {
            appendLine("*vpn_servers")
            appendLine("#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64")
            appendLine(csvRow("public-vpn-1", "JP", ovpn(remote = "203.0.113.1 443")))
            appendLine(csvRow("vol-2", "KR", ovpn(remote = "203.0.113.2 1194", extra = "tls-crypt x")))
            appendLine("broken,row")
            appendLine(csvRow("vol-3", "kr", ovpn(remote = "203.0.113.3 995")))
            appendLine(csvRow("dup-1", "JP", ovpn(remote = "203.0.113.1 443")))
            appendLine("*")
        }
        val list = OpenVpnGateList.parseCsv(csv)
        assertEquals(2, list.size)
        assertTrue(list.all { OpenVpnGateList.isGate(it.id) })
        assertEquals("VPN Gate public-vpn-1", list[0].name)
        assertEquals("JP", list[0].countryCode)
        assertEquals("KR", list[1].countryCode)
        assertEquals(list.map { it.id }, OpenVpnGateList.parseCsv(csv).map { it.id })
    }

    @Test
    fun ownProfilesFirstThenVpnGateBadExitLast() {
        val own = OpenVpnProfileParser.parse(ovpn(remote = "198.51.100.1 1194"), "mine")
        val gate = OpenVpnGateList.parseCsv(
            listOf(
                csvRow("g1", "JP", ovpn(remote = "203.0.113.11 443")),
                csvRow("g2", "JP", ovpn(remote = "203.0.113.12 443")),
                csvRow("g3", "JP", ovpn(remote = "203.0.113.13 443")),
            ).joinToString("\n"),
        )
        val (g1, g2, g3) = gate
        val results = mapOf(
            g1.id to OpenVpnResult(false, null, 1, "timeout"),
            g2.id to OpenVpnResult(false, null, 1, "exit country is IR", "IR", badExit = true),
        )
        val order = OpenVpnConnectionCoordinator.order(OpenVpnLibrary(profiles = listOf(own), gate = gate, results = results))
        assertEquals(listOf(own.id, g3.id, g1.id, g2.id), order.map { it.id })
        assertEquals(3, OpenVpnConnectionCoordinator.order(OpenVpnLibrary(gate = gate)).size)
        assertFalse(OpenVpnLibrary(gate = gate).isEmpty)
        assertTrue(OpenVpnLibrary().isEmpty)
        // A picked profile is tried alone.
        assertEquals(listOf(own.id), OpenVpnConnectionCoordinator.order(OpenVpnLibrary(profiles = listOf(own), selectedId = own.id, gate = gate)).map { it.id })
    }

    @Test
    fun storeRoundTripAndPruning() {
        val own = OpenVpnProfileParser.parse(ovpn(), "mine")
        val lib = OpenVpnLibrary(
            profiles = listOf(own), selectedId = own.id,
            results = mapOf(own.id to OpenVpnResult(true, 120, 5, exitCountry = "JP"), "gate:gone" to OpenVpnResult(false, null, 1)),
        )
        val back = OpenVpnStore.decode(OpenVpnStore.encode(lib))
        assertEquals(own, back.profiles.single())
        assertEquals(own.id, back.selectedId)
        assertEquals(120L, back.results[own.id]?.latencyMs)
        val pruned = OpenVpnStore.pruned(back.results, emptyList())
        assertTrue(own.id in pruned)
        assertFalse("gate:gone" in pruned)
    }

    @Test
    fun rawHttpAnswersAreDecoded() {
        val plain = "HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\n\r\n*vpn_servers\nrow\n"
        assertEquals("*vpn_servers\nrow\n", OpenVpnGateList.parseHttpResponse(plain.toByteArray()))
        val chunked = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n*vpn_\r\n8\r\nservers\n\r\n0\r\n\r\n"
        assertEquals("*vpn_servers\n", OpenVpnGateList.parseHttpResponse(chunked.toByteArray()))
        try {
            OpenVpnGateList.parseHttpResponse("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
            fail("403 accepted")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun shippedVpnGateListParses() {
        val asset = listOf("src/main/assets/vpngate/servers.csv", "app/src/main/assets/vpngate/servers.csv").map(::File).firstOrNull { it.isFile }
            ?: return
        val list = OpenVpnGateList.parseCsv(asset.readText())
        assertTrue("list parsed ${list.size}", list.size >= 50)
        list.forEach { it.runtimeJson(1080, it.remoteHost, 15) }
    }
}

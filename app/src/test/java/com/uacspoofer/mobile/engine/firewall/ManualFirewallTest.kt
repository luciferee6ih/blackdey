package com.uacspoofer.mobile.engine.firewall

import com.uacspoofer.mobile.engine.pow.MasqueOperator
import com.uacspoofer.mobile.engine.pow.MasqueOverrides
import com.uacspoofer.mobile.engine.v2.V2Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only documentation names and addresses (example.com / .org, 192.0.2.0/24, 2001:db8::/32). */
class ManualFirewallTest {
    private val never: () -> MasqueOperator = { throw AssertionError("operator lookup not expected") }

    private fun fw(
        engine: FirewallEngine = FirewallEngine.V2,
        sni: String? = "front.example.com",
        host: String? = null,
        port: Int = 0,
        op: MasqueOperator = MasqueOperator.OTHER,
    ) = FirewallApplied(engine, op, sni, host, port)

    // ---- model ----

    @Test
    fun engineIdsAndKeysAreUnique() {
        assertEquals(FirewallEngine.entries.size, FirewallEngine.entries.map { it.id }.toSet().size)
        assertEquals(FirewallEngine.entries.size, FirewallEngine.entries.map { it.prefKey }.toSet().size)
        assertEquals("fw_v2", FirewallEngine.V2.prefKey)
        assertEquals(FirewallEngine.DNSTT, FirewallEngine.fromId(" DNSTT "))
        assertNull(FirewallEngine.fromId("psiphon"))
        assertEquals(MasqueOverrides.DEFAULT_PORT, FirewallEngine.MASQUE.defaultPort)
    }

    @Test
    fun nothingSetMeansNoOverride() {
        FirewallEngine.entries.forEach { e ->
            assertFalse(ManualFirewall.isSet(e, MasqueOverrides.DEFAULT))
            assertNull(ManualFirewall.applied(e, MasqueOverrides.DEFAULT, never))
        }
    }

    @Test
    fun manualOperatorPicksItsDomainWithoutReadingTheRadio() {
        val o = MasqueOverrides(operator = "mci", sniMci = "a.example.com", sniIrancell = "b.example.com")
        val a = ManualFirewall.applied(FirewallEngine.V2, o, never)!!
        assertEquals(MasqueOperator.MCI, a.operator)
        assertEquals("a.example.com", a.sni)
        assertNull(a.host)
    }

    @Test
    fun automaticOperatorUsesDetectionAndFallsBackToDefaultEntry() {
        val o = MasqueOverrides(sniIrancell = "b.example.com", sniOther = "c.example.com")
        assertEquals("b.example.com", ManualFirewall.applied(FirewallEngine.SSTP, o) { MasqueOperator.IRANCELL }!!.sni)
        assertEquals("c.example.com", ManualFirewall.applied(FirewallEngine.SSTP, o) { MasqueOperator.RIGHTEL }!!.sni)
        // A failing radio read counts as "other".
        assertEquals("c.example.com", ManualFirewall.applied(FirewallEngine.SSTP, o) { error("no radio") }!!.sni)
    }

    @Test
    fun operatorWithoutOwnOrDefaultDomainGivesNull() {
        val o = MasqueOverrides(sniIrancell = "b.example.com")
        assertNull(ManualFirewall.applied(FirewallEngine.OPERA, o) { MasqueOperator.MCI })
    }

    @Test
    fun endpointOnlyDoesNotReadTheRadio() {
        val o = MasqueOverrides(endpointHost = "192.0.2.10", endpointPort = 8443)
        val a = ManualFirewall.applied(FirewallEngine.V2, o, never)!!
        assertNull(a.sni)
        assertEquals("192.0.2.10", a.host)
        assertEquals(8443, a.port)
    }

    @Test
    fun halvesAnEngineCannotTakeAreIgnored() {
        val ep = MasqueOverrides(endpointHost = "192.0.2.10")
        assertNull(ManualFirewall.applied(FirewallEngine.TOR, ep, never))
        assertNull(ManualFirewall.applied(FirewallEngine.SNOWFLAKE, ep, never))
        assertNull(ManualFirewall.applied(FirewallEngine.DIRECT, ep, never))
        val sni = MasqueOverrides(sniOther = "c.example.com")
        assertNull(ManualFirewall.applied(FirewallEngine.DNSTT, sni, never))
        val both = MasqueOverrides(operator = "other", sniOther = "c.example.com", endpointHost = "192.0.2.10")
        val tor = ManualFirewall.applied(FirewallEngine.TOR, both, never)!!
        assertNull(tor.host)
        assertEquals("c.example.com", tor.sni)
        val dnstt = ManualFirewall.applied(FirewallEngine.DNSTT, both, never)!!
        assertNull(dnstt.sni)
        assertEquals("192.0.2.10", dnstt.host)
    }

    @Test
    fun invalidStoredValuesAreDropped() {
        val o = MasqueOverrides(operator = "x", sniOther = "not a domain", endpointHost = "bad host", endpointPort = 70000)
        assertNull(ManualFirewall.applied(FirewallEngine.V2, o, never))
    }

    @Test
    fun storedTextIsTheMasqueFormat() {
        val o: FirewallOverrides = MasqueOverrides(operator = "irancell", sniIrancell = "b.example.com", endpointHost = "2001:db8::1", endpointPort = 443)
        val text = o.encode()
        assertEquals(
            "operator=irancell\nsni_irancell=b.example.com\nsni_mci=\nsni_rightel=\nsni_other=\nhost=2001:db8::1\nport=443",
            text,
        )
        assertEquals(o.validated(), MasqueOverrides.decode(text))
    }

    @Test
    fun logLineNamesTheDomainButNeverTheAddress() {
        val line = fw(host = "192.0.2.10", port = 443, op = MasqueOperator.MCI).logLine()
        assertTrue(line.startsWith("[FW] V2: "))
        assertTrue(line.contains("front.example.com (mci)"))
        assertTrue(line.contains("custom server address"))
        assertFalse(line.contains("192.0.2.10"))
        assertEquals("[FW] DNS tunnel: firewall domain default, custom server address", fw(FirewallEngine.DNSTT, sni = null, host = "192.0.2.1").logLine())
    }

    @Test
    fun hostPortBracketsIpv6AndUsesFallback() {
        assertEquals("192.0.2.1:53", fw(host = "192.0.2.1").hostPort(53))
        assertEquals("[2001:db8::1]:853", fw(host = "2001:db8::1", port = 853).hostPort(53))
        assertEquals("", fw(host = null).hostPort(53))
    }

    // ---- sing-box outbound (V2 JSON imports, Hysteria2/TUIC, Lantern) ----

    @Test
    fun singBoxSetsServerNameOnTls() {
        val o = JSONObject("""{"type":"hysteria2","tag":"p","server":"origin.example.org","server_port":8443,"tls":{"enabled":true,"server_name":"origin.example.org"}}""")
        val out = ManualFirewallInject.singBoxOutbound(o, fw())
        assertEquals("front.example.com", out.getJSONObject("tls").getString("server_name"))
        assertEquals("origin.example.org", out.getString("server"))
        assertEquals("origin.example.org", o.getJSONObject("tls").getString("server_name")) // input untouched
    }

    @Test
    fun singBoxLeavesRealityAndPlainOutbounds() {
        val reality = JSONObject("""{"type":"vless","server":"s.example.org","server_port":443,"tls":{"enabled":true,"server_name":"r.example.org","reality":{"enabled":true}}}""")
        assertEquals("r.example.org", ManualFirewallInject.singBoxOutbound(reality, fw()).getJSONObject("tls").getString("server_name"))
        val off = JSONObject("""{"type":"vmess","server":"s.example.org","tls":{"enabled":false}}""")
        assertFalse(ManualFirewallInject.singBoxOutbound(off, fw()).getJSONObject("tls").has("server_name"))
        val plain = JSONObject("""{"type":"shadowsocks","server":"s.example.org","server_port":8388}""")
        assertFalse(ManualFirewallInject.singBoxOutbound(plain, fw()).has("tls"))
    }

    @Test
    fun singBoxEndpointReplacesServerAndOptionalPort() {
        val o = JSONObject("""{"type":"tuic","server":"s.example.org","server_port":9443,"tls":{"enabled":true}}""")
        val keep = ManualFirewallInject.singBoxOutbound(o, fw(sni = null, host = "192.0.2.5"))
        assertEquals("192.0.2.5", keep.getString("server"))
        assertEquals(9443, keep.getInt("server_port"))
        assertFalse(keep.getJSONObject("tls").has("server_name"))
        val moved = ManualFirewallInject.singBoxOutbound(o, fw(sni = null, host = "2001:db8::5", port = 443))
        assertEquals("2001:db8::5", moved.getString("server"))
        assertEquals(443, moved.getInt("server_port"))
        val noServer = JSONObject("""{"type":"selector","outbounds":["a"]}""")
        assertFalse(ManualFirewallInject.singBoxOutbound(noServer, fw(host = "192.0.2.5")).has("server"))
    }

    // ---- Clash / mihomo proxy (V2 links) ----

    @Test
    fun clashVlessTlsGetsServername() {
        val p = JSONObject("""{"type":"vless","server":"s.example.org","port":443,"tls":true,"servername":"old.example.org"}""")
        val out = ManualFirewallInject.clashProxy(p, fw())
        assertEquals("front.example.com", out.getString("servername"))
        assertFalse(out.has("sni"))
    }

    @Test
    fun clashTlsFlagAsStringOrNumber() {
        assertTrue(ManualFirewallInject.clashUsesTls(JSONObject("""{"type":"vmess","tls":"true"}""")))
        assertTrue(ManualFirewallInject.clashUsesTls(JSONObject("""{"type":"vmess","tls":1}""")))
        assertFalse(ManualFirewallInject.clashUsesTls(JSONObject("""{"type":"vmess","tls":false}""")))
        assertFalse(ManualFirewallInject.clashUsesTls(JSONObject("""{"type":"ss"}""")))
    }

    @Test
    fun clashLeavesNonTlsRealityAndSniLessTuic() {
        val plain = JSONObject("""{"type":"vless","server":"s.example.org","port":80}""")
        assertFalse(ManualFirewallInject.clashProxy(plain, fw()).has("servername"))
        val reality = JSONObject("""{"type":"vless","server":"s.example.org","port":443,"tls":true,"servername":"r.example.org","reality-opts":{"public-key":"k"}}""")
        assertEquals("r.example.org", ManualFirewallInject.clashProxy(reality, fw()).getString("servername"))
        val tuic = JSONObject("""{"type":"tuic","server":"s.example.org","port":443,"disable-sni":true}""")
        assertFalse(ManualFirewallInject.clashProxy(tuic, fw()).has("sni"))
    }

    @Test
    fun clashTrojanAndQuicGetSniAndBothKeysStayInStep() {
        listOf("trojan", "hysteria2", "tuic", "anytls", "juicity", "naive", "hysteria").forEach { t ->
            assertEquals(t, "front.example.com", ManualFirewallInject.clashProxy(JSONObject("""{"type":"$t","server":"s.example.org","port":443}"""), fw()).getString("sni"))
        }
        val both = JSONObject("""{"type":"vmess","tls":true,"servername":"a.example.org","sni":"b.example.org"}""")
        val out = ManualFirewallInject.clashProxy(both, fw())
        assertEquals("front.example.com", out.getString("servername"))
        assertEquals("front.example.com", out.getString("sni"))
    }

    @Test
    fun clashEndpointReplacesServerAndPort() {
        val p = JSONObject("""{"type":"ss","server":"s.example.org","port":8388,"cipher":"aes-128-gcm","password":"x"}""")
        val keep = ManualFirewallInject.clashProxy(p, fw(sni = null, host = "192.0.2.7"))
        assertEquals("192.0.2.7", keep.getString("server"))
        assertEquals(8388, keep.getInt("port"))
        assertEquals(2053, ManualFirewallInject.clashProxy(p, fw(sni = null, host = "192.0.2.7", port = 2053)).getInt("port"))
        assertEquals("s.example.org", p.getString("server"))
    }

    @Test
    fun v2NodeCarriesTheAddressForEveryCore() {
        val proxy = JSONObject("""{"type":"juicity","server":"s.example.org","port":443,"uuid":"u","password":"p"}""")
        val node = V2Node("id1", "n", "juicity", "s.example.org", 443, proxy = proxy)
        val out = ManualFirewallInject.v2Node(node, fw(host = "192.0.2.9", port = 8443))
        assertEquals("192.0.2.9", out.server)
        assertEquals(8443, out.port)
        assertEquals("192.0.2.9", out.proxy!!.getString("server"))
        assertEquals("front.example.com", out.proxy!!.getString("sni"))
        assertEquals("id1", out.id)

        val box = JSONObject("""{"type":"trojan","tag":"t","server":"s.example.org","server_port":443,"tls":{"enabled":true}}""")
        val boxNode = V2Node("id2", "b", "trojan", "s.example.org", 443, box = box)
        val boxOut = ManualFirewallInject.v2Node(boxNode, fw())
        assertEquals("front.example.com", boxOut.box!!.getJSONObject("tls").getString("server_name"))
        assertEquals("s.example.org", boxOut.server)
        assertEquals(443, boxOut.port)
    }

    // ---- Tor WebTunnel / Snowflake bridge lines ----

    @Test
    fun webTunnelLineAddsOrReplacesServername() {
        val line = "webtunnel 192.0.2.3:443 0123456789ABCDEF0123456789ABCDEF01234567 url=https://bridge.example.org/path ver=0.0.1"
        assertEquals("$line servername=front.example.com", ManualFirewallInject.webTunnelLine(line, "front.example.com"))
        val again = ManualFirewallInject.webTunnelLine("$line servername=old.example.org", "front.example.com")
        assertEquals("$line servername=front.example.com", again)
        val v6 = "webtunnel [2001:db8::3]:443 0123456789ABCDEF0123456789ABCDEF01234567 url=https://bridge.example.org/p"
        assertTrue(ManualFirewallInject.webTunnelLine(v6, "front.example.com").startsWith("webtunnel [2001:db8::3]:443 "))
    }

    @Test
    fun snowflakeLineReplacesFrontsAndDropsOldFront() {
        val line = "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://broker.example.org/ fronts=a.example.org,b.example.org ice=stun:stun.example.org:3478"
        val out = ManualFirewallInject.snowflakeLine(line, "front.example.com")
        assertTrue(out.contains(" fronts=front.example.com "))
        assertFalse(out.contains("a.example.org"))
        assertTrue(out.endsWith("ice=stun:stun.example.org:3478"))
        val old = "snowflake 192.0.2.3:80 FP url=https://broker.example.org/ front=a.example.org"
        assertEquals("snowflake 192.0.2.3:80 FP url=https://broker.example.org/ fronts=front.example.com", ManualFirewallInject.snowflakeLine(old, "front.example.com"))
    }

    // ---- DNS tunnel resolver ----

    @Test
    fun dnsttResolverKeepsTheScheme() {
        val a = fw(FirewallEngine.DNSTT, sni = null, host = "192.0.2.53")
        assertEquals("udp:192.0.2.53:53", ManualFirewallInject.dnsttResolver("", a))
        assertEquals("udp:192.0.2.53:53", ManualFirewallInject.dnsttResolver("udp:198.51.100.1:53", a))
        assertEquals("dot:192.0.2.53:853", ManualFirewallInject.dnsttResolver("dot:dns.example.org", a))
        assertEquals("https://192.0.2.53/dns-query", ManualFirewallInject.dnsttResolver("https://dns.example.org/dns-query", a))
        assertEquals("https://192.0.2.53/dns-query", ManualFirewallInject.dnsttResolver("https://dns.example.org", a))
        val p = fw(FirewallEngine.DNSTT, sni = null, host = "2001:db8::53", port = 5353)
        assertEquals("udp:[2001:db8::53]:5353", ManualFirewallInject.dnsttResolver("", p))
        assertEquals("https://[2001:db8::53]:5353/q", ManualFirewallInject.dnsttResolver("https://dns.example.org/q", p))
        assertEquals("https://[2001:db8::53]/q", ManualFirewallInject.dnsttResolver("https://dns.example.org/q", fw(FirewallEngine.DNSTT, sni = null, host = "2001:db8::53")))
        assertEquals("dot:x", ManualFirewallInject.dnsttResolver("dot:x", fw(FirewallEngine.DNSTT, sni = null, host = null)))
    }

    // ---- opera-proxy / sstp-proxy / Cloudflare / DIRECT ----

    @Test
    fun operaArgsSetFakeSniAndOverrideAddress() {
        val base = listOf("-socks-mode", "-bind-address", "127.0.0.1:1080", "-fake-SNI", "old.example.org")
        val out = ManualFirewallInject.operaArgs(base, fw(FirewallEngine.OPERA, host = "192.0.2.8"))
        assertEquals(listOf("-socks-mode", "-bind-address", "127.0.0.1:1080", "-fake-SNI", "front.example.com", "-override-proxy-address", "192.0.2.8:443"), out)
        val v6 = ManualFirewallInject.operaArgs(listOf("-socks-mode"), fw(FirewallEngine.OPERA, sni = null, host = "2001:db8::8", port = 8443))
        assertEquals(listOf("-socks-mode", "-override-proxy-address", "[2001:db8::8]:8443"), v6)
        assertEquals(listOf("-socks-mode", "-fake-SNI", "front.example.com"), ManualFirewallInject.operaArgs(listOf("-socks-mode"), fw(FirewallEngine.OPERA)))
    }

    @Test
    fun setFlagReplacesOrAppends() {
        assertEquals(listOf("-a", "2"), ManualFirewallInject.setFlag(listOf("-a", "1"), "-a", "2"))
        assertEquals(listOf("-b", "-a", "2"), ManualFirewallInject.setFlag(listOf("-b"), "-a", "2"))
        assertEquals(listOf("-a", "-a", "2"), ManualFirewallInject.setFlag(listOf("-a"), "-a", "2")) // dangling flag: append
    }

    @Test
    fun sstpTakesSniAndAddress() {
        assertEquals(Triple("vpn.example.org", 443, "front.example.com"), ManualFirewallInject.sstp("vpn.example.org", 443, null, fw(FirewallEngine.SSTP)))
        assertEquals(Triple("192.0.2.4", 443, "own.example.org"), ManualFirewallInject.sstp("vpn.example.org", 443, "own.example.org", fw(FirewallEngine.SSTP, sni = null, host = "192.0.2.4")))
        assertEquals(Triple("192.0.2.4", 992, "front.example.com"), ManualFirewallInject.sstp("vpn.example.org", 443, null, fw(FirewallEngine.SSTP, host = "192.0.2.4", port = 992)))
    }

    @Test
    fun cloudflareUsesAddressAsOnlyCleanIpAndHttpsPortsOnly() {
        val https = listOf(443, 8443, 2053, 2083, 2087, 2096)
        val (sni, ips, ports) = ManualFirewallInject.cloudflare("", listOf("192.0.2.20", "192.0.2.21"), listOf(443), https, fw(FirewallEngine.CLOUDFLARE, host = "192.0.2.30", port = 8443))
        assertEquals("front.example.com", sni)
        assertEquals(listOf("192.0.2.30"), ips)
        assertEquals(listOf(8443), ports)
        val odd = ManualFirewallInject.cloudflare("own.example.org", listOf("192.0.2.20"), listOf(443, 2053), https, fw(FirewallEngine.CLOUDFLARE, sni = null, host = "192.0.2.30", port = 8080))
        assertEquals(Triple("own.example.org", listOf("192.0.2.30"), listOf(443, 2053)), odd)
    }

    @Test
    fun directJsonGetsConnectSni() {
        val base = """{"protocol":"masque","masque_transport":"h2"}"""
        val out = JSONObject(ManualFirewallInject.directJson(base, fw(FirewallEngine.DIRECT, sni = "Front.Example.com")))
        assertEquals("front.example.com", out.getString("connect_sni"))
        assertEquals("masque", out.getString("protocol"))
        assertEquals(base, ManualFirewallInject.directJson(base, fw(FirewallEngine.DIRECT, sni = null)))
        assertNotNull(JSONObject(ManualFirewallInject.directJson(base, fw(FirewallEngine.DIRECT))))
    }
}

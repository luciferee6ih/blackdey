package com.uacspoofer.mobile.engine.v2

import java.io.File
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Clash / mihomo YAML, sing-box JSON, base64 subscriptions, WireGuard .conf, and the run configs built from them. */
class V2ProfilesTest {
    private val clashYaml = """
        # a Clash.Meta subscription
        mixed-port: 7890
        proxies:
          - {name: "flow ss", type: ss, server: fs.example.com, port: 8388, cipher: aes-128-gcm, password: "p:w#1"}
          - name: block-vmess
            type: vmess
            server: bv.example.com
            port: 443
            uuid: a3482e88-686a-4a58-8126-99c9df64b7bf
            alterId: 0
            cipher: auto
            tls: true
            servername: bv.example.com
            network: ws
            ws-opts:
              path: /path
              headers:
                Host: bv.example.com
          - name: mieru-1
            type: mieru
            server: mi.example.com
            port: 2999
            transport: TCP
            username: user
            password: pass
            multiplexing: MULTIPLEXING_LOW
          - name: snell-1
            type: snell
            server: sn.example.com
            port: 44046
            psk: yourpsk
            version: 4
            obfs-opts: {mode: http, host: bing.com}
          - name: hy2
            type: hysteria2
            server: hy.example.com
            port: 443
            ports: 443,20000-30000
            password: pw
            sni: hy.example.com
            skip-cert-verify: true
          - name: wg-awg
            type: wireguard
            server: wg.example.com
            port: 51820
            ip: 172.16.0.2
            private-key: yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=
            public-key: xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=
            udp: true
            amnezia-wg-option: {jc: 5, jmin: 50, jmax: 1000}
          - name: unknown
            type: made-up
            server: u.example.com
            port: 1
        proxy-groups:
          - name: g
            type: select
            proxies: [flow ss, block-vmess]
        rules:
          - MATCH,g
    """.trimIndent()

    @Test fun clashYaml() {
        val r = V2Profiles.parseImport(clashYaml)
        assertEquals(6, r.entries.size)
        assertEquals(1, r.skipped)
        val nodes = r.entries.mapIndexed { i, (text, name) -> V2Profiles.nodeOf("id$i", name, text)!! }
        assertEquals("flow ss", nodes[0].name)
        assertEquals("p:w#1", nodes[0].proxy!!.getString("password"))
        assertEquals(8388, nodes[0].port)
        assertEquals("/path", nodes[1].proxy!!.getJSONObject("ws-opts").getString("path"))
        assertEquals("bv.example.com", nodes[1].proxy!!.getJSONObject("ws-opts").getJSONObject("headers").getString("Host"))
        assertEquals(V2Core.BOX, V2Cores.anyCore(nodes[1]))
        assertEquals(V2Core.META, V2Cores.anyCore(nodes[2]))
        assertEquals(V2Core.META, V2Cores.anyCore(nodes[3]))
        assertEquals("bing.com", nodes[3].proxy!!.getJSONObject("obfs-opts").getString("host"))
        assertEquals(V2Core.BOX, V2Cores.anyCore(nodes[4]))
        // AmneziaWG options keep the config on mihomo.
        assertEquals(V2Core.META, V2Cores.anyCore(nodes[5]))
        val box = V2SingBox.convert(nodes[4].proxy!!, "n0")!!.main
        assertEquals(2, box.getJSONArray("server_ports").length())
    }

    @Test fun yamlScalarsAndBlockText() {
        val y = V2Yaml.parse(
            """
            proxies:
              - name: 'it''s'
                type: ssh
                server: s.example.com
                port: 22
                username: root
                private-key: |
                  -----BEGIN OPENSSH PRIVATE KEY-----
                  AAAA
                  -----END OPENSSH PRIVATE KEY-----
                short-id: 0123
            """.trimIndent(),
        ) as Map<*, *>
        val p = (y["proxies"] as List<*>)[0] as Map<*, *>
        assertEquals("it's", p["name"])
        assertEquals(22L, p["port"])
        assertEquals("0123", p["short-id"])
        assertTrue((p["private-key"] as String).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA"))
    }

    private val singBoxJson = """
        {
          "log": {"level": "info"},
          "inbounds": [{"type": "tun", "tag": "tun-in"}],
          "outbounds": [
            {"type": "selector", "tag": "select", "outbounds": ["ss-a", "vless-b"]},
            {"type": "shadowsocks", "tag": "ss-a", "detour": "stls-a", "method": "2022-blake3-aes-128-gcm", "password": "ZmFrZS1rZXktMTZieXRlcw=="},
            {"type": "shadowtls", "tag": "stls-a", "server": "st.example.com", "server_port": 443, "version": 3, "password": "x", "tls": {"enabled": true, "server_name": "cloud.example.org"}},
            {"type": "vless", "tag": "vless-b", "server": "vb.example.com", "server_port": 443, "uuid": "a3482e88-686a-4a58-8126-99c9df64b7bf", "tls": {"enabled": true, "server_name": "vb.example.com"}},
            {"type": "direct", "tag": "direct"}
          ],
          "endpoints": [
            {"type": "wireguard", "tag": "wg-ep", "address": ["10.0.0.2/32"], "private_key": "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=",
             "peers": [{"address": "wg.example.com", "port": 51820, "public_key": "xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=", "allowed_ips": ["0.0.0.0/0"]}]}
          ]
        }
    """.trimIndent()

    @Test fun singBoxJsonImport() {
        val r = V2Profiles.parseImport(singBoxJson)
        // ss (with its shadowtls detour), vless, and the WireGuard endpoint; the shadowtls is not its own entry.
        assertEquals(3, r.entries.size)
        val ss = V2Profiles.nodeOf("a", "", r.entries[0].first)!!
        assertEquals("shadowsocks", ss.type)
        assertEquals(1, ss.boxDeps.size)
        val out = V2Config.boxOut(ss, "n3", naive = false)!!
        assertEquals("n3-d0", out.main.getString("detour"))
        assertEquals("n3-d0", out.extra.single().getString("tag"))
        val wg = V2Profiles.nodeOf("c", "", r.entries[2].first)!!
        assertEquals("wg.example.com", wg.server)
        assertTrue(V2Config.boxOut(wg, "n1", naive = false)!!.endpoint)
    }

    @Test fun base64Subscription() {
        val body = listOf(
            "vless://a3482e88-686a-4a58-8126-99c9df64b7bf@s1.example.com:443?security=tls&type=ws&path=%2F#one",
            "hysteria2://pw@s2.example.com:443#two",
            "vless://bad@:0?type=kcp#bad",
        ).joinToString("\n")
        val r = V2Profiles.parseImport(Base64.getEncoder().encodeToString(body.toByteArray()))
        assertEquals(2, r.entries.size)
        assertEquals(1, r.skipped)
        assertEquals("one", r.entries[0].second)
        assertNotNull(r.note)
    }

    @Test fun wireguardConf() {
        val conf = """
            [Interface]
            PrivateKey = yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=
            Address = 10.8.0.2/32, fd00::2/128
            DNS = 1.1.1.1
            MTU = 1280

            [Peer]
            PublicKey = xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=
            PresharedKey = FpCyhws9cxwWoV4xELtfJvjJN+zQVRPISllRWgeopVE=
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = [2001:db8::1]:51820
            PersistentKeepalive = 25
        """.trimIndent()
        val r = V2Profiles.parseImport(conf, "home.conf")
        assertEquals(1, r.entries.size)
        val n = V2Profiles.nodeOf("w", r.entries[0].second, r.entries[0].first)!!
        assertEquals("home", n.name)
        assertEquals("2001:db8::1", n.server)
        val e = V2SingBox.convert(n.proxy!!, "n0")!!.main
        assertEquals(2, e.getJSONArray("address").length())
        assertEquals(25, e.getJSONArray("peers").getJSONObject(0).getInt("persistent_keepalive_interval"))
    }

    private fun sampleNodes(): List<V2Node> {
        val links = listOf(
            "vless://d342d11e-d424-4583-b36e-524ab1f0afa4@a.example.com:443?flow=xtls-rprx-vision&security=reality&sni=www.microsoft.com&fp=chrome&pbk=SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc&sid=6ba85179e30d4fc2#r",
            "vless://a3482e88-686a-4a58-8126-99c9df64b7bf@b.example.com:443?type=ws&security=tls&path=%2Fws%3Fed%3D2048&host=cdn.example.com&sni=cdn.example.com#ws",
            "vless://a3482e88-686a-4a58-8126-99c9df64b7bf@g.example.com:443?type=grpc&serviceName=grpcsvc&security=tls#grpc",
            "vless://a3482e88-686a-4a58-8126-99c9df64b7bf@u.example.com:80?type=httpupgrade&path=%2Fup&host=h.example.com#hu",
            "vless://a3482e88-686a-4a58-8126-99c9df64b7bf@x.example.com:443?type=xhttp&path=%2Fx&mode=packet-up&security=tls&sni=x.example.com#xhttp",
            "vmess://a3482e88-686a-4a58-8126-99c9df64b7bf@vu.example.com:8080?type=tcp#vm",
            "trojan://pw@t.example.com:443?sni=t.example.com#tr",
            "ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ=@s.example.com:8388#ss",
            "ss://2022-blake3-aes-128-gcm:ZmFrZS1rZXktMTZieXRlcw%3D%3D@s2.example.com:443#ss22",
            "ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ=@st.example.com:443/?plugin=shadow-tls%3Bhost%3Dcloud.example.org%3Bpassword%3Dstlspw%3Bversion%3D3#stls",
            "ssr://c3NyLmV4YW1wbGUuY29tOjg0NDM6YXV0aF9hZXMxMjhfbWQ1OmFlcy0yNTYtY2ZiOnRsczEuMl90aWNrZXRfYXV0aDpjM055Y0dGemN3Lz9vYmZzcGFyYW09WW1sdVp5NWpiMjAmcmVtYXJrcz1VMU5TSU5pcTJMUFlxZw",
            "hysteria://h1.example.com:443?protocol=udp&auth=secret&peer=h1.example.com&upmbps=20&downmbps=100#hy1",
            "hy2://pw@h3.example.com:443,20000-30000/?sni=h3.example.com&obfs=salamander&obfs-password=x#hop",
            "tuic://c1e6dbe2-f417-4890-994c-9ee15b926597:pw@tu.example.com:443?congestion_control=bbr&alpn=h3#tuic",
            "wireguard://yAnz5TF%2BlXXJte14tji3zlMNq%2Bhd2rYUIgJBgB3fBmk%3D@wg.example.com:51820?publickey=xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg%3D&address=10.0.0.2%2F32&reserved=1,2,3#wg",
            "anytls://pw@at.example.com:443?sni=at.example.com#anytls",
            "naive+https://user:pass@n.example.com:443#naive",
            "mierus://baozi:manlianpenfen@m.example.com?multiplexing=MULTIPLEXING_HIGH&port=6666&protocol=TCP",
            "socks5://user:pass@so.example.com:1080#socks",
            "http://user:pass@hp.example.com:8080#http",
            "ssh://root:pw@ssh.example.com:22#ssh",
            "juicity://c1e6dbe2-f417-4890-994c-9ee15b926597:pw@j.example.com:443?congestion_control=bbr&sni=j.example.com#j",
        )
        return links.mapIndexed { i, l -> V2Links.parseOrThrow(l, "id$i") } +
            V2Profiles.parseImport(clashYaml).entries.mapIndexed { i, (t, n) -> V2Profiles.nodeOf("c$i", n, t)!! }
    }

    @Test fun runConfigEveryProtocol() {
        var port = 30000
        val settings = V2Settings(fragment = V2Settings.FRAGMENT_TLS, mux = "h2mux", dns = "https://1.1.1.1/dns-query", iranDirect = true)
        val nodes = sampleNodes()
        val plan = V2Config.build(nodes, settings, V2Caps.ALL.copy(naive = false), entryPort = 10808, group = true, freePort = { port++ }, iranRuleSet = "/data/ir.json")
        val box = JSONObject(plan.box)
        // Naive is skipped without the cronet build; everything else runs.
        assertEquals(listOf("naive"), plan.skipped.map { it.type })
        assertEquals(nodes.size - 1, plan.tags.size)
        val outs = box.getJSONArray("outbounds")
        val auto = (0 until outs.length()).map { outs.getJSONObject(it) }.first { it.getString("tag") == V2Config.AUTO_TAG }
        assertEquals("urltest", auto.getString("type"))
        assertEquals(plan.tags.size, auto.getJSONArray("outbounds").length())
        assertEquals("auto", box.getJSONObject("route").getString("final"))
        assertEquals("custom", box.getJSONObject("route").getString("default_domain_resolver"))
        assertEquals("https", box.getJSONObject("dns").getJSONArray("servers").getJSONObject(1).getString("type"))
        assertEquals(10808, box.getJSONArray("inbounds").getJSONObject(0).getInt("listen_port"))
        assertTrue(box.has("endpoints"))
        // mihomo carries XHTTP, SSR, Mieru, the Clash Mieru / Snell / AmneziaWG; juicity-client the Juicity link.
        val meta = JSONObject(plan.meta!!)
        assertEquals(6, meta.getJSONArray("proxies").length())
        assertEquals(6, meta.getJSONArray("listeners").length())
        assertEquals(1, plan.juicity.size)
        assertEquals(7, plan.helperPorts.size)
        dump("v2-run-box.json", plan.box)
        dump("v2-run-meta.yaml", plan.meta)
    }

    @Test fun testConfigHasInboundPerNode() {
        var port = 31000
        val nodes = sampleNodes().filter { V2Cores.anyCore(it) == V2Core.BOX && it.type != "naive" }
        val ports = nodes.associate { it.id to port++ }
        val plan = V2Config.build(nodes, V2Settings(iranDirect = false), V2Caps.ALL, entryPort = null, group = false, freePort = { port++ }, testPorts = ports)
        val box = JSONObject(plan.box)
        assertEquals(nodes.size, box.getJSONArray("inbounds").length())
        val rules = box.getJSONObject("route").getJSONArray("rules")
        assertEquals("n0", rules.getJSONObject(0).getString("outbound"))
        assertEquals("direct", box.getJSONObject("route").getString("final"))
        assertFalse(box.getJSONObject("route").has("rule_set"))
        assertNull(plan.meta)
        dump("v2-test-box.json", plan.box)
    }

    @Test fun singleNodeNoGroupAndDnsForms() {
        val n = V2Links.parseOrThrow("trojan://pw@t.example.com:443#tr", "x")
        val plan = V2Config.build(listOf(n), V2Settings(), V2Caps.ALL, 1080, group = true, freePort = { 1 })
        assertEquals("n0", JSONObject(plan.box).getJSONObject("route").getString("final"))
        assertEquals("tls", V2Config.dnsServer("tls://dns.google", "c")!!.getString("type"))
        assertEquals("local", V2Config.dnsServer("tls://dns.google", "c")!!.getString("domain_resolver"))
        assertEquals("udp", V2Config.dnsServer("8.8.8.8", "c")!!.getString("type"))
        assertEquals(5353, V2Config.dnsServer("udp://9.9.9.9:5353", "c")!!.getInt("server_port"))
        assertEquals("/q", V2Config.dnsServer("https://dns.example.com/q", "c")!!.getString("path"))
        assertNull(V2Config.dnsServer("", "c"))
    }

    @Test fun settingsRoundTrip() {
        val s = V2Settings(autoSelect = false, selectedId = "abc", fragment = V2Settings.FRAGMENT_RECORD, fragmentDelayMs = 200, noise = true,
            mux = "smux", muxConnections = 8, muxPadding = true, dns = "tls://1.1.1.1", iranDirect = false,
            subscriptions = listOf("https://sub.example.com/a"))
        assertEquals(s, V2Settings.from(s.toFields()))
        assertEquals(V2Settings(), V2Settings.from(emptyMap()))
    }

    /** Writes a built config to build/v2-configs (checked against the real cores by hand: sing-box check, mihomo -t). */
    private fun dump(name: String, text: String?) {
        if (text == null) return
        val dir = File("build/v2-configs").apply { mkdirs() }
        File(dir, name).writeText(text)
    }
}

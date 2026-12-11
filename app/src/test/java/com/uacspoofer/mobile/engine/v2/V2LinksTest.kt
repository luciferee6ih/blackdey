package com.uacspoofer.mobile.engine.v2

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every link form the V2 engine reads, with real-format samples and fake hosts / keys. */
class V2LinksTest {
    private fun node(link: String): V2Node = V2Links.parseOrThrow(link, "t")
    private fun box(link: String, naive: Boolean = true): JSONObject = V2SingBox.convert(node(link).proxy!!, "n0", naive)!!.main

    @Test fun vlessReality() {
        val link = "vless://d342d11e-d424-4583-b36e-524ab1f0afa4@a.example.com:443?encryption=none&flow=xtls-rprx-vision&security=reality" +
            "&sni=www.microsoft.com&fp=chrome&pbk=SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc&sid=6ba85179e30d4fc2&type=tcp#Reality%20DE"
        val n = node(link)
        assertEquals("Reality DE", n.name)
        assertEquals("vless", n.type)
        assertEquals(443, n.port)
        val o = box(link)
        assertEquals("vless", o.getString("type"))
        assertEquals("xtls-rprx-vision", o.getString("flow"))
        val tls = o.getJSONObject("tls")
        assertEquals("www.microsoft.com", tls.getString("server_name"))
        assertEquals("SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc", tls.getJSONObject("reality").getString("public_key"))
        assertEquals("6ba85179e30d4fc2", tls.getJSONObject("reality").getString("short_id"))
        assertEquals("chrome", tls.getJSONObject("utls").getString("fingerprint"))
        assertFalse(o.has("transport"))
        assertEquals(V2Core.BOX, V2Cores.anyCore(n))
    }

    @Test fun vlessWsEarlyData() {
        val o = box("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@b.example.com:443?type=ws&security=tls&path=%2Fws%3Fed%3D2048&host=cdn.example.com&sni=cdn.example.com#ws")
        val t = o.getJSONObject("transport")
        assertEquals("ws", t.getString("type"))
        assertEquals("/ws", t.getString("path"))
        assertEquals(2048, t.getInt("max_early_data"))
        assertEquals("Sec-WebSocket-Protocol", t.getString("early_data_header_name"))
        assertEquals("cdn.example.com", t.getJSONObject("headers").getString("Host"))
        assertTrue(o.getJSONObject("tls").getBoolean("enabled"))
    }

    @Test fun vlessGrpcHttpUpgradeH2() {
        val g = box("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@g.example.com:443?type=grpc&serviceName=grpcsvc&security=tls&sni=g.example.com#grpc")
        assertEquals("grpc", g.getJSONObject("transport").getString("type"))
        assertEquals("grpcsvc", g.getJSONObject("transport").getString("service_name"))
        val u = box("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@u.example.com:80?type=httpupgrade&path=%2Fup&host=h.example.com#hu")
        assertEquals("httpupgrade", u.getJSONObject("transport").getString("type"))
        assertEquals("h.example.com", u.getJSONObject("transport").getString("host"))
        assertFalse(u.has("tls"))
        val h = box("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@h2.example.com:443?type=h2&path=%2Fh2&host=h2.example.com&security=tls#h2")
        assertEquals("http", h.getJSONObject("transport").getString("type"))
    }

    @Test fun vlessXhttpGoesToMihomo() {
        val n = node("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@x.example.com:443?type=xhttp&path=%2Fx&mode=packet-up&security=tls&sni=x.example.com#xhttp")
        assertEquals("xhttp", n.proxy!!.getString("network"))
        assertEquals("packet-up", n.proxy!!.getJSONObject("xhttp-opts").getString("mode"))
        assertNull(V2SingBox.convert(n.proxy!!, "n0"))
        assertEquals(V2Core.META, V2Cores.anyCore(n))
        // splithttp is the old name of xhttp.
        assertEquals("xhttp", node("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@x.example.com:443?type=splithttp&security=tls#s").proxy!!.getString("network"))
    }

    @Test fun vmessBase64Json() {
        val link = "vmess://eyJ2IjogIjIiLCAicHMiOiAidm0gd3MiLCAiYWRkIjogInZtLmV4YW1wbGUuY29tIiwgInBvcnQiOiAiNDQzIiwgImlkIjogImEzNDgyZTg4LTY4NmEtNGE1OC04MTI2LTk5YzlkZjY0YjdiZiIsICJhaWQiOiAiMCIsICJzY3kiOiAiYXV0byIsICJuZXQiOiAid3MiLCAidHlwZSI6ICJub25lIiwgImhvc3QiOiAidm0uZXhhbXBsZS5jb20iLCAicGF0aCI6ICIvdm0iLCAidGxzIjogInRscyIsICJzbmkiOiAidm0uZXhhbXBsZS5jb20iLCAiYWxwbiI6ICJoMixodHRwLzEuMSIsICJmcCI6ICJjaHJvbWUifQ=="
        val n = node(link)
        assertEquals("vm ws", n.name)
        assertEquals("vm.example.com", n.server)
        val o = box(link)
        assertEquals("vmess", o.getString("type"))
        assertEquals("a3482e88-686a-4a58-8126-99c9df64b7bf", o.getString("uuid"))
        assertEquals("/vm", o.getJSONObject("transport").getString("path"))
        assertEquals(2, o.getJSONObject("tls").getJSONArray("alpn").length())
    }

    @Test fun vmessUriForm() {
        val o = box("vmess://a3482e88-686a-4a58-8126-99c9df64b7bf@vu.example.com:8080?type=tcp&encryption=aes-128-gcm#vmess-uri")
        assertEquals("aes-128-gcm", o.getString("security"))
        assertFalse(o.has("tls"))
    }

    @Test fun vmessTcpHttpHeaderGoesToMihomo() {
        val n = node("vmess://a3482e88-686a-4a58-8126-99c9df64b7bf@vh.example.com:80?type=tcp&headerType=http&host=www.bing.com&path=%2F#hdr")
        assertEquals("http", n.proxy!!.getString("network"))
        assertEquals(V2Core.META, V2Cores.anyCore(n))
    }

    @Test fun trojanDefaultsToTls() {
        val o = box("trojan://p%40ss@t.example.com:443?sni=t.example.com&type=grpc&serviceName=s#tr")
        assertEquals("p@ss", o.getString("password"))
        assertTrue(o.getJSONObject("tls").getBoolean("enabled"))
        assertEquals("t.example.com", o.getJSONObject("tls").getString("server_name"))
    }

    @Test fun shadowsocksForms() {
        val a = box("ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ=@s.example.com:8388#ss")
        assertEquals("aes-256-gcm", a.getString("method"))
        assertEquals("password", a.getString("password"))
        val b = box("ss://2022-blake3-aes-128-gcm:ZmFrZS1rZXktMTZieXRlcw%3D%3D@s2.example.com:443#ss22")
        assertEquals("2022-blake3-aes-128-gcm", b.getString("method"))
        assertEquals("ZmFrZS1rZXktMTZieXRlcw==", b.getString("password"))
        val c = node("ss://Y2hhY2hhMjAtaWV0Zi1wb2x5MTMwNTpsZWdhY3ktcHdAczMuZXhhbXBsZS5jb206ODM4OQ==#legacy")
        assertEquals("s3.example.com", c.server)
        assertEquals(8389, c.port)
        assertEquals("legacy", c.name)
        assertEquals("legacy-pw", c.proxy!!.getString("password"))
    }

    @Test fun shadowsocksPlugins() {
        val obfs = box("ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ=@o.example.com:8388/?plugin=obfs-local%3Bobfs%3Dhttp%3Bobfs-host%3Dbing.com#obfs")
        assertEquals("obfs-local", obfs.getString("plugin"))
        assertEquals("obfs=http;obfs-host=bing.com", obfs.getString("plugin_opts"))
        val stls = V2SingBox.convert(node("ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ=@st.example.com:443/?plugin=shadow-tls%3Bhost%3Dcloud.example.org%3Bpassword%3Dstlspw%3Bversion%3D3#stls").proxy!!, "n0")!!
        assertEquals("n0-stls", stls.main.getString("detour"))
        assertFalse(stls.main.has("server"))
        val s = stls.extra.single()
        assertEquals("shadowtls", s.getString("type"))
        assertEquals(3, s.getInt("version"))
        assertEquals("cloud.example.org", s.getJSONObject("tls").getString("server_name"))
    }

    @Test fun ssrGoesToMihomo() {
        val n = node("ssr://c3NyLmV4YW1wbGUuY29tOjg0NDM6YXV0aF9hZXMxMjhfbWQ1OmFlcy0yNTYtY2ZiOnRsczEuMl90aWNrZXRfYXV0aDpjM055Y0dGemN3Lz9vYmZzcGFyYW09WW1sdVp5NWpiMjAmcmVtYXJrcz1VMU5TSU5pcTJMUFlxZw")
        val p = n.proxy!!
        assertEquals("ssr", n.type)
        assertEquals("ssr.example.com", n.server)
        assertEquals(8443, n.port)
        assertEquals("auth_aes128_md5", p.getString("protocol"))
        assertEquals("aes-256-cfb", p.getString("cipher"))
        assertEquals("tls1.2_ticket_auth", p.getString("obfs"))
        assertEquals("ssrpass", p.getString("password"))
        assertEquals("bing.com", p.getString("obfs-param"))
        assertEquals("SSR تست", n.name)
        assertEquals(V2Core.META, V2Cores.anyCore(n))
    }

    @Test fun hysteria1() {
        val o = box("hysteria://h1.example.com:443?protocol=udp&auth=secret&peer=h1.example.com&insecure=1&upmbps=20&downmbps=100&alpn=hysteria&obfsParam=obfspass#hy1")
        assertEquals("hysteria", o.getString("type"))
        assertEquals("secret", o.getString("auth_str"))
        assertEquals(20, o.getInt("up_mbps"))
        assertEquals(100, o.getInt("down_mbps"))
        assertEquals("obfspass", o.getString("obfs"))
        assertTrue(o.getJSONObject("tls").getBoolean("insecure"))
        val fake = node("hysteria://h1.example.com:443?protocol=faketcp&auth=x#ft")
        assertEquals(V2Core.META, V2Cores.anyCore(fake))
    }

    @Test fun hysteria2AndHopping() {
        val o = box("hysteria2://letmein@h2.example.com:443/?sni=h2.example.com&obfs=salamander&obfs-password=gawrgura&insecure=1#hy2")
        assertEquals("letmein", o.getString("password"))
        assertEquals("salamander", o.getJSONObject("obfs").getString("type"))
        assertEquals("gawrgura", o.getJSONObject("obfs").getString("password"))
        assertEquals(443, o.getInt("server_port"))
        val hop = box("hy2://pw@h3.example.com:443,20000-30000/?sni=h3.example.com#hop")
        assertEquals(listOf("443:443", "20000:30000"), (0 until 2).map { hop.getJSONArray("server_ports").getString(it) })
        assertFalse(hop.has("server_port"))
        val mport = box("hysteria2://pw@h4.example.com:443?mport=40000-50000#mp")
        assertEquals("40000:50000", mport.getJSONArray("server_ports").getString(0))
    }

    @Test fun tuic() {
        val o = box("tuic://c1e6dbe2-f417-4890-994c-9ee15b926597:pw@tu.example.com:443?congestion_control=bbr&udp_relay_mode=native&alpn=h3&sni=tu.example.com&allow_insecure=1#tuic")
        assertEquals("c1e6dbe2-f417-4890-994c-9ee15b926597", o.getString("uuid"))
        assertEquals("pw", o.getString("password"))
        assertEquals("bbr", o.getString("congestion_control"))
        assertEquals("h3", o.getJSONObject("tls").getJSONArray("alpn").getString(0))
    }

    @Test fun wireguardLinkIsEndpoint() {
        val link = "wireguard://yAnz5TF%2BlXXJte14tji3zlMNq%2Bhd2rYUIgJBgB3fBmk%3D@wg.example.com:51820?publickey=xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg%3D" +
            "&address=10.0.0.2%2F32,fd00%3A%3A2%2F128&reserved=1,2,3&mtu=1280#wg"
        val out = V2SingBox.convert(node(link).proxy!!, "n0")!!
        assertTrue(out.endpoint)
        val e = out.main
        assertEquals("yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=", e.getString("private_key"))
        assertEquals(2, e.getJSONArray("address").length())
        val peer = e.getJSONArray("peers").getJSONObject(0)
        assertEquals("wg.example.com", peer.getString("address"))
        assertEquals("xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=", peer.getString("public_key"))
        assertEquals(3, peer.getJSONArray("reserved").length())
        assertEquals(1280, e.getInt("mtu"))
        // With noise on, WireGuard runs on mihomo with junk packets.
        val n = node(link)
        assertEquals(V2Core.META, V2Cores.route(n, V2Settings(noise = true), V2Caps.ALL))
        assertEquals(V2Core.BOX, V2Cores.route(n, V2Settings(noise = true), V2Caps.ALL.copy(meta = false)))
        val m = V2Mihomo.proxy(n, "n0", noise = true)
        assertEquals(4, m.getJSONObject("amnezia-wg-option").getInt("jc"))
    }

    @Test fun anytls() {
        val o = box("anytls://pw@at.example.com:443?sni=at.example.com&insecure=1#anytls")
        assertEquals("anytls", o.getString("type"))
        assertEquals("pw", o.getString("password"))
        assertTrue(o.getJSONObject("tls").getBoolean("insecure"))
    }

    @Test fun naiveNeedsCronetBuild() {
        val n = node("naive+https://user:pass@n.example.com:443#naive")
        val o = V2SingBox.convert(n.proxy!!, "n0", naive = true)!!.main
        assertEquals("naive", o.getString("type"))
        assertEquals("user", o.getString("username"))
        assertNull(V2SingBox.convert(n.proxy!!, "n0", naive = false))
        assertNull(V2Cores.route(n, V2Settings(), V2Caps.ALL.copy(naive = false)))
        assertTrue(V2SingBox.convert(node("naive+quic://u:p@nq.example.com:443").proxy!!, "n0")!!.main.getBoolean("quic"))
    }

    @Test fun mieruSharedLink() {
        val n = node("mierus://baozi:manlianpenfen@m.example.com?handshake-mode=HANDSHAKE_NO_WAIT&mtu=1400&multiplexing=MULTIPLEXING_HIGH&port=6666&port=9998-9999&profile=default&protocol=TCP&protocol=UDP")
        val p = n.proxy!!
        assertEquals("mieru", n.type)
        assertEquals(6666, p.getInt("port"))
        assertEquals("TCP", p.getString("transport"))
        assertEquals("baozi", p.getString("username"))
        assertEquals("MULTIPLEXING_HIGH", p.getString("multiplexing"))
        assertEquals(V2Core.META, V2Cores.anyCore(n))
    }

    @Test fun socksHttpSsh() {
        val s = box("socks5://user:pass@so.example.com:1080#socks")
        assertEquals("socks", s.getString("type"))
        assertEquals("user", s.getString("username"))
        val s2 = node("socks://dXNlcjpwYXNz@so2.example.com:1080").proxy!!
        assertEquals("pass", s2.getString("password"))
        val h = box("https://user:pass@hp.example.com:8443#http")
        assertEquals("http", h.getString("type"))
        assertTrue(h.getJSONObject("tls").getBoolean("enabled"))
        assertNull(V2Links.parse("https://example.com/sub/abc?token=1"))
        val ssh = box("ssh://root:pw@ssh.example.com:2222#ssh")
        assertEquals("ssh", ssh.getString("type"))
        assertEquals("root", ssh.getString("user"))
        assertEquals(2222, ssh.getInt("server_port"))
    }

    @Test fun juicity() {
        val n = node("juicity://c1e6dbe2-f417-4890-994c-9ee15b926597:pw@j.example.com:443?congestion_control=bbr&sni=j.example.com&allow_insecure=0#j")
        assertEquals(V2Core.JUICITY, V2Cores.anyCore(n))
        val cfg = JSONObject(V2Juicity.config(n, 20001))
        assertEquals("127.0.0.1:20001", cfg.getString("listen"))
        assertEquals("j.example.com:443", cfg.getString("server"))
        assertEquals("bbr", cfg.getString("congestion_control"))
        assertFalse(cfg.getBoolean("allow_insecure"))
    }

    @Test fun extractAndUnsupported() {
        val text = "hello vless://a3482e88-686a-4a58-8126-99c9df64b7bf@e.example.com:443?security=tls#a\n" +
            "trojan://pw@e2.example.com:443#b  hy2://pw@e3.example.com:443#c"
        assertEquals(3, V2Links.extract(text).size)
        assertNull(V2Links.parse("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@k.example.com:443?type=kcp"))
        assertNull(V2Links.parse("not a link"))
        assertTrue(V2Engine.supports("tuic://c1e6dbe2-f417-4890-994c-9ee15b926597:pw@tu.example.com:443"))
        assertFalse(V2Engine.supports("ftp://x.example.com"))
    }

    @Test fun fragmentAndMux() {
        val o = box("vless://a3482e88-686a-4a58-8126-99c9df64b7bf@f.example.com:443?type=ws&security=tls&sni=f.example.com#f")
        V2SingBox.applyFragment(o, V2Settings.FRAGMENT_BOTH, 300)
        assertTrue(o.getJSONObject("tls").getBoolean("fragment"))
        assertTrue(o.getJSONObject("tls").getBoolean("record_fragment"))
        assertEquals("300ms", o.getJSONObject("tls").getString("fragment_fallback_delay"))
        V2SingBox.applyMux(o, "h2mux", 4, padding = true)
        assertEquals("h2mux", o.getJSONObject("multiplex").getString("protocol"))
        val r = box("vless://d342d11e-d424-4583-b36e-524ab1f0afa4@a.example.com:443?flow=xtls-rprx-vision&security=reality&sni=www.microsoft.com&pbk=SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc#r")
        V2SingBox.applyFragment(r, V2Settings.FRAGMENT_TLS, 0)
        assertFalse(r.getJSONObject("tls").has("fragment"))
        V2SingBox.applyMux(r, "smux", 4, padding = false)
        assertFalse(r.has("multiplex"))
        val q = box("hysteria2://pw@q.example.com:443#q")
        V2SingBox.applyFragment(q, V2Settings.FRAGMENT_TLS, 0)
        assertFalse(q.getJSONObject("tls").has("fragment"))
        assertNotNull(q)
    }
}

package com.uacspoofer.mobile.engine.amnezia

import com.uacspoofer.mobile.engine.wireguard.WgKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AmneziaConfigTest {
    private val priv = WgKeys.generate().privateKey
    private val peerPub = WgKeys.generate().publicKey

    private fun conf(extra: String = "", endpoint: String = "203.0.113.7:51820") = """
        [Interface]
        PrivateKey = $priv
        Address = 10.8.0.2/32, fd00::2/128
        DNS = 1.1.1.1, 2606:4700:4700::1111
        MTU = 1280
        Table = off
        PostUp = echo up
        $extra

        [Peer]
        PublicKey = $peerPub
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = $endpoint
        PersistentKeepalive = 25
    """.trimIndent()

    private val awg = """
        Jc = 5
        Jmin = 50
        Jmax = 1000
        S1 = 37
        S2 = 91
        H1 = 1234567891
        H2 = 1234567892
        H3 = 1234567893
        H4 = 1234567894
        I1 = <b 0xc6000000010843290a47ba8ba2ed000044d0><r 16>
    """.trimIndent()

    @Test
    fun readsAmneziaWgSettingsAndDropsUnknownKeys() {
        val c = AmneziaConfigParser.parseIni(conf(awg), "home")
        assertEquals("home", c.name)
        assertEquals(5, c.jc)
        assertEquals(50, c.jmin)
        assertEquals(1000, c.jmax)
        assertEquals(listOf(37, 91, null, null), c.s)
        assertEquals("1234567891", c.h[0])
        assertEquals("<b 0xc6000000010843290a47ba8ba2ed000044d0><r 16>", c.i[0])
        assertTrue(c.hasObfuscation)
        // DNS keeps addresses only; Table/PostUp never reach the core.
        val uapi = c.runtimeJson(41000, "203.0.113.7", junkForPlain = true, ipv4Only = true).getString("uapi")
        assertFalse(uapi.contains("table", ignoreCase = true))
        assertFalse(uapi.contains("postup", ignoreCase = true))
    }

    @Test
    fun runtimeIsUapiWithHexKeysAndIpv4Only() {
        val c = AmneziaConfigParser.parseIni(conf(awg))
        val rt = c.runtimeJson(41000, "203.0.113.7", junkForPlain = true, ipv4Only = true)
        assertEquals("127.0.0.1:41000", rt.getString("socks"))
        assertEquals(1, rt.getJSONArray("addresses").length())
        assertEquals("10.8.0.2/32", rt.getJSONArray("addresses").getString(0))
        assertEquals("1.1.1.1", rt.getJSONArray("dns").getString(0))
        val lines = rt.getString("uapi").trim().lines()
        assertTrue(lines.first().matches(Regex("private_key=[0-9a-f]{64}")))
        // Device keys come before the peer.
        assertTrue(lines.indexOf("jc=5") < lines.indexOfFirst { it.startsWith("public_key=") })
        assertTrue("s1=37" in lines)
        assertTrue("h4=1234567894" in lines)
        assertTrue(lines.any { it.startsWith("i1=<b 0x") })
        assertTrue("endpoint=203.0.113.7:51820" in lines)
        assertTrue("allowed_ip=0.0.0.0/0" in lines)
        assertFalse("allowed_ip=::/0" in lines)
    }

    @Test
    fun plainConfigGetsJunkOnlyWhenAsked() {
        val c = AmneziaConfigParser.parseIni(conf())
        assertFalse(c.hasObfuscation)
        val on = c.runtimeJson(1, "203.0.113.7", junkForPlain = true, ipv4Only = true).getString("uapi")
        val off = c.runtimeJson(1, "203.0.113.7", junkForPlain = false, ipv4Only = true).getString("uapi")
        assertTrue(on.contains("jc=4\njmin=40\njmax=70\n"))
        assertFalse(off.contains("jc="))
    }

    @Test
    fun neutralHeadersAreNotObfuscation() {
        val c = AmneziaConfigParser.parseIni(conf("H1 = 1\nH2 = 2\nH3 = 3\nH4 = 4\nS1 = 0\nS2 = 0"))
        assertFalse(c.hasObfuscation)
    }

    @Test
    fun readsLinkWithAwgQueryAndNoise() {
        val link = "wireguard://${enc(priv)}@203.0.113.9:443?publickey=${enc(peerPub)}&address=10.0.0.2&jc=3&s1=15&h1=100-200#Office"
        val c = AmneziaConfigParser.parseAll(link).single()
        assertEquals("Office", c.name)
        assertEquals(3, c.jc)
        assertEquals(15, c.s[0])
        assertEquals("100-200", c.h[0])
        assertEquals(listOf("10.0.0.2/32"), c.addresses)

        val noisy = "wireguard://${enc(priv)}@203.0.113.9:443?publickey=${enc(peerPub)}&address=10.0.0.2&wnoise=quic&wnoisecount=5&wpayloadsize=30-60"
        val n = AmneziaConfigParser.parseAll(noisy).single()
        assertEquals(5, n.jc)
        assertEquals(30, n.jmin)
        assertEquals(60, n.jmax)
    }

    @Test
    fun junkSizesAreKeptSane() {
        val c = AmneziaConfigParser.parseIni(conf("Jc = 400\nJmin = 900\nJmax = 100"))
        assertEquals(128, c.jc)
        assertTrue(c.jmin!! < c.jmax!!)
    }

    @Test
    fun severalConfigsInOneText() {
        val both = conf(awg) + "\n\n" + conf(endpoint = "[2001:db8::1]:51820")
        val list = AmneziaConfigParser.parseAll(both, "pack")
        assertEquals(2, list.size)
        assertEquals("2001:db8::1", list[1].endpointHost)
        assertEquals("[2001:db8::1]:51820", list[1].endpoint)
    }

    @Test
    fun zipOfConfs() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("de-1.conf")); z.write(conf(awg).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("readme.md")); z.write("ignored".toByteArray()); z.closeEntry()
        }
        val list = AmneziaConfigParser.parseZip(out.toByteArray())
        assertEquals(1, list.size)
        assertEquals("de-1", list[0].name)
    }

    @Test
    fun brokenConfigNamesTheProblem() {
        try {
            AmneziaConfigParser.parseAll(conf().replace("Endpoint = 203.0.113.7:51820", ""))
            fail("a config without Endpoint must be refused")
        } catch (e: AmneziaParseException) {
            assertTrue(e.message!!.contains("Endpoint"))
        }
    }

    @Test
    fun storeRoundTrip() {
        val c = AmneziaConfigParser.parseIni(conf(awg), "x")
        val lib = AmneziaLibrary(
            configs = listOf(c),
            selectedId = c.id,
            results = mapOf(c.id to AmneziaResult(false, null, 1L, "exit country is IR", "IR", badExit = true)),
            junkForPlain = false,
        )
        val back = AmneziaStore.decode(AmneziaStore.encode(lib))
        assertEquals(lib.configs, back.configs)
        assertEquals(c.id, back.selectedId)
        assertTrue(back.results[c.id]!!.badExit)
        assertEquals("IR", back.results[c.id]!!.exitCountry)
        assertFalse(back.junkForPlain)
    }

    @Test
    fun toStringHidesTheKey() {
        val c = AmneziaConfigParser.parseIni(conf(awg))
        assertFalse(c.toString().contains(priv))
    }

    @Test
    fun maskHostKeepsServerOutOfTheLog() {
        assertEquals("203.0.x.x", AmneziaConnectionCoordinator.maskHost("203.0.113.7"))
        assertTrue(AmneziaConnectionCoordinator.isIpLiteral("203.0.113.7"))
        assertFalse(AmneziaConnectionCoordinator.isIpLiteral("vpn.example.com"))
    }

    @Test
    fun iranExitIsBad() {
        assertTrue(AmneziaExitCheck.isBad(AmneziaExitCheck.Exit("IR", "", "test")))
        assertFalse(AmneziaExitCheck.isBad(AmneziaExitCheck.Exit("DE", "", "test")))
        assertFalse(AmneziaExitCheck.isBad(null))
        assertNull(AmneziaConfigParser.parseIni(conf()).presharedKey)
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}

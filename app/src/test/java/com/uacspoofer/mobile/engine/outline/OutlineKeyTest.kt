package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.profiles.Base64Codec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OutlineKeyTest {
    // Documentation addresses (RFC 5737) and made-up secrets only.
    private val secret = "test-secret-0001"
    private fun b64url(s: String) = Base64Codec.encode(s.toByteArray()).trimEnd('=').replace('+', '-').replace('/', '_')

    private val sip002 = "ss://${b64url("chacha20-ietf-poly1305:$secret")}@203.0.113.7:8388/?outline=1#Home%20DE"

    @Test
    fun readsSip002Key() {
        val k = OutlineKeyParser.parseAll(sip002).keys.single()
        assertEquals("Home DE", k.name)
        assertEquals("203.0.113.7", k.host)
        assertEquals(8388, k.port)
        assertEquals("chacha20-ietf-poly1305", k.method)
        assertEquals(secret, k.secret)
        assertNull(k.prefix)
        assertFalse(k.dynamic)
        assertEquals("DE", k.countryCode)
    }

    @Test
    fun readsLegacyAndPlainForms() {
        val legacy = "ss://" + Base64Codec.encode("aes-256-gcm:$secret@203.0.113.8:443".toByteArray()) + "#legacy"
        val plain = "ss://aes-128-gcm:$secret@[2001:db8::5]:9000#plain"
        val list = OutlineKeyParser.parseAll("$legacy\n$plain").keys
        assertEquals(2, list.size)
        assertEquals("aes-256-gcm", list[0].method)
        assertEquals("203.0.113.8", list[0].host)
        assertEquals("2001:db8::5", list[1].host)
        assertEquals("[2001:db8::5]:9000", list[1].endpoint)
    }

    @Test
    fun readsPrefixAsBytes() {
        val link = "ss://${b64url("chacha20-ietf-poly1305:$secret")}@203.0.113.7:443/?outline=1&prefix=%16%03%01%00%C2%A8%01%01#tls"
        val k = OutlineKeyParser.parseLink(link)
        assertArrayEquals(byteArrayOf(0x16, 0x03, 0x01, 0x00, 0xa8.toByte(), 0x01, 0x01), k.prefixBytes())
        val rt = k.runtimeJson(41000, "203.0.113.7")
        assertEquals("127.0.0.1:41000", rt.getString("socks"))
        assertEquals("203.0.113.7:443", rt.getString("server"))
        assertEquals("chacha20-ietf-poly1305", rt.getString("cipher"))
        assertArrayEquals(k.prefixBytes(), Base64Codec.decode(rt.getString("prefix")))
        // The share link carries the same prefix back.
        assertArrayEquals(k.prefixBytes(), OutlineKeyParser.parseLink(OutlineKeyParser.toLink(k)).prefixBytes())
    }

    @Test
    fun prefixLongerThanSaltIsRefused() {
        val long = (1..17).joinToString("") { "%41" }
        expectRefused("ss://aes-128-gcm:$secret@203.0.113.7:443/?prefix=$long")
    }

    @Test
    fun refusesWhatTheCoreCannotRun() {
        expectRefused("ss://${b64url("chacha20-ietf-poly1305:$secret")}@203.0.113.7:443/?plugin=obfs-local%3Bobfs%3Dhttp")
        expectRefused("ss://${b64url("2022-blake3-aes-256-gcm:$secret")}@203.0.113.7:443")
        expectRefused("ss://${b64url("rc4-md5:$secret")}@203.0.113.7:443")
        expectRefused("ss://${b64url("chacha20-ietf-poly1305:$secret")}@192.168.1.1:443")
        expectRefused("ss://${b64url("chacha20-ietf-poly1305:$secret")}@127.0.0.1:443")
    }

    @Test
    fun aliasesBecomeOneCipher() {
        val k = OutlineKeyParser.parseLink("ss://AEAD_CHACHA20_POLY1305:$secret@203.0.113.7:443")
        assertEquals("chacha20-ietf-poly1305", k.method)
    }

    @Test
    fun subscriptionBlobAndPastedMessage() {
        val blob = Base64Codec.encode("$sip002\nss://aes-256-gcm:$secret@203.0.113.9:443#two\n".toByteArray())
        assertEquals(2, OutlineKeyParser.parseAll(blob).keys.size)
        val message = "here is my key: $sip002, and the second one ss://aes-256-gcm:$secret@203.0.113.9:443#two."
        assertEquals(2, OutlineKeyParser.parseAll(message).keys.size)
    }

    @Test
    fun ssconfIsReturnedForFetching() {
        val p = OutlineKeyParser.parseAll("ssconf://keys.example.com/abc/def.json#My%20server")
        assertTrue(p.keys.isEmpty())
        assertEquals("https://keys.example.com/abc/def.json" to "My server", p.dynamic.single())
    }

    @Test
    fun dynamicBodyShapes() {
        val url = "https://keys.example.com/k"
        val json = """{"server":"203.0.113.10","server_port":443,"password":"$secret","method":"chacha20-ietf-poly1305","prefix":"\u0016\u0003\u0001"}"""
        val a = OutlineKeyParser.parseDynamicBody(json, url, "mine")
        assertEquals("mine", a.name)
        assertEquals(url, a.dynamicUrl)
        assertEquals(OutlineKeyParser.dynamicId(url), a.id)
        assertArrayEquals(byteArrayOf(0x16, 0x03, 0x01), a.prefixBytes())

        val b = OutlineKeyParser.parseDynamicBody(sip002, url, null)
        assertEquals(a.id, b.id) // same row whatever server the key points at today
        assertEquals("203.0.113.7", b.host)

        val yaml = """
            transport:
              ${'$'}type: tcpudp
              tcp: &shared
                ${'$'}type: shadowsocks
                endpoint: 203.0.113.11:8443
                cipher: chacha20-ietf-poly1305
                secret: $secret
                prefix: "\x16\x03\x01"
              udp: *shared
        """.trimIndent()
        val c = OutlineKeyParser.parseDynamicBody(yaml, url, "y")
        assertEquals("203.0.113.11", c.host)
        assertEquals(8443, c.port)
        assertArrayEquals(byteArrayOf(0x16, 0x03, 0x01), c.prefixBytes())

        try {
            OutlineKeyParser.parseDynamicBody("transport:\n  \$type: tcpudp\n  tcp:\n    \$type: websocket\n    url: wss://x\n", url, null)
            fail("a WebSocket transport must be refused")
        } catch (e: OutlineParseException) {
            assertTrue(e.message!!.contains("websocket"))
        }
        try {
            OutlineKeyParser.parseDynamicBody("""{"error":{"message":"key expired"}}""", url, null)
            fail("an error body must be refused")
        } catch (e: OutlineParseException) {
            assertTrue(e.message!!.contains("key expired"))
        }
    }

    @Test
    fun jsonFiles() {
        val sip008 = """{"version":1,"servers":[
            {"server":"203.0.113.12","server_port":8388,"password":"$secret","method":"aes-256-gcm","remarks":"one"},
            {"server":"203.0.113.13","server_port":8388,"password":"$secret","method":"aes-256-gcm","plugin":"obfs-local"}
        ]}"""
        val keys = OutlineKeyParser.parseAll(sip008).keys
        assertEquals(1, keys.size)
        assertEquals("one", keys[0].name)
        val array = """[{"server":"203.0.113.14","server_port":443,"password":"$secret","method":"chacha20-ietf-poly1305"}]"""
        assertEquals("203.0.113.14", OutlineKeyParser.parseAll(array, "file").keys.single().host)
    }

    @Test
    fun sameServerIsOneKey() {
        val again = sip002.substringBefore('#') + "#other name"
        assertEquals(1, OutlineKeyParser.parseAll("$sip002\n$again").keys.size)
    }

    @Test
    fun storeRoundTrip() {
        val k = OutlineKeyParser.parseLink("ss://${b64url("chacha20-ietf-poly1305:$secret")}@203.0.113.7:443/?prefix=%16%03%01%00%C2%A8#x")
        val d = OutlineKeyParser.parseDynamicBody(sip002, "https://keys.example.com/k", "dyn")
        val lib = OutlineLibrary(
            keys = listOf(k, d),
            selectedId = d.id,
            results = mapOf(k.id to OutlineResult(false, null, 1L, "exit country is IR", "IR", badExit = true)),
        )
        val back = OutlineStore.decode(OutlineStore.encode(lib))
        assertEquals(lib.keys, back.keys)
        assertEquals(d.id, back.selectedId)
        assertTrue(back.results[k.id]!!.badExit)
        assertArrayEquals(k.prefixBytes(), back.keys[0].prefixBytes())
    }

    @Test
    fun toStringHidesTheSecret() {
        assertFalse(OutlineKeyParser.parseLink(sip002).toString().contains(secret))
    }

    @Test
    fun iranExitIsBad() {
        assertTrue(OutlineExitCheck.isBad(OutlineExitCheck.Exit("IR", "", "test")))
        assertFalse(OutlineExitCheck.isBad(OutlineExitCheck.Exit("DE", "", "test")))
        assertFalse(OutlineExitCheck.isBad(null))
    }

    @Test
    fun maskHostKeepsServerOutOfTheLog() {
        assertEquals("203.0.x.x", OutlineConnectionCoordinator.maskHost("203.0.113.7"))
        assertTrue(OutlineConnectionCoordinator.isIpLiteral("203.0.113.7"))
        assertFalse(OutlineConnectionCoordinator.isIpLiteral("vpn.example.com"))
    }

    private fun expectRefused(link: String) {
        try {
            OutlineKeyParser.parseAll(link)
            fail("must be refused: $link")
        } catch (_: OutlineParseException) {
        }
    }
}

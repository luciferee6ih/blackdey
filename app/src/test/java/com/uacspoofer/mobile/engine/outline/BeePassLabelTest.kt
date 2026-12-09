package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.profiles.Base64Codec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BeePassLabelTest {

    @Test
    fun beePassSourceLabelRoundTripsThroughJsonStorage() {
        val userInfo = Base64Codec.encode("chacha20-ietf-poly1305:secret123".toByteArray(Charsets.UTF_8))
            .trimEnd('=').replace('+', '-').replace('/', '_')
        val link = "ss://$userInfo@198.51.100.10:8388/?outline=1#BeePass%20Server"

        val parsed = OutlineKeyParser.parseAll(link, sourceLabel = OutlineKey.SOURCE_BEEPASS)
        assertEquals(1, parsed.keys.size)
        val beePassKey = parsed.keys.first()
        assertEquals("BeePass", beePassKey.sourceLabel)

        val plainKey = OutlineKeyParser.parseLink("ss://$userInfo@198.51.100.11:8388#Plain")
        assertNull(plainKey.sourceLabel)

        val encoded = OutlineStore.encode(OutlineLibrary(keys = listOf(beePassKey, plainKey), selectedId = beePassKey.id))
        val decoded = OutlineStore.decode(encoded)

        assertEquals(2, decoded.keys.size)
        assertEquals("BeePass", decoded.keys[0].sourceLabel)
        assertNull(decoded.keys[1].sourceLabel)
        assertEquals(beePassKey.id, decoded.selectedId)
    }

    @Test
    fun dynamicBodyPreservesBeePassSourceLabel() {
        val body = JSONObject()
            .put("server", "198.51.100.20")
            .put("server_port", 443)
            .put("password", "dyn-secret")
            .put("method", "aes-256-gcm")
            .toString()

        val key = OutlineKeyParser.parseDynamicBody(
            body = body,
            url = "https://example.org/beepass/key.json",
            name = "ASL19 Key",
            sourceLabel = OutlineKey.SOURCE_BEEPASS,
        )
        assertEquals("BeePass", key.sourceLabel)
        assertEquals("https://example.org/beepass/key.json", key.dynamicUrl)
    }

    @Test
    fun oldSavedDataWithoutSourceFieldLoadsWithNullLabel() {
        val legacyJson = JSONObject()
            .put("v", 1)
            .put(
                "keys",
                JSONArray().put(
                    JSONObject()
                        .put("id", "outline:deadbeef12345678")
                        .put("name", "Legacy Key")
                        .put("host", "198.51.100.30")
                        .put("port", 8443)
                        .put("method", "aes-256-gcm")
                        .put("secret", "legacy-secret")
                        .put("prefix", "")
                        .put("dyn", "")
                        .put("cc", "DE")
                        .put("at", 1700000000000L),
                ),
            )
            .put("selected", "outline:deadbeef12345678")
            .put("results", JSONObject())
            .toString()

        val decoded = OutlineStore.decode(legacyJson)
        assertEquals(1, decoded.keys.size)
        val loaded = decoded.keys.first()
        assertEquals("Legacy Key", loaded.name)
        assertEquals("DE", loaded.countryCode)
        assertNull(loaded.sourceLabel)
    }
}

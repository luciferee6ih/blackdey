package com.uacspoofer.mobile.engine.outline

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlinePoolTest {
    private fun link(host: String, secret: String = "s3cret-$host", method: String = "chacha20-ietf-poly1305"): String {
        val user = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("$method:$secret".toByteArray())
        return "ss://$user@$host:8388"
    }

    private fun pool(vararg entries: JSONObject) =
        JSONObject().put("v", 1).put("built", 1000L).put("servers", JSONArray().apply { entries.forEach { put(it) } }).toString()

    @Test
    fun parsesEntriesWithStableIdsAndSkipsBrokenIranAndDuplicates() {
        val a = link("203.0.113.10")
        val text = pool(
            JSONObject().put("n", "Paris, France").put("c", "fr").put("k", a),
            JSONObject().put("n", "Tokyo, Japan").put("c", "JP").put("k", link("203.0.113.11", method = "aes-256-gcm")),
            JSONObject().put("n", "broken").put("k", "ss://nope"),
            JSONObject().put("n", "stream").put("k", link("203.0.113.12", method = "rc4-md5")),
            JSONObject().put("n", "Tehran").put("c", "IR").put("k", link("203.0.113.13")),
            JSONObject().put("n", "dup").put("k", a),
        )
        val snap = OutlinePool.parse(text)
        assertEquals(1000L, snap.builtAt)
        assertEquals(listOf("Paris, France", "Tokyo, Japan"), snap.keys.map { it.name })
        assertTrue(snap.keys.all { OutlinePool.isPool(it.id) })
        assertEquals("FR", snap.keys[0].countryCode)
        assertEquals(snap.keys.map { it.id }, OutlinePool.parse(text).keys.map { it.id })
        // Encoded and read back: same keys, same ids.
        val back = OutlinePool.parse(OutlinePool.encode(snap))
        assertEquals(snap.keys.map { it.id }, back.keys.map { it.id })
        assertEquals(snap.keys.map { it.name }, back.keys.map { it.name })
    }

    @Test
    fun ownKeysFirstThenPoolBadExitLastAndNoDoubleTry() {
        val own = OutlineKeyParser.parseLink(link("198.51.100.1"), "mine")
        val shared = link("198.51.100.1")
        val pool = OutlinePool.parse(
            pool(
                JSONObject().put("n", "P1").put("k", link("203.0.113.1")),
                JSONObject().put("n", "P2").put("k", link("203.0.113.2")),
                JSONObject().put("n", "P3").put("k", link("203.0.113.3")),
                JSONObject().put("n", "same as mine").put("k", shared),
            ),
        ).keys
        val (p1, p2, p3) = pool
        val results = mapOf(
            p1.id to OutlineResult(false, null, 1, "timeout"),
            p2.id to OutlineResult(false, null, 1, "exit country is IR", "IR", badExit = true),
        )
        val order = OutlineConnectionCoordinator.order(OutlineLibrary(keys = listOf(own), pool = pool, results = results))
        assertEquals(listOf(own.id, p3.id, p1.id, p2.id), order.map { it.id })
        assertEquals(own.id, OutlinePool.ownIdOf(pool[3].id))
        assertEquals(4, OutlineConnectionCoordinator.order(OutlineLibrary(pool = pool)).size)
        assertFalse(OutlineLibrary(pool = pool).isEmpty)
        assertTrue(OutlineLibrary().isEmpty)
    }

    @Test
    fun readsShadowmerePageAndSubscription() {
        val page = JSONObject().put("count", 2).put("total_pages", 1).put(
            "results",
            JSONArray()
                .put(JSONObject().put("url", link("203.0.113.20")).put("location", "Kharkiv, 63, Ukraine").put("location_country_code", "UA").put("times_checked", 4).put("times_check_succeeded", 1))
                .put(JSONObject().put("url", link("203.0.113.21")).put("location", "Amsterdam, NH, The Netherlands").put("location_country_code", "NL").put("times_checked", 4).put("times_check_succeeded", 4)),
        ).toString()
        val p = OutlinePool.parseShadowmerePage(page)
        assertNotNull(p)
        assertEquals(listOf("Amsterdam, The Netherlands", "Kharkiv, Ukraine"), p!!.keys.map { it.name })
        val sub = JSONArray()
            .put(JSONObject().put("server", "203.0.113.30").put("server_port", 8388).put("password", "x").put("method", "aes-128-gcm").put("remarks", "\uD83C\uDDE6\uD83C\uDDF9 Vienna, 9, Austria"))
            .put(JSONObject().put("server", "203.0.113.31").put("server_port", 8388).put("password", "x").put("method", "aes-128-gcm").put("plugin", "obfs-local"))
            .toString()
        val keys = OutlinePool.parseSubscription(sub)
        assertEquals(1, keys.size)
        assertEquals("Vienna, Austria", keys[0].name)
    }

    @Test
    fun dueRule() {
        val m = 60_000L
        assertTrue(OutlinePoolRefresh.due(100 * m, 0, 0))
        assertFalse(OutlinePoolRefresh.due(100 * m, 80 * m, 80 * m))
        assertFalse(OutlinePoolRefresh.due(100 * m, 0, 95 * m))
        assertTrue(OutlinePoolRefresh.due(100 * m, 60 * m, 85 * m))
    }

    @Test
    fun shippedAssetParses() {
        val asset = listOf("src/main/assets/outline_pool.json", "app/src/main/assets/outline_pool.json").map(::File).firstOrNull { it.isFile }
            ?: return
        val snap = OutlinePool.parse(asset.readText())
        assertTrue("pool parsed ${snap.keys.size}", snap.keys.size >= 150)
        snap.keys.forEach { it.runtimeJson(1080, "203.0.113.1") }
    }
}

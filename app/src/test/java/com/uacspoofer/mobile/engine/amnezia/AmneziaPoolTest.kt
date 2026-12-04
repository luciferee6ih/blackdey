package com.uacspoofer.mobile.engine.amnezia

import com.uacspoofer.mobile.engine.wireguard.WgKeys
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmneziaPoolTest {
    private fun conf(endpoint: String, priv: String = WgKeys.generate().privateKey, extra: String = "") = """
        [Interface]
        PrivateKey = $priv
        Address = 172.16.0.2/32, 2606:4700:110:8000::2/128
        DNS = 1.1.1.1, 8.8.8.8
        MTU = 1280
        $extra

        [Peer]
        PublicKey = ${WgKeys.generate().publicKey}
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = $endpoint
        PersistentKeepalive = 25
    """.trimIndent()

    private fun pool(vararg entries: JSONObject) =
        JSONObject().put("v", 1).put("servers", JSONArray().apply { entries.forEach { put(it) } }).toString()

    @Test
    fun parsesEntriesWithStableIdsAndSkipsBroken() {
        val a = conf("162.159.192.1:2408")
        val text = pool(
            JSONObject().put("n", "WARP 1").put("r", a),
            JSONObject().put("n", "AU 1").put("c", "au").put("r", conf("203.0.113.9:51820", extra = "Jc = 5\nJmin = 5\nJmax = 10")),
            JSONObject().put("n", "broken").put("r", "[Interface]\nPrivateKey = nope\n"),
            JSONObject().put("n", "dup").put("r", a),
        )
        val first = AmneziaPool.parse(text)
        assertEquals(2, first.size)
        assertTrue(first.all { AmneziaPool.isPool(it.id) })
        assertEquals("WARP 1", first[0].name)
        assertFalse(first[0].hasObfuscation)
        assertEquals("AU", first[1].countryCode)
        assertTrue(first[1].hasObfuscation)
        assertEquals(first.map { it.id }, AmneziaPool.parse(text).map { it.id })
    }

    @Test
    fun ownConfigsFirstThenPoolBadExitLast() {
        val own = AmneziaConfigParser.parseIni(conf("198.51.100.1:51820"), "mine")
        val pool = AmneziaPool.parse(
            pool(
                JSONObject().put("n", "P1").put("r", conf("162.159.192.1:2408")),
                JSONObject().put("n", "P2").put("r", conf("162.159.192.2:2408")),
                JSONObject().put("n", "P3").put("r", conf("162.159.192.3:2408")),
            ),
        )
        val (p1, p2, p3) = pool
        val results = mapOf(
            p1.id to AmneziaResult(false, null, 1, "timeout"),
            p2.id to AmneziaResult(false, null, 1, "exit country is IR", "IR", badExit = true),
        )
        val order = AmneziaConnectionCoordinator.order(AmneziaLibrary(configs = listOf(own), pool = pool, results = results))
        assertEquals(listOf(own.id, p3.id, p1.id, p2.id), order.map { it.id })
        val poolOnly = AmneziaConnectionCoordinator.order(AmneziaLibrary(pool = pool))
        assertEquals(3, poolOnly.size)
        assertFalse(AmneziaLibrary(pool = pool).isEmpty)
        assertTrue(AmneziaLibrary().isEmpty)
    }

    @Test
    fun shippedAssetParses() {
        val asset = listOf("src/main/assets/amnezia_pool.json", "app/src/main/assets/amnezia_pool.json").map(::File).firstOrNull { it.isFile }
            ?: return
        val configs = AmneziaPool.parse(asset.readText())
        assertTrue("pool parsed ${configs.size}", configs.size >= 100)
        configs.forEach { it.runtimeJson(1080, it.endpointHost, junkForPlain = true, ipv4Only = true) }
    }
}

package com.uacspoofer.mobile.engine.cloudflare

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CfEngineTest {
    private val sampleUuid = "11111111-2222-4333-8444-555555555555"
    private val sampleWarp = CfWarpAccount(
        privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        publicKey = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
        ipv6 = "2606:4700:110:8a36::2/128",
        reserved = listOf(1, 2, 3),
    )
    private val sampleChainSocks = "socks://user:pass@1.2.3.4:1080#MySocks"
    private val sampleChainWg = "wireguard://priv@1.2.3.4:51820?publickey=pub&address=10.0.0.2/32"

    @Test
    fun parsesValidVlessLink() {
        val link = "vless://$sampleUuid@104.17.148.22:8443?type=ws&security=tls&host=my.workers.dev&path=%2Fws%3Fed%3D2560&sni=my.workers.dev#CF"
        val parsed = CfEngineSettings.parseVlessLink(link)
        assertEquals("my.workers.dev", parsed.host)
        assertEquals(sampleUuid, parsed.uuid)
        assertEquals("/ws", parsed.path)
        assertEquals(8443, parsed.port)
    }

    @Test
    fun rejectsBadVlessLink() {
        assertThrows(IllegalArgumentException::class.java) {
            CfEngineSettings.parseVlessLink("vmess://not-vless")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CfEngineSettings.parseVlessLink("vless://not-a-uuid@example.com:443")
        }
    }

    @Test
    fun validatesRegions() {
        assertTrue(CfEngineSettings.isValidRegion(""))
        assertTrue(CfEngineSettings.isValidRegion("DE"))
        assertTrue(CfEngineSettings.isValidRegion("hr"))
        assertFalse(CfEngineSettings.isValidRegion("IR"))
        assertFalse(CfEngineSettings.isValidRegion("ZZ"))
        assertEquals("NL", CfEngineSettings.normalizeRegion(" nl "))
        assertEquals("", CfEngineSettings.normalizeRegion("ZZ"))
    }

    @Test
    fun buildsXrayConfigForAllTypesAndExitModes() {
        val vlessBase = CfEngineSettings(
            connectionType = CfConnectionType.VLESS,
            workerHost = "app.user.workers.dev",
            uuid = sampleUuid,
            cleanIps = listOf("104.17.148.22"),
            ports = listOf(443, 8443),
            chainProxyLink = sampleChainSocks,
        )
        val warpBase = CfEngineSettings(
            connectionType = CfConnectionType.WARP,
            warpAccount = sampleWarp,
            warpEndpoints = listOf("162.159.192.1:2408"),
            chainProxyLink = sampleChainSocks,
        )

        for (exit in CfExitMode.entries) {
            // VLESS Normal & Fragment
            for (variant in CfVlessVariant.entries) {
                val json = JSONObject(
                    CfXrayConfig.build(
                        settings = vlessBase.copy(vlessVariant = variant, exitMode = exit),
                        socksPort = 10808,
                        nativeTun = true,
                    ),
                )
                assertNotNull(json.getJSONObject("routing").getJSONArray("balancers"))
                val inbounds = json.getJSONArray("inbounds")
                val hasTun = (0 until inbounds.length()).any { inbounds.getJSONObject(it).getString("tag") == "tun-in" }
                if (exit == CfExitMode.PSIPHON || exit == CfExitMode.TOR) {
                    assertFalse("External exit should not attach tun-in", hasTun)
                } else {
                    assertTrue("Self/Chain exit should attach tun-in", hasTun)
                }
                val outbounds = json.getJSONArray("outbounds")
                val hasExit = (0 until outbounds.length()).any { outbounds.getJSONObject(it).getString("tag") == "exit" }
                assertEquals(exit == CfExitMode.CHAIN, hasExit)
                if (variant == CfVlessVariant.FRAGMENT) {
                    val hasFrag = json.toString().contains("\"type\":\"fragment\"")
                    assertTrue("Fragment variant must emit fragment finalmask", hasFrag)
                }
            }

            // WARP Normal & Obfuscated
            for (variant in CfWarpVariant.entries) {
                val json = JSONObject(
                    CfXrayConfig.build(
                        settings = warpBase.copy(warpVariant = variant, exitMode = exit),
                        socksPort = 10808,
                        nativeTun = true,
                    ),
                )
                assertTrue(json.toString().contains("\"protocol\":\"wireguard\""))
                if (variant == CfWarpVariant.OBFUSCATED) {
                    assertTrue("Obfuscated WARP must emit UDP noise finalmask", json.toString().contains("\"type\":\"noise\""))
                }
            }
        }
    }

    @Test
    fun rejectsWireGuardChainOverVlessWorker() {
        val bad = CfEngineSettings(
            connectionType = CfConnectionType.VLESS,
            workerHost = "app.user.workers.dev",
            uuid = sampleUuid,
            exitMode = CfExitMode.CHAIN,
            chainProxyLink = sampleChainWg,
        )
        assertThrows(IllegalArgumentException::class.java) {
            CfXrayConfig.build(bad, socksPort = 10808)
        }
    }

    @Test
    fun warpOverVlessDialsWireGuardThroughTheWorker() {
        val s = CfEngineSettings(
            connectionType = CfConnectionType.WARP,
            warpOverVless = true,
            workerHost = "app.user.workers.dev",
            uuid = sampleUuid,
            cleanIps = listOf("104.17.148.22"),
            warpAccount = sampleWarp,
        )
        val root = JSONObject(CfXrayConfig.build(s, socksPort = 10808))
        val outs = root.getJSONArray("outbounds")
        val all = (0 until outs.length()).map { outs.getJSONObject(it) }
        val carrier = all.single { it.optString("tag") == CfXrayConfig.WARP_CARRIER_TAG }
        assertEquals("vless", carrier.getString("protocol"))
        assertEquals("104.17.148.22", carrier.getJSONObject("settings").getString("address"))
        val wg = all.filter { it.optString("protocol") == "wireguard" }
        assertTrue(wg.isNotEmpty())
        wg.forEach {
            val sockopt = it.getJSONObject("streamSettings").getJSONObject("sockopt")
            assertEquals(CfXrayConfig.WARP_CARRIER_TAG, sockopt.getString("dialerProxy"))
            assertFalse(it.getJSONObject("streamSettings").has("finalmask"))
        }
        // The carrier is not a balancer member (only proxy-N are).
        assertFalse(carrier.getString("tag").startsWith("proxy"))
        // Off: no carrier, no dialerProxy.
        val plain = JSONObject(CfXrayConfig.build(s.copy(warpOverVless = false), socksPort = 10808)).getJSONArray("outbounds")
        assertFalse((0 until plain.length()).any { plain.getJSONObject(it).optString("tag") == CfXrayConfig.WARP_CARRIER_TAG })
        assertNotNull(CfWarpOverVless.problem(s.copy(workerHost = "")))
        assertEquals(null, CfWarpOverVless.problem(s))
        assertTrue(CfWarpOverVless.isOn(s))
    }
}

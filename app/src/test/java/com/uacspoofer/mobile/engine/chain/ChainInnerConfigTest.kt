package com.uacspoofer.mobile.engine.chain

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChainInnerConfigTest {
    @Test
    fun psiphonDialsThroughTheOuterLeg() {
        val base = JSONObject()
            .put("LocalSocksProxyPort", 41_000)
            .put("UpstreamProxyURL", "socks5://127.0.0.1:1820")
            .put("SplitTunnelRegions", JSONArray().put("IR"))
            .toString()
        val out = JSONObject(ChainInnerConfig.psiphon(base, 40_123))
        assertEquals("socks5://127.0.0.1:40123", out.getString("UpstreamProxyURL"))
        assertEquals(41_000, out.getInt("LocalSocksProxyPort"))
        assertFalse(out.has("SplitTunnelRegions"))
    }

    @Test
    fun torLine() {
        assertEquals("Socks5Proxy 127.0.0.1:40124", ChainInnerConfig.torProxyLine(40_124))
    }

    @Test(expected = IllegalArgumentException::class)
    fun badPortRefused() {
        ChainInnerConfig.psiphon("{}", 0)
    }
}

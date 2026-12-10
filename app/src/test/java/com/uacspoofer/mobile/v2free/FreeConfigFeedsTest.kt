package com.uacspoofer.mobile.v2free

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeConfigFeedsTest {
    @Test fun plainListDedupesByName() {
        val body = """
            vless://id@1.2.3.4:443?security=tls#A
            vless://id@1.2.3.4:443?security=tls#B
            trojan://pw@h:443#x
            junk line
        """.trimIndent()
        val out = FreeConfigFeeds.parse(body)
        assertEquals(2, out.size)
        assertTrue(out[0].startsWith("vless://"))
    }

    @Test fun limitIsRespected() {
        val body = (1..50).joinToString("\n") { "vless://id@10.0.0.$it:443#n" }
        assertEquals(10, FreeConfigFeeds.parse(body, limit = 10).size)
    }

    @Test fun mirrorsIncludeJsdelivr() {
        val m = FreeConfigFeeds.mirrors(FreeConfigFeeds.FEEDS.first())
        assertEquals(3, m.size)
        assertTrue(m[1].startsWith("https://cdn.jsdelivr.net/gh/mahsanet/MahsaFreeConfig@main/"))
    }
}

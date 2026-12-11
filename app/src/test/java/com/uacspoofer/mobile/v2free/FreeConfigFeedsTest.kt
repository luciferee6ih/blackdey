package com.uacspoofer.mobile.v2free

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun mirrorsIncludeJsdelivrThenFallbacks() {
        val feed = FreeConfigFeeds.Feed("x", "x", "a/b/main/top.txt", true, fallbacks = listOf("a/b/main/v/all.txt"))
        val m = FreeConfigFeeds.mirrors(feed)
        assertEquals(6, m.size)
        assertTrue(m[1].startsWith("https://cdn.jsdelivr.net/gh/a/b@main/"))
        assertEquals("https://raw.githubusercontent.com/a/b/main/v/all.txt", m[3])
    }

    @Test fun bundledSourceListIsTheMitFeeds() {
        val text = java.io.File("src/main/assets/${FreeConfigSources.ASSET_PATH}").readText()
        val feeds = FreeConfigSources.parse(text)
        val owners = feeds.map { it.path.substringBefore('/') }.toSet()
        assertEquals(setOf("0xRadikal", "4n0nymou3", "MatinGhanbari", "itsyebekhe"), owners)
        assertTrue(feeds.any { it.defaultOn })
        assertEquals(feeds.size, feeds.map { it.id }.toSet().size)
        assertTrue(feeds.first().fallbacks.isNotEmpty())
    }

    @Test fun badEntriesAreDroppedAndPlaceholderIsNeverFetched() {
        val feeds = FreeConfigSources.parse("""{"feeds":[{"id":"a","path":"o/r/main/f"},{"id":"a","path":"o/r/main/g"},{"id":"","path":"o/r/main/f"},{"id":"b","path":"short"}]}""")
        assertEquals(listOf("a"), feeds.map { it.id })
        assertFalse(FreeConfigSources.remoteConfigured())
        assertTrue(FreeConfigSources.remoteConfigured("https://x.example.com/s.json"))
    }
}

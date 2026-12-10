package com.uacspoofer.mobile.engine.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanIpFeedsTest {
    @Test fun cfFeedKeepsValidUniqueIps() {
        val json = """[{"ip":"104.16.1.1","colo":"FRA","latency":"120"},
            {"ip":"104.16.1.1"},{"ip":"999.1.1.1"},{"nope":1},{"ip":"2606:4700::1","latency":80}]"""
        val out = CleanIpFeeds.parseCfIpv4Feed(json)
        assertEquals(listOf("104.16.1.1", "2606:4700::1"), out.map { it.ip })
        assertEquals(120L, out[0].latencyMs)
        assertTrue(out.all { it.externalOnly })
    }

    @Test fun providerFeedKeepsKnownProvidersOnly() {
        val json = """{"cloudflare":{"ips":["104.16.0.0/13","bad"]},"akamai":{"ips":["1.1.1.1"]},
            "fastly":{"ips":["151.101.0.0/16"]}}"""
        val out = CleanIpFeeds.parseResolvedIpsFeed(json)
        assertEquals(setOf(CdnProvider.CLOUDFLARE, CdnProvider.FASTLY), out.keys)
        assertEquals(listOf("104.16.0.0/13"), out[CdnProvider.CLOUDFLARE])
    }

    @Test fun cacheRoundTrips() {
        val cache = CleanIpFeeds.FeedCache(
            fetchedAtMs = 1_000L,
            cfCandidates = listOf(CleanIpFeeds.FeedCandidate(ip = "104.16.2.2", colo = "AMS")),
            providerEntries = mapOf(CdnProvider.GCORE to listOf("92.223.0.0/16")),
        )
        val back = CleanIpFeeds.parseCache(CleanIpFeeds.cacheToJson(cache))
        assertNotNull(back)
        assertEquals(cache.cfCandidates.map { it.ip }, back!!.cfCandidates.map { it.ip })
        assertEquals(cache.providerEntries, back.providerEntries)
    }

    @Test fun freshnessWindow() {
        val c = CleanIpFeeds.FeedCache(10_000L, emptyList(), emptyMap())
        assertTrue(CleanIpFeeds.isCacheFresh(c, 10_000L + 1_000L))
        assertFalse(CleanIpFeeds.isCacheFresh(c, 10_000L + CleanIpFeeds.REFRESH_INTERVAL_MS))
        assertFalse(CleanIpFeeds.isCacheFresh(c, 5_000L))
    }

    @Test fun rejectsGarbage() {
        assertTrue(CleanIpFeeds.parseCfIpv4Feed("not json").isEmpty())
        assertTrue(CleanIpFeeds.parseResolvedIpsFeed("[]").isEmpty())
        assertFalse(CleanIpFeeds.isValidIpOrCidr("10.0.0.0/33"))
    }
}

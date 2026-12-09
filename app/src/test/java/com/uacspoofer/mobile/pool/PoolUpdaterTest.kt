package com.uacspoofer.mobile.pool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoolUpdaterTest {

    @Test
    fun dueRuleHonorsIntervals() {
        val now = 100_000_000L
        // Neither try nor ok occurred yet (default 0L)
        assertTrue(PoolUpdater.due(now, lastOk = 0L, lastTry = 0L))

        // Tried recently within RETRY_MS (30 mins = 1_800_000 ms)
        assertFalse(PoolUpdater.due(now, lastOk = 0L, lastTry = now - 500_000L))

        // Ok was recently within EVERY_MS (6 hrs = 21_600_000 ms)
        assertFalse(PoolUpdater.due(now, lastOk = now - 1_000_000L, lastTry = now - 2_000_000L))

        // Both retry and every interval elapsed
        val past = now - (PoolUpdater.EVERY_MS + 10_000L)
        assertTrue(PoolUpdater.due(now, lastOk = past, lastTry = past))
    }

    @Test
    fun poolSourcesParseValidAndBadEntries() {
        val json = """
            {
              "v": 1,
              "engines": {
                "argo": [
                  {"telegram": "argo_vpnn"},
                  {"raw": "https://example.com/argo.txt"},
                  {"invalid": 123}
                ],
                "amnezia": [
                  {"raw": "https://example.com/awg.txt"}
                ],
                "outline": []
              }
            }
        """.trimIndent()

        val parsed = PoolSources.parse(json)
        assertEquals(3, parsed.size)

        val argo = parsed["argo"]
        assertNotNull(argo)
        assertEquals(2, argo!!.size)
        assertEquals(PoolSource.Telegram("argo_vpnn"), argo[0])
        assertEquals("https://t.me/s/argo_vpnn", (argo[0] as PoolSource.Telegram).url)
        assertEquals(PoolSource.Raw("https://example.com/argo.txt"), argo[1])

        val amnezia = parsed["amnezia"]
        assertNotNull(amnezia)
        assertEquals(1, amnezia!!.size)
        assertEquals(PoolSource.Raw("https://example.com/awg.txt"), amnezia[0])

        val outline = parsed["outline"]
        assertNotNull(outline)
        assertTrue(outline!!.isEmpty())
    }

    @Test
    fun poolStorageEncodeDecodeRoundTrip() {
        val items = listOf("line1", "line2", "vless://test@1.1.1.1:443")
        val encoded = PoolStorage.encode(items, updated = 123456789L)
        val decoded = PoolStorage.decode(encoded)
        assertNotNull(decoded)
        assertEquals(items, decoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun poolStorageEncodeRefusesEmptyList() {
        PoolStorage.encode(emptyList())
    }

    @Test
    fun poolStorageDecodeMalformedReturnsNull() {
        assertNull(PoolStorage.decode("not a json"))
        assertNull(PoolStorage.decode("{}"))
    }

    @Test
    fun parseHostPortExtractsEndpoints() {
        assertEquals("1.2.3.4" to 443, PoolUpdater.parseHostPort("vless://uuid@1.2.3.4:443?security=tls"))
        assertEquals("sub.domain.com" to 8443, PoolUpdater.parseHostPort("trojan://pwd@sub.domain.com:8443#tag"))
        assertEquals("2001:db8::1" to 51820, PoolUpdater.parseHostPort("vless://uuid@[2001:db8::1]:51820"))
    }
}

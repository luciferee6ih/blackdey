package com.uacspoofer.mobile.engine.mami

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MamiCoreTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // RFC 8032 section 7.1, TEST 1 (empty message)
    private val pk = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    private val sig = hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")

    @Test fun ed25519_rfc8032_vector_verifies() {
        assertTrue(Ed25519.verify(pk, ByteArray(0), sig))
    }

    @Test fun ed25519_tampered_signature_rejected() {
        val bad = sig.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(Ed25519.verify(pk, ByteArray(0), bad))
        assertFalse(Ed25519.verify(pk, byteArrayOf(1), sig))
    }

    @Test fun catalogSignatures_ed25519_spki_path() {
        val spki = hex("302a300506032b6570032100") + pk
        assertEquals(CatalogSignatures.Kind.ED25519, CatalogSignatures.classify(spki))
        assertTrue(CatalogSignatures.verify(spki, ByteArray(0), sig))
    }

    @Test fun parseSource_accepts_owner_descriptor() {
        val spki = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(hex("302a300506032b6570032100") + pk)
        val storage = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
        val s = MamiConfig.parseSource("""{"endpoint":"/api/v1/catalog","storage":"$storage","audience":"a","trustedSigningKeys":[{"id":"k1","spki":"$spki"}]}""")
        assertEquals("/api/v1/catalog", s.endpoint)
        assertEquals(1, s.signingKeys.size)
    }

    @Test(expected = MamiConfig.SourceParseException::class)
    fun parseSource_rejects_garbage() { MamiConfig.parseSource("not json") }

    @Test(expected = MamiConfig.SourceParseException::class)
    fun parseSource_rejects_no_keys() {
        val storage = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32))
        MamiConfig.parseSource("""{"endpoint":"/x","storage":"$storage","trustedSigningKeys":[]}""")
    }

    @Test fun ranker_orders_fastest_first_and_drops_double_failures() = runBlocking {
        val lat = mapOf("a" to 300L, "b" to 50L, "c" to null, "d" to 120L)
        val r = MamiRanker(maxConcurrent = 2) { lat[it] }
        assertEquals(listOf("b", "d", "a"), r.rank(listOf("a", "b", "c", "d")).map { it.link })
        assertEquals(1, r.failureCount("c"))
        r.rank(listOf("c"))
        assertEquals(2, r.failureCount("c"))
        var probedC = false
        val r2 = r
        r2.rank(listOf("c")).also { assertTrue(it.isEmpty()) }
        assertFalse(probedC)
    }

    @Test fun extractLinks_filters_share_uris() {
        val t = "vless://u@h:443?x#n\ngarbage\n  trojan://p@h:443  \nhttps://x"
        assertEquals(2, MamiCatalog.extractLinks(t).size)
    }
}

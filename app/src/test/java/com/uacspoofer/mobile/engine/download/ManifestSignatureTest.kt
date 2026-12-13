package com.uacspoofer.mobile.engine.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ManifestSignatureTest {
    private val keys = TestKeys()
    private val body = TestKeys.manifestJson(
        100,
        TestKeys.entryJson("lantern", ByteArray(10) { it.toByte() }),
        TestKeys.entryJson("geph", ByteArray(20) { 7 }),
    ).toByteArray()

    @Test
    fun validSignatureVerifiesAndParses() {
        val sig = ManifestSignature.fromBase64(keys.publicBase64)
        assertTrue(sig.enabled)
        assertTrue(sig.verify(body, keys.signBase64(body)))
        assertTrue("raw 64-byte signature", sig.verify(body, keys.sign(body)))
        val m = sig.verifiedManifest(body, keys.signBase64(body))
        assertEquals(100L, m.serial)
        assertEquals(listOf("lantern", "geph"), m.entries.map { it.id })
        assertEquals("liblantern.so", m.entry("lantern", "arm64-v8a")!!.lib)
    }

    @Test
    fun signatureFileMayEndWithNewline() {
        val sig = ManifestSignature.fromBase64(keys.publicBase64)
        val withNewline = keys.signBase64(body) + "\n".toByteArray()
        assertTrue(sig.verify(body, withNewline))
    }

    @Test
    fun tamperedManifestIsRejected() {
        val sig = ManifestSignature.fromBase64(keys.publicBase64)
        val goodSig = keys.signBase64(body)
        val tampered = String(body).replace("\"serial\":100", "\"serial\":101").toByteArray()
        assertFalse(sig.verify(tampered, goodSig))
        val flipped = body.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        assertFalse(sig.verify(flipped, goodSig))
        assertFalse(sig.verify(body + " ".toByteArray(), goodSig))
        expectReason(EngineDownloadException.Reason.BAD_SIGNATURE) { sig.verifiedManifest(tampered, goodSig) }
    }

    @Test
    fun wrongKeyIsRejected() {
        val other = TestKeys()
        val sig = ManifestSignature.fromBase64(other.publicBase64)
        assertFalse(sig.verify(body, keys.signBase64(body)))
        expectReason(EngineDownloadException.Reason.BAD_SIGNATURE) { sig.verifiedManifest(body, keys.signBase64(body)) }
    }

    @Test
    fun badSignaturesAreRejected() {
        val sig = ManifestSignature.fromBase64(keys.publicBase64)
        val good = keys.sign(body)
        val flipped = good.copyOf().also { it[5] = (it[5].toInt() xor 0x40).toByte() }
        assertFalse(sig.verify(body, flipped))
        assertFalse("short", sig.verify(body, good.copyOf(63)))
        assertFalse("empty", sig.verify(body, ByteArray(0)))
        assertFalse("garbage text", sig.verify(body, "not a signature!!".toByteArray()))
        assertFalse("zeros", sig.verify(body, ByteArray(64)))
        assertNull(ManifestSignature.decodeSignature("@@@@".toByteArray()))
    }

    @Test
    fun signedNonManifestIsRejected() {
        val sig = ManifestSignature.fromBase64(keys.publicBase64)
        val notManifest = "{\"hello\":1}".toByteArray()
        expectReason(EngineDownloadException.Reason.BAD_SIGNATURE) { sig.verifiedManifest(notManifest, keys.sign(notManifest)) }
    }

    @Test
    fun missingOrInvalidKeyDisablesDownloads() {
        listOf(null, "", "   ", "not-base64!!", "AAAA").forEach { k ->
            val sig = ManifestSignature.fromBase64(k)
            assertFalse("key '$k'", sig.enabled)
            assertFalse(sig.verify(body, keys.sign(body)))
            expectReason(EngineDownloadException.Reason.DISABLED) { sig.verifiedManifest(body, keys.sign(body)) }
        }
    }

    @Test
    fun unsafeEntriesAreDropped() {
        val good = TestKeys.entryJson("ok", ByteArray(4))
        val traversal = good.replace("blackdey-engine-ok-arm64-v8a-1.0.so", "../../evil.so").replace("\"ok\"", "\"bad1\"")
        val noHash = TestKeys.entryJson("bad2", ByteArray(4)).replace(Regex("\"sha256\":\"[0-9a-f]+\""), "\"sha256\":\"xyz\"")
        val zero = TestKeys.entryJson("bad3", ByteArray(0))
        val http = TestKeys.entryJson("plain", ByteArray(4), urls = listOf("http://example.com/x.so", "https://example.com/x.so"))
        val m = EngineManifest.parse(TestKeys.manifestJson(1, good, traversal, noHash, zero, http))
        assertEquals(listOf("ok", "plain"), m.entries.map { it.id })
        assertEquals(listOf("https://example.com/x.so"), m.entry("plain", "arm64-v8a")!!.urls)
    }

    private fun expectReason(reason: EngineDownloadException.Reason, block: () -> Unit) {
        try {
            block()
            fail("expected $reason")
        } catch (e: EngineDownloadException) {
            assertEquals(reason, e.reason)
        }
    }
}

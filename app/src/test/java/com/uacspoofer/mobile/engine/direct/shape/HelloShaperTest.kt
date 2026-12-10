package com.uacspoofer.mobile.engine.direct.shape

import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelloShaperTest {
    @Test
    fun reassemblingChunksYieldsByteIdenticalHandshakePayloadForAllNonPaddingRecipes() {
        val raw = HelloParserTest.buildSampleClientHello("www.youtube.com")
        val expectedHandshake = raw.copyOfRange(5, raw.size)

        for (recipe in ShapeBook.recipes.filter { it.paddingBytes == 0 }) {
            val chunks = HelloShaper.shape(raw, recipe, Random(42))
            assertTrue("Recipe ${recipe.id} must emit chunks", chunks.isNotEmpty())
            assertEquals(0, chunks.first().delayBeforeMs)

            val wire = concatChunks(chunks)
            val reassembledHandshake = extractHandshakeFromTlsRecords(wire)
            assertArrayEquals(
                "Handshake payload mismatch for recipe ${recipe.id}",
                expectedHandshake,
                reassembledHandshake,
            )
        }
    }

    @Test
    fun paddedRecipesProduceValidClientHelloWithPreservedSni() {
        val raw = HelloParserTest.buildSampleClientHello("cloudflare-dns.com")
        for (recipe in ShapeBook.recipes.filter { it.paddingBytes > 0 }) {
            val chunks = HelloShaper.shape(raw, recipe, Random(7))
            val wire = concatChunks(chunks)
            val reassembledHandshake = extractHandshakeFromTlsRecords(wire)

            // Wrap back in a single TLS record and parse it
            val singleRecord = ByteArray(5 + reassembledHandshake.size)
            singleRecord[0] = 0x16
            singleRecord[1] = 0x03
            singleRecord[2] = 0x03
            singleRecord[3] = ((reassembledHandshake.size shr 8) and 0xFF).toByte()
            singleRecord[4] = (reassembledHandshake.size and 0xFF).toByte()
            System.arraycopy(reassembledHandshake, 0, singleRecord, 5, reassembledHandshake.size)

            val parsed = HelloParser.parse(singleRecord)
            assertNotNull("Padded ClientHello must remain valid for ${recipe.id}", parsed)
            assertEquals("cloudflare-dns.com", parsed!!.sniHost)
            assertTrue(parsed.hasPaddingExtension)
        }
    }

    @Test
    fun nonTlsPayloadPassesThroughUnchanged() {
        val http = "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n".toByteArray()
        val chunks = HelloShaper.shape(http, ShapeBook.recipes.first())
        assertEquals(1, chunks.size)
        assertArrayEquals(http, chunks.first().data)
    }

    @Test
    fun firstRecordVersionTweakIsAppliedOnlyToFirstRecord() {
        val raw = HelloParserTest.buildSampleClientHello("example.org")
        val recipe = ShapeBook.findById("s05")!!
        val chunks = HelloShaper.shape(raw, recipe, Random(1))
        val wire = concatChunks(chunks)

        assertEquals(0x16, wire[0].toInt() and 0xFF)
        assertEquals(0x03, wire[1].toInt() and 0xFF)
        assertEquals(0x01, wire[2].toInt() and 0xFF)
    }

    private fun concatChunks(chunks: List<ShapedChunk>): ByteArray {
        val out = ByteArrayOutputStream()
        for (c in chunks) out.write(c.data)
        return out.toByteArray()
    }

    private fun extractHandshakeFromTlsRecords(wire: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var pos = 0
        while (pos < wire.size) {
            assertTrue("Truncated record header at $pos", pos + 5 <= wire.size)
            assertEquals(0x16, wire[pos].toInt() and 0xFF)
            val len = ((wire[pos + 3].toInt() and 0xFF) shl 8) or (wire[pos + 4].toInt() and 0xFF)
            pos += 5
            assertTrue("Record length out of bounds", pos + len <= wire.size)
            out.write(wire, pos, len)
            pos += len
        }
        return out.toByteArray()
    }
}

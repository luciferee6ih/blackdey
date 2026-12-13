package com.uacspoofer.mobile.engine.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class EngineCipherTest {
    private val key = ByteArray(32) { (it * 7).toByte() }

    private fun enc(plain: ByteArray, k: ByteArray = key): ByteArray =
        ByteArrayOutputStream().also { EngineCipher.encrypt(ByteArrayInputStream(plain), plain.size.toLong(), it, k) }.toByteArray()

    private fun dec(data: ByteArray, k: ByteArray = key, size: Long = -1L): Pair<ByteArray, String> {
        val out = ByteArrayOutputStream()
        val sha = EngineCipher.decrypt(ByteArrayInputStream(data), out, k, size)
        return out.toByteArray() to sha
    }

    @Test
    fun roundTripsEverySizeAroundChunkEdges() {
        val c = EngineCipher.CHUNK
        for (n in listOf(0, 1, 100, c - 1, c, c + 1, 2 * c, 3 * c + 17)) {
            val plain = Random(n).nextBytes(n)
            val data = enc(plain)
            assertEquals("size for $n", EngineCipher.encryptedSize(n.toLong()), data.size.toLong())
            val (back, sha) = dec(data, size = n.toLong())
            assertArrayEquals(plain, back)
            assertEquals(TestKeys.sha256(plain), sha)
        }
    }

    @Test
    fun wrongKeyChangedByteTruncationAndExtraBytesAreRefused() {
        val plain = Random(1).nextBytes(3 * EngineCipher.CHUNK + 5)
        val data = enc(plain)
        expectFail { dec(data, k = ByteArray(32)) }
        expectFail { dec(data.copyOf().also { it[EngineCipher.HEADER_BYTES + 10] = (it[EngineCipher.HEADER_BYTES + 10] + 1).toByte() }) }
        expectFail { dec(data.copyOf().also { it[6] = (it[6] + 1).toByte() }) } // header (nonce prefix) is authenticated
        expectFail { dec(data.copyOf(data.size - 1)) }
        // Dropping the whole last chunk: the chunk before it was not marked last.
        val lastChunk = 5 + 16
        expectFail { dec(data.copyOf(data.size - lastChunk)) }
        expectFail { dec(data + byteArrayOf(0)) }
        expectFail { dec(data, size = plain.size + 1L) }
        expectFail { dec(Random(2).nextBytes(100)) }
    }

    @Test
    fun sameInputEncryptsDifferentlyEachTime() {
        val plain = Random(3).nextBytes(1000)
        assertEquals(false, enc(plain).contentEquals(enc(plain)))
    }

    private fun expectFail(block: () -> Unit) {
        try {
            block()
            fail("expected a refusal")
        } catch (_: EngineCipher.DecryptException) {
        }
    }
}

package com.uacspoofer.mobile.engine.download

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * How a downloaded engine library is kept on disk: encrypted, so the file in the app's storage is
 * never a loadable library by itself. It is decrypted only inside the engine host process, just
 * before it is loaded, into a private file that is deleted as soon as it is mapped.
 *
 * Format (streamed, constant memory; AES-256-GCM in chunks so a 25 MB engine never sits in RAM):
 *
 *     header  = "BDE1" | version (1 byte = 1) | nonce prefix (7 random bytes) | plaintext size (8 bytes, big endian)
 *     chunk i = AES-GCM(key, nonce = prefix | i (4 bytes BE) | last (1 byte: 1 on the final chunk, else 0),
 *                       aad = header, plaintext up to [CHUNK] bytes) -> ciphertext + 16-byte tag
 *
 * Every chunk is authenticated, the chunk number and the "last" flag are in its nonce (no
 * reordering, no truncation), and the header (with the size) is authenticated by every chunk.
 * Pure JVM (javax.crypto), unit-tested.
 */
object EngineCipher {
    const val CHUNK = 64 * 1024
    private const val TAG_BYTES = 16
    private const val PREFIX_BYTES = 7
    private val MAGIC = byteArrayOf('B'.code.toByte(), 'D'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
    private const val VERSION: Byte = 1
    const val HEADER_BYTES = 4 + 1 + PREFIX_BYTES + 8

    class DecryptException(message: String) : IOException(message)

    /** Size of the encrypted file for [plainSize] bytes of library. */
    fun encryptedSize(plainSize: Long): Long {
        val chunks = if (plainSize == 0L) 1L else (plainSize + CHUNK - 1) / CHUNK
        return HEADER_BYTES + plainSize + chunks * TAG_BYTES
    }

    /** Encrypts [input] ([plainSize] bytes) to [output]. Throws when the input is not exactly [plainSize] bytes. */
    fun encrypt(input: InputStream, plainSize: Long, output: OutputStream, key: ByteArray, random: SecureRandom = SecureRandom()) {
        require(key.size == 32) { "engine key must be 32 bytes" }
        require(plainSize >= 0) { "negative size" }
        val prefix = ByteArray(PREFIX_BYTES).also { random.nextBytes(it) }
        val header = header(prefix, plainSize)
        output.write(header)
        val keySpec = SecretKeySpec(key, "AES")
        val buf = ByteArray(CHUNK)
        var remaining = plainSize
        var index = 0
        while (true) {
            val want = minOf(CHUNK.toLong(), remaining).toInt()
            readFully(input, buf, want)
            remaining -= want
            val last = remaining == 0L
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BYTES * 8, nonce(prefix, index, last)))
            cipher.updateAAD(header)
            output.write(cipher.doFinal(buf, 0, want))
            index++
            if (last) break
        }
        if (input.read() != -1) throw IOException("input longer than $plainSize bytes")
    }

    /**
     * Decrypts [input] to [output], hashing the plaintext as it goes. Returns the plaintext
     * SHA-256 (lowercase hex). Throws [DecryptException] on a wrong key, a changed byte, a
     * truncated or extended file, or a size other than [expectedSize] (when given).
     */
    fun decrypt(input: InputStream, output: OutputStream, key: ByteArray, expectedSize: Long = -1L): String {
        require(key.size == 32) { "engine key must be 32 bytes" }
        val header = ByteArray(HEADER_BYTES)
        try {
            readFully(input, header, HEADER_BYTES)
        } catch (_: IOException) {
            throw DecryptException("not an engine file")
        }
        if (!header.copyOfRange(0, 4).contentEquals(MAGIC) || header[4] != VERSION) throw DecryptException("not an engine file")
        val prefix = header.copyOfRange(5, 5 + PREFIX_BYTES)
        val plainSize = ByteBuffer.wrap(header, 5 + PREFIX_BYTES, 8).long
        if (plainSize < 0 || (expectedSize >= 0 && plainSize != expectedSize)) throw DecryptException("size mismatch")
        val keySpec = SecretKeySpec(key, "AES")
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(CHUNK + TAG_BYTES)
        var remaining = plainSize
        var index = 0
        while (true) {
            val want = minOf(CHUNK.toLong(), remaining).toInt()
            try {
                readFully(input, buf, want + TAG_BYTES)
            } catch (_: IOException) {
                throw DecryptException("engine file is truncated")
            }
            remaining -= want
            val last = remaining == 0L
            val plain = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BYTES * 8, nonce(prefix, index, last)))
                cipher.updateAAD(header)
                cipher.doFinal(buf, 0, want + TAG_BYTES)
            } catch (_: AEADBadTagException) {
                throw DecryptException("engine file failed authentication")
            } catch (_: javax.crypto.BadPaddingException) {
                throw DecryptException("engine file failed authentication")
            }
            md.update(plain)
            output.write(plain)
            index++
            if (last) break
        }
        if (input.read() != -1) throw DecryptException("engine file has extra bytes")
        return FileCheck.hex(md.digest())
    }

    /** Encrypts [plain] into [target] (through a temp file, then renamed). Returns the encrypted size. */
    fun writeEncrypted(plain: File, target: File, key: ByteArray): Long {
        val tmp = File(target.path + ".tmp")
        tmp.delete()
        try {
            FileInputStream(plain).use { fin ->
                FileOutputStream(tmp).use { fout ->
                    val out = fout.buffered(CHUNK)
                    encrypt(fin.buffered(CHUNK), plain.length(), out, key)
                    out.flush()
                    fout.fd.sync()
                }
            }
            if (target.exists()) {
                target.setWritable(true, true)
                target.delete()
            }
            if (!tmp.renameTo(target)) throw IOException("could not move ${tmp.name}")
            return target.length()
        } finally {
            tmp.delete()
        }
    }

    /**
     * Decrypts [encrypted] into [target] and checks the plaintext against [expectedSize] and
     * [expectedSha256]. On any failure [target] is deleted and the exception says why
     * ([DecryptException] for a bad file or key, [HashMismatchException] for wrong bytes).
     */
    fun decryptToFile(encrypted: File, target: File, key: ByteArray, expectedSize: Long, expectedSha256: String) {
        target.delete()
        try {
            val sha = FileInputStream(encrypted).use { fin ->
                FileOutputStream(target).use { fout ->
                    val out = fout.buffered(CHUNK)
                    val h = decrypt(fin.buffered(CHUNK), out, key, expectedSize)
                    out.flush()
                    h
                }
            }
            if (!sha.equals(expectedSha256.trim(), ignoreCase = true)) throw HashMismatchException()
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    class HashMismatchException : IOException("SHA-256 mismatch")

    private fun header(prefix: ByteArray, plainSize: Long): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).put(prefix).putLong(plainSize).array()

    private fun nonce(prefix: ByteArray, index: Int, last: Boolean): ByteArray =
        ByteBuffer.allocate(12).put(prefix).putInt(index).put(if (last) 1.toByte() else 0.toByte()).array()

    private fun readFully(input: InputStream, buf: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) throw IOException("unexpected end of input")
            off += n
        }
    }
}

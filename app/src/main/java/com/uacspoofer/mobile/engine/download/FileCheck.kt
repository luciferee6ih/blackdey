package com.uacspoofer.mobile.engine.download

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Size and SHA-256 checks for engine files. Hashing streams the file through a small buffer, so a
 * 25 MB engine costs a few ms of CPU and no extra memory.
 */
object FileCheck {
    /** Read buffer: small on purpose (the check runs before every engine start). */
    const val BUFFER_BYTES = 16 * 1024

    enum class Result { OK, MISSING, SIZE_MISMATCH, HASH_MISMATCH }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0f])
        }
        return out.toString()
    }

    /** Size first (free), then the full SHA-256. */
    fun check(file: File, expectedSize: Long, expectedSha256: String): Result {
        if (!file.isFile) return Result.MISSING
        if (file.length() != expectedSize) return Result.SIZE_MISMATCH
        return if (sha256(file).equals(expectedSha256.trim(), ignoreCase = true)) Result.OK else Result.HASH_MISMATCH
    }

    /** Throws [EngineDownloadException] unless [file] matches. */
    fun require(file: File, expectedSize: Long, expectedSha256: String) {
        when (check(file, expectedSize, expectedSha256)) {
            Result.OK -> Unit
            Result.MISSING -> throw EngineDownloadException(EngineDownloadException.Reason.SIZE_MISMATCH, "missing")
            Result.SIZE_MISMATCH -> throw EngineDownloadException(EngineDownloadException.Reason.SIZE_MISMATCH, "${file.length()}/$expectedSize")
            Result.HASH_MISMATCH -> throw EngineDownloadException(EngineDownloadException.Reason.HASH_MISMATCH)
        }
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

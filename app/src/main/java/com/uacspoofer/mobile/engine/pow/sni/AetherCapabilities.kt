package com.uacspoofer.mobile.engine.pow.sni

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

object AetherCapabilities {
    private const val LIB_AETHER = "libaether.so"
    private const val LIB_DIRECT = "libDirect.so"
    private const val CONNECT_SNI_CAPABILITY = "connect_sni"
    private const val CHUNK_SIZE = 64 * 1024

    private val connectSniCache = ConcurrentHashMap<String, Boolean>()

    fun supportsConnectSni(context: Context): Boolean {
        val dir = runCatching { context.applicationInfo?.nativeLibraryDir }.getOrNull() ?: return false
        if (dir.isBlank()) return false
        return supportsConnectSniInDir(File(dir))
    }

    fun supportsConnectSniInDir(nativeLibraryDir: File): Boolean =
        libraryHasConnectSni(File(nativeLibraryDir, LIB_AETHER))

    /**
     * The DIRECT core (libDirect.so) reads the same start options as WARP's and rejects a key it
     * does not know, so `connect_sni` may only be sent when the packaged build has it.
     */
    fun directSupportsConnectSni(context: Context): Boolean {
        val dir = runCatching { context.applicationInfo?.nativeLibraryDir }.getOrNull() ?: return false
        if (dir.isBlank()) return false
        return libraryHasConnectSni(File(dir, LIB_DIRECT))
    }

    private fun libraryHasConnectSni(soFile: File): Boolean {
        val key = soFile.absolutePath
        connectSniCache[key]?.let { return it }
        val detected = fileContainsAscii(soFile, CONNECT_SNI_CAPABILITY)
        connectSniCache.putIfAbsent(key, detected)
        return connectSniCache[key] ?: detected
    }

    internal fun fileContainsAscii(file: File, needle: String): Boolean {
        if (!file.isFile || !file.canRead() || needle.isEmpty()) return false
        val target = needle.toByteArray(Charsets.US_ASCII)
        val overlap = target.size - 1
        return runCatching {
            FileInputStream(file).use { input ->
                val buffer = ByteArray(CHUNK_SIZE + overlap)
                var carried = 0
                while (true) {
                    val read = input.read(buffer, carried, CHUNK_SIZE)
                    if (read <= 0) break
                    val total = carried + read
                    if (indexOfBytes(buffer, total, target) >= 0) return true
                    if (overlap > 0 && total >= overlap) {
                        System.arraycopy(buffer, total - overlap, buffer, 0, overlap)
                        carried = overlap
                    } else {
                        carried = total
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    internal fun clearCacheForTest() {
        connectSniCache.clear()
    }

    private fun indexOfBytes(haystack: ByteArray, length: Int, needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        if (length < needle.size) return -1
        val limit = length - needle.size
        outer@ for (i in 0..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}

package com.uacspoofer.mobile.engine.addon

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** A failure whose message is already a Persian sentence for the user. */
class AddonDownloadException(message: String) : Exception(message)

/**
 * Downloads one file over a list of mirror URLs, robust to a filtered, flaky line:
 *
 *  - URLs are tried in order; a URL that answers 404/403/410 or a non-file (an HTML block page)
 *    is skipped at once.
 *  - The bytes already on disk (`<dest>.part`) are kept across drops and runs and the next try
 *    asks only for the rest (HTTP Range). A server that ignores the range (200 instead of 206)
 *    starts the file over; a Content-Range that does not start where the part ends is refused.
 *  - A drop is retried on the same URL with a growing pause; only drops that brought nothing new
 *    count, and [triesPerUrl] of those move on to the next URL. So a big file on a line that
 *    falls every minute still finishes.
 *  - When the manifest gave them, the size and SHA-256 of the whole file decide before it takes
 *    its real name; wrong bytes are deleted, never resumed.
 */
class AddonDownloader(
    private val client: () -> OkHttpClient,
    private val triesPerUrl: Int = 3,
    private val maxBytes: Long = 200L * 1024 * 1024,
    private val backoff: (Int) -> Unit = { attempt -> Thread.sleep(1_500L * attempt) },
) {
    /**
     * Downloads to [dest]. [onProgress] gets (bytes, total or -1). [cancelled] is polled while
     * reading. Returns [dest]. Throws [AddonDownloadException] when every URL failed.
     */
    fun download(
        urls: List<String>,
        dest: File,
        expectedSize: Long = 0L,
        expectedSha256: String? = null,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): File {
        require(urls.isNotEmpty()) { "no URL" }
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        val tag = File(dest.path + ".part.id")
        // The part belongs to one published file: another size or digest means another version.
        val id = "${expectedSha256.orEmpty()}|$expectedSize|${dest.name}"
        if (!tag.exists() || runCatching { tag.readText() }.getOrNull() != id) {
            part.delete()
            tag.writeText(id)
        }
        var lastError: String? = null
        var allMissing = true
        for (url in urls) {
            var drops = 0
            while (true) {
                if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                val before = part.length()
                try {
                    fetch(url, part, expectedSize, onProgress, cancelled)
                    verify(part, expectedSize, expectedSha256)
                    dest.delete()
                    if (!part.renameTo(dest)) throw AddonDownloadException("فایل دانلودشده ذخیره نشد")
                    tag.delete()
                    return dest
                } catch (e: SkipUrl) {
                    lastError = e.message
                    if (e.message != "HTTP 404") allMissing = false
                    break
                } catch (e: BadBytes) {
                    part.delete()
                    lastError = e.message
                    allMissing = false
                    break
                } catch (e: IOException) {
                    lastError = e.message ?: e.javaClass.simpleName
                    allMissing = false
                    if (part.length() > before) drops = 0 else drops++
                    if (drops >= triesPerUrl) break
                    backoff(drops.coerceAtLeast(1))
                }
            }
        }
        throw AddonDownloadException(
            if (allMissing) "این افزونه هنوز روی هیچ‌کدام از آینه‌ها منتشر نشده است (404)"
            else "دانلود از همهٔ آینه‌ها ناموفق بود" + (lastError?.let { " ($it)" } ?: ""),
        )
    }

    private class SkipUrl(message: String) : Exception(message)
    private class BadBytes(message: String) : Exception(message)

    private fun fetch(
        url: String,
        part: File,
        expectedSize: Long,
        onProgress: (Long, Long) -> Unit,
        cancelled: () -> Boolean,
    ) {
        val have = part.length()
        if (expectedSize > 0 && have == expectedSize) return
        if (expectedSize > 0 && have > expectedSize) part.delete()
        val start = part.length()
        val req = Request.Builder().url(url)
            .header("User-Agent", "Blackdey-Android-Addons")
            .header("Accept-Encoding", "identity")
            .apply { if (start > 0) header("Range", "bytes=$start-") }
            .build()
        // A client per connection, so it sees the network as it is now.
        client().newCall(req).execute().use { resp ->
            val code = resp.code
            if (code == 416 && start > 0) { part.delete(); throw IOException("HTTP 416") }
            if (code == 404 || code == 403 || code == 410 || code == 401) throw SkipUrl("HTTP $code")
            if (code >= 500 || code == 429 || code == 408) throw IOException("HTTP $code")
            if (!resp.isSuccessful) throw SkipUrl("HTTP $code")
            val type = resp.header("Content-Type").orEmpty().lowercase()
            if (type.startsWith("text/html")) throw SkipUrl("not a file (block page?)")
            val append = code == 206 && start > 0
            if (append) {
                val cr = resp.header("Content-Range").orEmpty()
                if (!cr.startsWith("bytes $start-")) { part.delete(); throw IOException("range mismatch") }
            }
            val body = resp.body ?: throw IOException("empty body")
            val offset = if (append) start else 0L
            val total = when {
                expectedSize > 0 -> expectedSize
                body.contentLength() > 0 -> body.contentLength() + offset
                else -> -1L
            }
            if (total > maxBytes) throw BadBytes("فایل افزونه بیش از حد بزرگ است")
            var got = offset
            onProgress(got, total)
            body.byteStream().use { input ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (got > maxBytes) throw BadBytes("فایل افزونه بیش از حد بزرگ است")
                        onProgress(got, total)
                    }
                }
            }
            if (expectedSize > 0 && got < expectedSize) throw IOException("short read ($got/$expectedSize)")
        }
    }

    private fun verify(part: File, expectedSize: Long, expectedSha256: String?) {
        if (expectedSize > 0 && part.length() != expectedSize) {
            throw BadBytes("دانلود ناقص ماند (${part.length()}/$expectedSize)")
        }
        if (expectedSha256 != null && sha256(part) != expectedSha256.lowercase()) {
            throw BadBytes("هش فایل با فهرست افزونه‌ها نمی‌خواند؛ استفاده نشد")
        }
    }

    companion object {
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

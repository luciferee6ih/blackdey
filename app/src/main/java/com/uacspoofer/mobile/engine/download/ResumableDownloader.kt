package com.uacspoofer.mobile.engine.download

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/** One HTTP GET, as the downloader needs it. Implemented with OkHttp in the app, faked in tests. */
fun interface HttpFetcher {
    /** GET [url]; when [rangeStart] > 0 the request carries `Range: bytes=<rangeStart>-`. */
    @Throws(IOException::class)
    fun get(url: String, rangeStart: Long): HttpResponse
}

class HttpResponse(
    val code: Int,
    val contentType: String?,
    val contentRange: String?,
    /** -1 when unknown. */
    val contentLength: Long,
    val body: InputStream,
) : Closeable {
    override fun close() {
        runCatching { body.close() }
    }
}

/**
 * Downloads one file over a list of mirror URLs on a flaky, filtered line (same rules as the
 * add-on downloader, without Android types so it is unit tested):
 *
 *  - URLs are tried in order; 401/403/404/410, any other 4xx, or an HTML block page skip the URL.
 *  - Bytes already on disk (`<dest>.part`) are kept across drops and runs; the next request asks
 *    only for the rest (HTTP Range). A server that answers 200 to a range starts the file over; a
 *    206 whose Content-Range does not start where the part ends is refused and the part dropped.
 *  - A drop (IOException, 5xx, 408, 429) is retried on the same URL after [backoff]; only drops that
 *    brought no new bytes count, and [triesPerUrl] of those move on to the next URL.
 *  - The whole list is walked [passes] times before giving up.
 *  - The finished part must match [expectedSize] and [expectedSha256] before it takes its real
 *    name; wrong bytes are deleted, never resumed. The part is bound to that size + digest, so a
 *    newer version never resumes on top of older bytes.
 */
class ResumableDownloader(
    private val fetcher: HttpFetcher,
    private val triesPerUrl: Int = 3,
    private val passes: Int = 2,
    private val maxBytes: Long = EngineManifest.MAX_LIB_BYTES,
    /** Pause before retry number [attempt] (1-based); tests pass a no-op. */
    private val backoff: (Int) -> Unit = { attempt -> Thread.sleep(minOf(30_000L, 1_500L * (1L shl (attempt - 1).coerceIn(0, 4)))) },
    private val bufferBytes: Int = 32 * 1024,
) {
    fun download(
        urls: List<String>,
        dest: File,
        expectedSize: Long,
        expectedSha256: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): File {
        val list = urls.distinct()
        if (list.isEmpty()) throw EngineDownloadException(EngineDownloadException.Reason.ALL_MIRRORS_FAILED, "no URL")
        if (expectedSize > maxBytes) throw EngineDownloadException(EngineDownloadException.Reason.TOO_LARGE)
        dest.parentFile?.mkdirs()
        val part = partFile(dest)
        val tag = File(dest.path + ".part.id")
        val id = "${expectedSha256.lowercase()}|$expectedSize|${dest.name}"
        if (!tag.exists() || runCatching { tag.readText() }.getOrNull() != id) {
            part.delete()
            try {
                tag.writeText(id)
            } catch (e: IOException) {
                throw EngineDownloadException(EngineDownloadException.Reason.STORAGE, e.message)
            }
        }
        var lastError: String? = null
        var allMissing = true
        for (pass in 0 until passes.coerceAtLeast(1)) {
            if (pass > 0) backoff(triesPerUrl + pass)
            for (url in list) {
                var drops = 0
                while (true) {
                    if (cancelled()) throw EngineDownloadException(EngineDownloadException.Reason.CANCELLED)
                    val before = part.length()
                    try {
                        fetch(url, part, expectedSize, onProgress, cancelled)
                        FileCheck.require(part, expectedSize, expectedSha256)
                        dest.delete()
                        if (!part.renameTo(dest)) throw EngineDownloadException(EngineDownloadException.Reason.STORAGE, "rename")
                        tag.delete()
                        return dest
                    } catch (e: SkipUrl) {
                        lastError = e.message
                        if (e.code != 404) allMissing = false
                        break
                    } catch (e: EngineDownloadException) {
                        when (e.reason) {
                            EngineDownloadException.Reason.SIZE_MISMATCH,
                            EngineDownloadException.Reason.HASH_MISMATCH,
                            EngineDownloadException.Reason.TOO_LARGE,
                            -> {
                                // Wrong bytes from this mirror: drop them and try the next one.
                                part.delete()
                                lastError = e.reason.name
                                allMissing = false
                                break
                            }
                            else -> throw e
                        }
                    } catch (e: IOException) {
                        lastError = e.message ?: e.javaClass.simpleName
                        allMissing = false
                        if (part.length() > before) drops = 0 else drops++
                        if (drops >= triesPerUrl) break
                        backoff(drops.coerceAtLeast(1))
                    }
                }
            }
            if (allMissing) break // nothing published anywhere: another pass will not change that
        }
        throw EngineDownloadException(
            if (allMissing) EngineDownloadException.Reason.NOT_PUBLISHED else EngineDownloadException.Reason.ALL_MIRRORS_FAILED,
            lastError,
        )
    }

    private class SkipUrl(val code: Int, message: String) : Exception(message)

    private fun fetch(
        url: String,
        part: File,
        expectedSize: Long,
        onProgress: (Long, Long) -> Unit,
        cancelled: () -> Boolean,
    ) {
        if (part.length() == expectedSize) return
        if (part.length() > expectedSize) part.delete()
        val start = part.length()
        fetcher.get(url, start).use { resp ->
            val code = resp.code
            if (code == 416 && start > 0) {
                part.delete()
                throw IOException("HTTP 416")
            }
            if (code >= 500 || code == 429 || code == 408) throw IOException("HTTP $code")
            if (code !in 200..299) throw SkipUrl(code, "HTTP $code")
            if (resp.contentType.orEmpty().lowercase().startsWith("text/html")) throw SkipUrl(0, "not a file (block page?)")
            // 200 to a range request: the server ignored it, so the file starts over.
            val append = code == 206 && start > 0
            if (append) {
                val cr = resp.contentRange.orEmpty()
                if (!cr.startsWith("bytes $start-")) {
                    part.delete()
                    throw IOException("range mismatch")
                }
            }
            val offset = if (append) start else 0L
            if (resp.contentLength > 0 && resp.contentLength + offset > maxBytes) {
                throw EngineDownloadException(EngineDownloadException.Reason.TOO_LARGE)
            }
            var got = offset
            onProgress(got, expectedSize)
            resp.body.use { input ->
                try {
                    FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(bufferBytes)
                        while (true) {
                            if (cancelled()) throw EngineDownloadException(EngineDownloadException.Reason.CANCELLED)
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (got > expectedSize || got > maxBytes) {
                                throw EngineDownloadException(EngineDownloadException.Reason.SIZE_MISMATCH, "too long")
                            }
                            onProgress(got, expectedSize)
                        }
                    }
                } catch (e: java.io.FileNotFoundException) {
                    throw EngineDownloadException(EngineDownloadException.Reason.STORAGE, e.message)
                }
            }
            if (got < expectedSize) throw IOException("short read ($got/$expectedSize)")
        }
    }

    companion object {
        fun partFile(dest: File): File = File(dest.path + ".part")
    }
}

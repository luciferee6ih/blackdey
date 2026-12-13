package com.uacspoofer.mobile.engine.download

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.random.Random

/**
 * The real [OkHttpFetcher] against a local HTTP server that honours (or ignores) Range, so the
 * resume path is checked over actual HTTP, not only through the fake. Plain http on loopback is
 * fine here: the https rule lives in the URL lists, not in the fetcher.
 */
class LocalHttpServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = Random(3).nextBytes(200_000)
    private val sha = TestKeys.sha256(bytes)
    private lateinit var server: HttpServer
    private val ranges: MutableList<String?> = Collections.synchronizedList(ArrayList())
    private var base = ""

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ranged/lib.so") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull()
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            if (from != null && from in 1 until bytes.size) {
                ex.responseHeaders.add("Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
                ex.sendResponseHeaders(206, (bytes.size - from).toLong())
                ex.responseBody.use { it.write(bytes, from, bytes.size - from) }
            } else {
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        server.createContext("/plain/lib.so") { ex ->
            ranges += ex.requestHeaders.getFirst("Range")
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/gone/lib.so") { ex ->
            ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun stop() {
        server.stop(0)
    }

    private val client = OkHttpClient()
    private fun downloader() = ResumableDownloader(OkHttpFetcher { client }, backoff = {})

    private fun seed(dest: java.io.File, n: Int) {
        dest.parentFile.mkdirs()
        ResumableDownloader.partFile(dest).writeBytes(bytes.copyOf(n))
        java.io.File(dest.path + ".part.id").writeText("$sha|${bytes.size}|${dest.name}")
    }

    @Test
    fun resumesOverHttpWithRange() {
        val dest = tmp.root.resolve("a/lib.so")
        seed(dest, 64_000)
        downloader().download(listOf("$base/ranged/lib.so"), dest, bytes.size.toLong(), sha)
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(listOf<String?>("bytes=64000-"), ranges.toList())
    }

    @Test
    fun serverWithoutRangeSupportRestarts() {
        val dest = tmp.root.resolve("b/lib.so")
        seed(dest, 64_000)
        downloader().download(listOf("$base/plain/lib.so"), dest, bytes.size.toLong(), sha)
        assertArrayEquals(bytes, dest.readBytes())
    }

    @Test
    fun missingMirrorFallsThrough() {
        val dest = tmp.root.resolve("c/lib.so")
        downloader().download(listOf("$base/gone/lib.so", "$base/ranged/lib.so"), dest, bytes.size.toLong(), sha)
        assertArrayEquals(bytes, dest.readBytes())
    }
}

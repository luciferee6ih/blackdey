package com.uacspoofer.mobile.engine.download

import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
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
    private lateinit var server: ServerSocket
    private val ranges: MutableList<String?> = Collections.synchronizedList(ArrayList())
    private var base = ""

    // A small HTTP/1.1 server on a plain socket: the JDK's com.sun.net.httpserver is not on the
    // Android unit-test classpath. One request per connection (Connection: close).
    @Before
    fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread({
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                Thread({ runCatching { serve(socket) }; runCatching { socket.close() } }, "test-http").apply { isDaemon = true }.start()
            }
        }, "test-http-accept").apply { isDaemon = true }.start()
        base = "http://127.0.0.1:${server.localPort}"
    }

    private fun serve(socket: Socket) {
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = input.readLine()?.split(' ')?.getOrNull(1) ?: return
        var range: String? = null
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0 && line.substring(0, colon).trim().equals("Range", ignoreCase = true)) {
                range = line.substring(colon + 1).trim()
            }
        }
        val out = socket.getOutputStream()
        when (path) {
            "/ranged/lib.so" -> {
                ranges += range
                val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull()
                if (from != null && from in 1 until bytes.size) {
                    respond(out, "206 Partial Content", bytes, from, "Content-Range: bytes $from-${bytes.size - 1}/${bytes.size}")
                } else {
                    respond(out, "200 OK", bytes, 0)
                }
            }
            "/plain/lib.so" -> {
                ranges += range
                respond(out, "200 OK", bytes, 0)
            }
            else -> respond(out, "404 Not Found", ByteArray(0), 0)
        }
    }

    private fun respond(out: OutputStream, status: String, body: ByteArray, from: Int, extra: String? = null) {
        val length = body.size - from
        val head = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (extra != null) append(extra).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body, from, length)
        out.flush()
    }

    @After
    fun stop() {
        server.close()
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

package com.uacspoofer.mobile.engine.addon

import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

class AddonDownloaderTest {
    private lateinit var server: TinyServer
    private lateinit var dir: File
    private val payload = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val flakyHits = AtomicInteger()
    private val rangeRequests = AtomicInteger()

    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
    private fun downloader() = AddonDownloader({ client }, triesPerUrl = 3, backoff = {})
    private fun url(path: String) = "http://127.0.0.1:${server.port}$path"

    /** A minimal HTTP/1.1 server on a loopback socket (one request per connection). */
    private inner class TinyServer {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        private val thread = Thread {
            while (!socket.isClosed) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                Thread { runCatching { c.use { handle(it) } } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true; start() }

        fun stop() = socket.close()

        private fun handle(c: Socket) {
            val reader = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
            val headers = HashMap<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
            }
            val out = c.getOutputStream()
            fun head(code: Int, reason: String, extra: Map<String, String>, length: Int) {
                val sb = StringBuilder("HTTP/1.1 $code $reason\r\n")
                extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
                sb.append("Content-Length: $length\r\nConnection: close\r\n\r\n")
                out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            }
            when {
                path.startsWith("/missing/") -> head(404, "Not Found", emptyMap(), 0)
                path.startsWith("/html/") -> {
                    val b = "<html>blocked</html>".toByteArray()
                    head(200, "OK", mapOf("Content-Type" to "text/html"), b.size); out.write(b)
                }
                path.startsWith("/bad/") -> {
                    head(200, "OK", mapOf("Content-Type" to "application/octet-stream"), payload.size); out.write(ByteArray(payload.size))
                }
                path.startsWith("/ok/") -> serve(out, headers["range"], dropAfter = null, ::head)
                // The first two connections drop after 100 kB; ranges continue the file.
                path.startsWith("/flaky/") -> serve(out, headers["range"], if (flakyHits.incrementAndGet() <= 2) 100_000 else null, ::head)
                else -> head(404, "Not Found", emptyMap(), 0)
            }
            out.flush()
        }

        private fun serve(
            out: java.io.OutputStream,
            range: String?,
            dropAfter: Int?,
            head: (Int, String, Map<String, String>, Int) -> Unit,
        ) {
            val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
            if (range != null) rangeRequests.incrementAndGet()
            val body = payload.copyOfRange(start, payload.size)
            val type = "Content-Type" to "application/vnd.android.package-archive"
            if (start > 0) {
                head(206, "Partial Content", mapOf(type, "Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"), body.size)
            } else {
                head(200, "OK", mapOf(type), body.size)
            }
            out.write(body, 0, if (dropAfter != null) minOf(dropAfter, body.size) else body.size)
        }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("addon-dl").toFile()
        server = TinyServer()
    }

    @After
    fun tearDown() {
        server.stop()
        dir.deleteRecursively()
    }

    @Test
    fun skipsDeadAndBlockedMirrorsAndVerifiesTheDigest() {
        val dest = File(dir, "a.apk")
        downloader().download(listOf(url("/missing/a.apk"), url("/html/a.apk"), url("/ok/a.apk")), dest, payload.size.toLong(), sha)
        assertArrayEquals(payload, dest.readBytes())
        assertFalse(File(dest.path + ".part").exists())
    }

    @Test
    fun resumesWithRangeAfterDrops() {
        val dest = File(dir, "b.apk")
        downloader().download(listOf(url("/flaky/b.apk")), dest, payload.size.toLong(), sha)
        assertArrayEquals(payload, dest.readBytes())
        assertTrue("expected ranged requests", rangeRequests.get() >= 1)
    }

    @Test
    fun wrongBytesAreRejectedAndTheNextMirrorIsUsed() {
        val dest = File(dir, "c.apk")
        downloader().download(listOf(url("/bad/c.apk"), url("/ok/c.apk")), dest, payload.size.toLong(), sha)
        assertArrayEquals(payload, dest.readBytes())
    }

    @Test
    fun allMissingSaysNotPublished() {
        val e = assertThrows(AddonDownloadException::class.java) {
            downloader().download(listOf(url("/missing/d.apk")), File(dir, "d.apk"))
        }
        assertTrue(e.message!!, e.message!!.contains("404"))
    }

    @Test
    fun digestMismatchFails() {
        assertThrows(AddonDownloadException::class.java) {
            downloader().download(listOf(url("/bad/e.apk")), File(dir, "e.apk"), payload.size.toLong(), sha)
        }
        assertFalse(File(dir, "e.apk").exists())
    }

    @Test
    fun manifestParsesAndUrlsAreOrdered() {
        val m = AddonManifest.parse(
            """{"schema":1,"version":"1.0.4","addons":[
              {"id":"geph","abi":"arm64-v8a","file":"blackdey-addon-geph-arm64-v8a.apk","size":10,"sha256":"${sha.uppercase()}","urls":["https://own.example/g.apk","http://insecure.example/g.apk"]},
              {"id":"bad","abi":"arm64-v8a","file":"../x.apk"}]}""",
        )
        val e = m.entry("geph", "arm64-v8a")!!
        assertEquals(sha, e.sha256)
        assertEquals(listOf("https://own.example/g.apk"), e.urls)
        assertEquals(null, m.entry("bad", "arm64-v8a"))
        val urls = AddonHosting.fileUrls(e.file, e, "https://mirror.example/addons", "https://proxy.example.workers.dev")
        assertEquals("https://own.example/g.apk", urls.first())
        assertTrue(urls.contains(AddonHosting.BASES.first() + e.file))
        assertTrue(urls.contains("https://mirror.example/addons/" + e.file))
        assertTrue(urls.contains("https://proxy.example.workers.dev/" + AddonHosting.BASES.first() + e.file))
        assertEquals(urls.size, urls.toSet().size)
        assertTrue(urls.all { it.startsWith("https://") })
        // Built-in mirrors come before the user's mirror, and plain before the Worker.
        assertTrue(urls.indexOf(AddonHosting.BASES.last() + e.file) < urls.indexOf("https://mirror.example/addons/" + e.file))
        assertTrue(urls.indexOf("https://mirror.example/addons/" + e.file) < urls.indexOfFirst { it.startsWith("https://proxy.example") })
    }

    @Test
    fun workerTemplateEncodesTheTarget() {
        assertEquals(
            "https://w.example/get?u=https%3A%2F%2Fa.example%2Fx.apk",
            AddonHosting.viaWorker("https://w.example/get?u={url}", "https://a.example/x.apk"),
        )
        assertEquals(AddonHosting.manifestUrls(null, null).size, AddonHosting.BASES.size)
        assertTrue(AddonHosting.manifestUrls(null, null).all { it.endsWith("/addons.json") })
    }
}

package com.uacspoofer.mobile.engine.download

import com.uacspoofer.mobile.engine.download.FakeHttp.Act
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

class ResumableDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = Random(7).nextBytes(300_000)
    private val sha = TestKeys.sha256(bytes)
    private val size = bytes.size.toLong()
    private val a = "https://a.example/lib.so"
    private val b = "https://b.example/lib.so"
    private val c = "https://c.example/lib.so"
    private val sleeps = ArrayList<Int>()

    private fun downloader(http: FakeHttp, tries: Int = 3, passes: Int = 2) =
        ResumableDownloader(http, triesPerUrl = tries, passes = passes, backoff = { sleeps += it }, bufferBytes = 4096)

    private fun dest() = tmp.root.resolve("out/lib.so")

    /** Leaves a `.part` of the first [n] bytes bound to this file version, like an earlier interrupted run. */
    private fun seedPart(n: Int) {
        val d = dest()
        d.parentFile.mkdirs()
        ResumableDownloader.partFile(d).writeBytes(bytes.copyOf(n))
        java.io.File(d.path + ".part.id").writeText("$sha|$size|${d.name}")
    }

    @Test
    fun plainDownloadVerifiesAndRenames() {
        val http = FakeHttp().on(a, Act.Serve(bytes))
        val progress = ArrayList<Long>()
        val out = downloader(http).download(listOf(a), dest(), size, sha, onProgress = { got, _ -> progress += got })
        assertArrayEquals(bytes, out.readBytes())
        assertFalse(ResumableDownloader.partFile(dest()).exists())
        assertEquals(size, progress.last())
        assertEquals(listOf(FakeHttp.Call(a, 0)), http.calls)
    }

    @Test
    fun partialFileResumesWithRange() {
        seedPart(100_000)
        val http = FakeHttp().on(a, Act.Serve(bytes))
        val out = downloader(http).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(listOf(FakeHttp.Call(a, 100_000)), http.calls)
    }

    @Test
    fun serverIgnoringRangeRestartsTheFile() {
        seedPart(100_000)
        val http = FakeHttp().on(a, Act.Serve(bytes, ignoreRange = true))
        val out = downloader(http).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(1, http.calls.size)
        assertEquals(100_000L, http.calls.single().rangeStart)
    }

    @Test
    fun partOfAnotherVersionIsNotResumed() {
        val d = dest()
        d.parentFile.mkdirs()
        ResumableDownloader.partFile(d).writeBytes(ByteArray(1000) { 1 })
        java.io.File(d.path + ".part.id").writeText("${"0".repeat(64)}|999|${d.name}")
        val http = FakeHttp().on(a, Act.Serve(bytes))
        downloader(http).download(listOf(a), d, size, sha)
        assertEquals(0L, http.calls.single().rangeStart)
    }

    @Test
    fun dropMidStreamResumesOnTheSameMirror() {
        val http = FakeHttp().on(a, Act.Drop(bytes, cutAfter = 120_000), Act.Serve(bytes))
        val out = downloader(http).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(2, http.calls.size)
        assertEquals(0L, http.calls[0].rangeStart)
        assertTrue("resumed after the drop", http.calls[1].rangeStart >= 100_000)
    }

    @Test
    fun badContentRangeDropsThePart() {
        seedPart(50_000)
        val http = FakeHttp().on(a, Act.BadRange(bytes), Act.Serve(bytes))
        val out = downloader(http).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(listOf(50_000L, 0L), http.calls.map { it.rangeStart })
    }

    @Test
    fun fallsBackAcrossMirrors() {
        // a: missing; b: keeps failing with 503 (retried, then given up); c: works.
        val http = FakeHttp().on(a, Act.Status(404)).on(b, Act.Status(503)).on(c, Act.Serve(bytes))
        val out = downloader(http, tries = 3).download(listOf(a, b, c), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(1, http.callsTo(a).size)
        assertEquals(3, http.callsTo(b).size)
        assertEquals(1, http.callsTo(c).size)
        assertEquals("backoff between the 503 retries", listOf(1, 2), sleeps)
    }

    @Test
    fun blockPageAndForbiddenAreSkippedAtOnce() {
        val http = FakeHttp()
            .on(a, Act.Serve("<html>blocked</html>".toByteArray(), type = "text/html; charset=utf-8"))
            .on(b, Act.Status(403))
            .on(c, Act.Serve(bytes))
        downloader(http).download(listOf(a, b, c), dest(), size, sha)
        assertEquals(1, http.callsTo(a).size)
        assertEquals(1, http.callsTo(b).size)
    }

    @Test
    fun retriesThenSucceedsOnTheSameMirror() {
        val http = FakeHttp().on(a, Act.Refuse, Act.Status(500), Act.Serve(bytes))
        val out = downloader(http, tries = 3).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(3, http.calls.size)
        assertEquals(listOf(1, 2), sleeps)
    }

    @Test
    fun wrongBytesFromOneMirrorAreDeletedAndTheNextIsTried() {
        val evil = bytes.copyOf().also { it[10] = (it[10] + 1).toByte() }
        val http = FakeHttp().on(a, Act.Serve(evil)).on(b, Act.Serve(bytes))
        val out = downloader(http).download(listOf(a, b), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(0L, http.callsTo(b).single().rangeStart)
    }

    @Test
    fun oversizedBodyIsRefused() {
        val http = FakeHttp().on(a, Act.Serve(bytes + ByteArray(10)))
        expect(EngineDownloadException.Reason.ALL_MIRRORS_FAILED) {
            downloader(http, passes = 1).download(listOf(a), dest(), size, sha)
        }
        assertFalse(dest().exists())
        assertFalse(ResumableDownloader.partFile(dest()).exists())
    }

    @Test
    fun everyMirrorMissingIsNotPublished() {
        val http = FakeHttp().on(a, Act.Status(404)).on(b, Act.Status(404))
        expect(EngineDownloadException.Reason.NOT_PUBLISHED) {
            downloader(http).download(listOf(a, b), dest(), size, sha)
        }
        assertEquals("no second pass when nothing is published", 2, http.calls.size)
    }

    @Test
    fun secondPassAfterEveryMirrorFailed() {
        val http = FakeHttp().on(a, Act.Refuse, Act.Refuse, Act.Serve(bytes))
        val out = downloader(http, tries = 2, passes = 2).download(listOf(a), dest(), size, sha)
        assertArrayEquals(bytes, out.readBytes())
        assertEquals(3, http.calls.size)
    }

    @Test
    fun cancelStopsAndKeepsThePart() {
        var reads = 0
        val http = FakeHttp().on(a, Act.Serve(bytes))
        expect(EngineDownloadException.Reason.CANCELLED) {
            downloader(http).download(listOf(a), dest(), size, sha, onProgress = { _, _ -> reads++ }, cancelled = { reads > 5 })
        }
        assertTrue(ResumableDownloader.partFile(dest()).length() > 0)
    }

    private fun expect(reason: EngineDownloadException.Reason, block: () -> Unit) {
        try {
            block()
            fail("expected $reason")
        } catch (e: EngineDownloadException) {
            assertEquals(reason, e.reason)
        }
    }
}

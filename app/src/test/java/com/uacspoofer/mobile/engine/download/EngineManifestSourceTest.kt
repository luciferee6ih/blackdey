package com.uacspoofer.mobile.engine.download

import com.uacspoofer.mobile.engine.download.FakeHttp.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineManifestSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val keys = TestKeys()
    private val m1 = TestKeys.manifestJson(10, TestKeys.entryJson("lantern", ByteArray(8))).toByteArray()
    private val m2 = TestKeys.manifestJson(20, TestKeys.entryJson("lantern", ByteArray(9))).toByteArray()
    private val a = "https://a.example/"
    private val b = "https://b.example/"

    private fun source(http: FakeHttp, store: EngineLibraryStore, key: String? = keys.publicBase64) =
        EngineManifestSource(http, ManifestSignature.fromBase64(key), store)

    @Test
    fun badSignatureOnFirstMirrorFallsBackToTheNext() {
        val store = EngineLibraryStore(tmp.newFolder("e"), "arm64-v8a")
        val http = FakeHttp()
            .on(a + "engines.json", Act.Serve(m1)).on(a + "engines.json.sig", Act.Serve(TestKeys().signBase64(m1)))
            .on(b + "engines.json", Act.Serve(m2)).on(b + "engines.json.sig", Act.Serve(keys.signBase64(m2)))
        val m = source(http, store).load(listOf(a, b))
        assertEquals(20L, m.serial)
        assertEquals(20L, store.acceptedSerial())
    }

    @Test
    fun olderManifestIsRefusedAndTheCacheIsUsed() {
        val store = EngineLibraryStore(tmp.newFolder("e"), "arm64-v8a")
        val first = FakeHttp().on(a + "engines.json", Act.Serve(m2)).on(a + "engines.json.sig", Act.Serve(keys.signBase64(m2)))
        assertEquals(20L, source(first, store).load(listOf(a)).serial)

        // A mirror now replays the older (validly signed) list: refused, the cached newer one stays.
        val replay = FakeHttp().on(a + "engines.json", Act.Serve(m1)).on(a + "engines.json.sig", Act.Serve(keys.signBase64(m1)))
        assertEquals(20L, source(replay, store).load(listOf(a)).serial)
    }

    @Test
    fun noMirrorUsesTheCacheAndNoCacheFails() {
        val store = EngineLibraryStore(tmp.newFolder("e"), "arm64-v8a")
        try {
            source(FakeHttp(), store).load(listOf(a, b))
            fail()
        } catch (e: EngineDownloadException) {
            assertEquals(EngineDownloadException.Reason.NO_MANIFEST, e.reason)
        }
        val ok = FakeHttp().on(a + "engines.json", Act.Serve(m1)).on(a + "engines.json.sig", Act.Serve(keys.signBase64(m1)))
        source(ok, store).load(listOf(a))
        assertEquals(10L, source(FakeHttp(), store).load(listOf(a, b)).serial)
    }

    @Test
    fun cacheSignedByAnotherKeyIsIgnored() {
        val store = EngineLibraryStore(tmp.newFolder("e"), "arm64-v8a")
        val ok = FakeHttp().on(a + "engines.json", Act.Serve(m1)).on(a + "engines.json.sig", Act.Serve(keys.signBase64(m1)))
        source(ok, store).load(listOf(a))
        assertEquals(null, source(FakeHttp(), store, TestKeys().publicBase64).cached())
    }

    @Test
    fun withoutKeyNothingIsFetched() {
        val store = EngineLibraryStore(tmp.newFolder("e"), "arm64-v8a")
        val http = FakeHttp()
        try {
            source(http, store, key = "").load(listOf(a))
            fail()
        } catch (e: EngineDownloadException) {
            assertEquals(EngineDownloadException.Reason.DISABLED, e.reason)
        }
        assertEquals(0, http.calls.size)
    }
}

package com.uacspoofer.mobile.engine.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

class FileCheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = Random(42).nextBytes(100_000)
    private val sha = TestKeys.sha256(bytes)

    @Test
    fun matchingFilePasses() {
        val f = tmp.newFile("lib.so").apply { writeBytes(bytes) }
        assertEquals(sha, FileCheck.sha256(f))
        assertEquals(FileCheck.Result.OK, FileCheck.check(f, bytes.size.toLong(), sha))
        assertEquals(FileCheck.Result.OK, FileCheck.check(f, bytes.size.toLong(), sha.uppercase()))
        FileCheck.require(f, bytes.size.toLong(), sha)
    }

    @Test
    fun sameSizeOtherBytesFailsTheHash() {
        val other = bytes.copyOf().also { it[50_000] = (it[50_000] + 1).toByte() }
        val f = tmp.newFile("lib.so").apply { writeBytes(other) }
        assertEquals(FileCheck.Result.HASH_MISMATCH, FileCheck.check(f, bytes.size.toLong(), sha))
        expect(EngineDownloadException.Reason.HASH_MISMATCH) { FileCheck.require(f, bytes.size.toLong(), sha) }
    }

    @Test
    fun truncatedFileFailsTheSize() {
        val f = tmp.newFile("lib.so").apply { writeBytes(bytes.copyOf(bytes.size - 1)) }
        assertEquals(FileCheck.Result.SIZE_MISMATCH, FileCheck.check(f, bytes.size.toLong(), sha))
        expect(EngineDownloadException.Reason.SIZE_MISMATCH) { FileCheck.require(f, bytes.size.toLong(), sha) }
    }

    @Test
    fun longerFileFailsTheSize() {
        val f = tmp.newFile("lib.so").apply { writeBytes(bytes + byteArrayOf(0)) }
        assertEquals(FileCheck.Result.SIZE_MISMATCH, FileCheck.check(f, bytes.size.toLong(), sha))
    }

    @Test
    fun missingFile() {
        assertEquals(FileCheck.Result.MISSING, FileCheck.check(tmp.root.resolve("nope.so"), 1, sha))
    }

    @Test
    fun storeRefusesToInstallWrongBytes() {
        val key = ByteArray(32) { it.toByte() }
        val store = EngineLibraryStore(tmp.newFolder("engines"), "arm64-v8a") { key.copyOf() }
        val m = EngineManifest.parse(TestKeys.manifestJson(1, TestKeys.entryJson("geph", bytes)))
        val entry = m.entries.single()
        val bad = tmp.newFile("bad.so").apply { writeBytes(bytes.copyOf(10)) }
        expect(EngineDownloadException.Reason.SIZE_MISMATCH) { store.install(entry, bad) }
        assertEquals(EngineLibraryStore.Status.NOT_DOWNLOADED, store.status("geph", entry))

        val good = tmp.newFile("good.so").apply { writeBytes(bytes) }
        val item = store.install(entry, good)
        assertEquals(EngineLibraryStore.Status.READY, store.status("geph", entry))
        val installed = store.fileOf(item)
        assertEquals(false, installed.canWrite())
        assertEquals(installed, store.presentFileForLib("libgeph.so")!!.first)
        // Stored encrypted: not the library bytes, the plain download is gone, and it decrypts back.
        assertEquals(true, installed.name.endsWith(EngineLibraryStore.ENC_SUFFIX))
        assertEquals(false, good.exists())
        assertEquals(EngineCipher.encryptedSize(bytes.size.toLong()), installed.length())
        val stored = installed.readBytes()
        assertEquals(false, stored.copyOfRange(EngineCipher.HEADER_BYTES, EngineCipher.HEADER_BYTES + 64).contentEquals(bytes.copyOfRange(0, 64)))
        val back = tmp.root.resolve("back.so")
        EngineCipher.decryptToFile(installed, back, key, bytes.size.toLong(), sha)
        assertArrayEquals(bytes, back.readBytes())

        // A newer manifest build of the same engine is an update.
        val newer = EngineManifest.parse(TestKeys.manifestJson(2, TestKeys.entryJson("geph", bytes + byteArrayOf(1), version = "1.1"))).entries.single()
        assertEquals(EngineLibraryStore.Status.UPDATE_AVAILABLE, store.status("geph", newer))

        // A file that changed size on disk is broken and is not offered to the runner.
        installed.setWritable(true)
        installed.appendBytes(byteArrayOf(9))
        assertEquals(EngineLibraryStore.Status.BROKEN, store.status("geph", entry))
        assertEquals(null, store.presentFileForLib("libgeph.so"))

        assertEquals(true, store.delete("geph"))
        assertEquals(false, installed.exists())
        assertEquals(EngineLibraryStore.Status.NOT_DOWNLOADED, store.status("geph", entry))
    }

    @Test
    fun serialNeverGoesBack() {
        val store = EngineLibraryStore(tmp.newFolder("engines"), "arm64-v8a")
        assertEquals(true, store.acceptSerial(10))
        assertEquals(true, store.acceptSerial(10))
        assertEquals(true, store.acceptSerial(11))
        assertEquals(false, store.acceptSerial(9))
        assertEquals(11L, store.acceptedSerial())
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

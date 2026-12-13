package com.uacspoofer.mobile.engine.download

import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Downloaded engine libraries on disk: `<root>/<abi>/<file>.bde` with `<root>` =
 * `noBackupFilesDir/engines` (never in a backup), stored ENCRYPTED ([EngineCipher], key from
 * [key]); the plain library exists only inside an engine host process for the moment it is
 * loaded. `installed.json` in the ABI folder records what each file is (id, version, plain size
 * and SHA-256 from the verified manifest entry, encrypted size); the decrypted bytes are checked
 * again against it before every start (in the engine host).
 *
 * Also keeps the newest manifest serial accepted, so an older signed manifest is refused.
 * Pure JVM (java.io + org.json) for unit tests.
 */
class EngineLibraryStore(
    val root: File,
    val abi: String,
    /** The 32-byte data key ([EngineStoreKey] in the app). Only needed to install. */
    private val key: () -> ByteArray = { throw IllegalStateException("no engine store key") },
) {
    data class Installed(
        val id: String,
        val version: String,
        val lib: String,
        val file: String,
        val size: Long,
        val sha256: String,
        val installedAtMs: Long,
        /** Size of the encrypted file on disk (0 for a record from a build that stored plain files). */
        val encSize: Long = 0L,
        /** Build markers found in the plain bytes at install (e.g. sing-box's with_naive_outbound). */
        val markers: Set<String> = emptySet(),
    ) {
        /** Recorded by this build: an encrypted file. Older plain records are never loaded. */
        val encrypted: Boolean get() = encSize > 0L
    }

    enum class Status {
        /** Not on this phone. */
        NOT_DOWNLOADED,
        /** On disk and matches the newest manifest (or no manifest is known). */
        READY,
        /** On disk; the manifest has another build of it. */
        UPDATE_AVAILABLE,
        /** Recorded but the file is gone or has another size: it will not be started. */
        BROKEN,
    }

    val dir: File get() = File(root, abi)
    private val indexFile: File get() = File(dir, INDEX)
    private val serialFile: File get() = File(root, SERIAL)
    private val lock = Any()

    /** Where a download is written before it is installed (never the live file). */
    fun downloadTarget(entry: EngineManifest.Entry): File = File(File(dir, DOWNLOADS), entry.file)

    fun installed(): Map<String, Installed> = synchronized(lock) { readIndex() }

    fun installedFor(id: String): Installed? = installed()[id]

    fun installedForLib(lib: String): Installed? = installed().values.firstOrNull { it.lib == lib }

    /** The encrypted file of [item]. */
    fun fileOf(item: Installed): File = File(dir, item.file + ENC_SUFFIX)

    private fun intact(item: Installed): Boolean {
        if (!item.encrypted) return false
        val f = fileOf(item)
        return f.isFile && f.length() == item.encSize
    }

    /** The installed (encrypted) file for [lib] when it is there with the recorded size (a cheap check; decrypt + hash run at start). */
    fun presentFileForLib(lib: String): Pair<File, Installed>? {
        val item = installedForLib(lib) ?: return null
        return if (intact(item)) fileOf(item) to item else null
    }

    fun status(id: String, newest: EngineManifest.Entry?): Status {
        val item = installedFor(id) ?: return Status.NOT_DOWNLOADED
        if (!intact(item)) return Status.BROKEN
        if (newest != null && !newest.sha256.equals(item.sha256, ignoreCase = true)) return Status.UPDATE_AVAILABLE
        return Status.READY
    }

    /**
     * Encrypts the verified [downloaded] file into place as [entry]'s library, read-only, records
     * it and deletes the plain download. The file must already match the entry (checked again
     * here). A previous file of the same engine is deleted; a host process that still runs it
     * keeps its mapping.
     */
    fun install(entry: EngineManifest.Entry, downloaded: File, nowMs: Long = System.currentTimeMillis()): Installed {
        require(entry.abi == abi) { "wrong ABI" }
        FileCheck.require(downloaded, entry.size, entry.sha256)
        val markers = runCatching { scanMarkers(downloaded) }.getOrDefault(emptySet())
        synchronized(lock) {
            dir.mkdirs()
            val target = File(dir, entry.file + ENC_SUFFIX)
            val encSize = try {
                EngineCipher.writeEncrypted(downloaded, target, key())
            } catch (e: Throwable) {
                deleteFile(target)
                throw EngineDownloadException(EngineDownloadException.Reason.STORAGE, "encrypt: ${e.message}")
            } finally {
                // The plain library never stays on disk.
                deleteFile(downloaded)
            }
            target.setWritable(false, false)
            target.setReadable(true, true)
            val index = readIndex().toMutableMap()
            index[entry.id]?.let { old -> if (old.file != entry.file) deleteAll(old) }
            val item = Installed(entry.id, entry.version, entry.lib, entry.file, entry.size, entry.sha256.lowercase(), nowMs, encSize, markers)
            index[entry.id] = item
            writeIndex(index)
            return item
        }
    }

    /** Removes [id]'s library (and any half download of it). True when something was removed. */
    fun delete(id: String): Boolean = synchronized(lock) {
        val index = readIndex().toMutableMap()
        val item = index.remove(id) ?: return@synchronized false
        deleteAll(item)
        File(dir, DOWNLOADS).listFiles()?.filter { it.name.startsWith(item.file) }?.forEach { deleteFile(it) }
        writeIndex(index)
        true
    }

    /** Drops a library whose bytes failed the start check. */
    fun forgetBroken(lib: String) {
        installedForLib(lib)?.let { delete(it.id) }
    }

    /** Bytes used by downloaded engines (finished files and half downloads). */
    fun bytesUsed(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // ---- manifest replay guard -----------------------------------------------------------------

    fun acceptedSerial(): Long = runCatching { serialFile.readText().trim().toLong() }.getOrDefault(-1L)

    /** True (and remembered) when [serial] is not older than the newest accepted one. */
    fun acceptSerial(serial: Long): Boolean = synchronized(lock) {
        val current = acceptedSerial()
        if (serial < current) return@synchronized false
        if (serial > current) {
            root.mkdirs()
            runCatching { atomicWrite(serialFile, serial.toString()) }
        }
        true
    }

    // ---- index file ------------------------------------------------------------------------------

    /** Parsed index and the file stamp it was read at; the screens and resolvers ask often. */
    private var cached: Triple<Long, Long, Map<String, Installed>>? = null

    private fun readIndex(): Map<String, Installed> {
        val f = indexFile
        val stamp = f.lastModified()
        val len = f.length()
        cached?.let { (m, l, map) -> if (m == stamp && l == len && stamp != 0L) return map }
        val map = parseIndex()
        cached = Triple(stamp, len, map)
        return map
    }

    private fun parseIndex(): Map<String, Installed> {
        val text = runCatching { indexFile.readText() }.getOrNull() ?: return emptyMap()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        val engines = root.optJSONObject("engines") ?: return emptyMap()
        val out = LinkedHashMap<String, Installed>()
        for (id in engines.keys()) {
            val o = engines.optJSONObject(id) ?: continue
            val file = o.optString("file")
            val lib = o.optString("lib")
            if (!EngineManifest.isSafeFileName(file) || !EngineManifest.isSafeFileName(lib)) continue
            out[id] = Installed(
                id = id,
                version = o.optString("version"),
                lib = lib,
                file = file,
                size = o.optLong("size", -1L),
                sha256 = o.optString("sha256").lowercase(),
                installedAtMs = o.optLong("installedAt", 0L),
                encSize = o.optLong("encSize", 0L),
                markers = o.optJSONArray("markers")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.toSet() }.orEmpty(),
            )
        }
        return out
    }

    private fun writeIndex(index: Map<String, Installed>) {
        val engines = JSONObject()
        index.values.forEach { i ->
            engines.put(
                i.id,
                JSONObject()
                    .put("version", i.version)
                    .put("lib", i.lib)
                    .put("file", i.file)
                    .put("size", i.size)
                    .put("sha256", i.sha256)
                    .put("installedAt", i.installedAtMs)
                    .put("encSize", i.encSize)
                    .put("markers", org.json.JSONArray(i.markers.sorted())),
            )
        }
        dir.mkdirs()
        cached = null
        try {
            atomicWrite(indexFile, JSONObject().put("schema", 1).put("engines", engines).toString())
        } catch (e: IOException) {
            throw EngineDownloadException(EngineDownloadException.Reason.STORAGE, e.message)
        }
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(target.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("could not write ${target.name}")
        }
    }

    /** Both the encrypted file and a plain file an older build may have left. */
    private fun deleteAll(item: Installed) {
        deleteFile(File(dir, item.file + ENC_SUFFIX))
        deleteFile(File(dir, item.file))
    }

    /** Which of [MARKERS] the plain library carries (streamed, small buffer). */
    private fun scanMarkers(file: File): Set<String> {
        val needles = MARKERS.map { it to it.toByteArray(Charsets.US_ASCII) }
        val longest = needles.maxOf { it.second.size }
        val found = HashSet<String>()
        val buf = ByteArray(64 * 1024 + longest)
        var carry = 0
        file.inputStream().use { input ->
            while (found.size < needles.size) {
                val n = input.read(buf, carry, buf.size - carry)
                if (n < 0) break
                val len = carry + n
                for ((name, needle) in needles) {
                    if (name !in found && indexOf(buf, len, needle) >= 0) found += name
                }
                carry = minOf(longest - 1, len)
                System.arraycopy(buf, len - carry, buf, 0, carry)
            }
        }
        return found
    }

    private fun indexOf(hay: ByteArray, len: Int, needle: ByteArray): Int {
        outer@ for (i in 0..(len - needle.size)) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun deleteFile(f: File) {
        if (!f.exists()) return
        f.setWritable(true, true)
        f.delete()
    }

    companion object {
        const val DIR = "engines"
        const val INDEX = "installed.json"
        const val SERIAL = "manifest.serial"
        const val DOWNLOADS = "downloads"
        /** Encrypted library files ([EngineCipher]). */
        const val ENC_SUFFIX = ".bde"
        /** Build tags read from the plain bytes at install (the file on disk is encrypted afterwards). */
        val MARKERS = listOf("with_naive_outbound")
    }
}

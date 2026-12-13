package com.uacspoofer.mobile.engine.download

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * Finds the newest trusted `engines.json`: each mirror folder in order, the manifest and its
 * `.sig` from the same folder, verified with the built-in key and not older than the newest one
 * already accepted. The last good pair is cached under the engines folder and verified again when
 * it is read, so a phone with no working mirror still knows what it has. Pure JVM.
 */
class EngineManifestSource(
    private val fetcher: HttpFetcher,
    private val signature: ManifestSignature,
    private val store: EngineLibraryStore,
    private val maxManifestBytes: Int = 512 * 1024,
) {
    private val cacheJson: File get() = File(store.root, EngineManifest.FILE)
    private val cacheSig: File get() = File(store.root, EngineManifest.SIG_FILE)

    /**
     * [folders]: mirror folder URLs, each ending in `/`. Returns the manifest from the first folder
     * that serves a verified, non-stale pair, else the cached one. Throws [EngineDownloadException]:
     * DISABLED without a key, NO_MANIFEST when nothing at all is available, BAD_SIGNATURE /
     * STALE_MANIFEST when the only answers were refused and there is no cache.
     */
    fun load(folders: List<String>): EngineManifest {
        if (!signature.enabled) throw EngineDownloadException(EngineDownloadException.Reason.DISABLED)
        var refused: EngineDownloadException? = null
        for (folder in folders.distinct()) {
            val json = fetchSmall(folder + EngineManifest.FILE) ?: continue
            val sig = fetchSmall(folder + EngineManifest.SIG_FILE) ?: continue
            val manifest = try {
                signature.verifiedManifest(json, sig)
            } catch (e: EngineDownloadException) {
                refused = e
                continue
            }
            if (!store.acceptSerial(manifest.serial)) {
                refused = EngineDownloadException(EngineDownloadException.Reason.STALE_MANIFEST, "serial ${manifest.serial}")
                continue
            }
            runCatching {
                store.root.mkdirs()
                cacheJson.writeBytes(json)
                cacheSig.writeBytes(sig)
            }
            return manifest
        }
        cached()?.let { return it }
        throw refused ?: EngineDownloadException(EngineDownloadException.Reason.NO_MANIFEST)
    }

    /** The cached manifest, verified again; null when there is none or it no longer verifies. */
    fun cached(): EngineManifest? {
        if (!signature.enabled) return null
        val json = runCatching { cacheJson.readBytes() }.getOrNull() ?: return null
        val sig = runCatching { cacheSig.readBytes() }.getOrNull() ?: return null
        val m = runCatching { signature.verifiedManifest(json, sig) }.getOrNull() ?: return null
        return m.takeIf { it.serial >= store.acceptedSerial() }
    }

    private fun fetchSmall(url: String): ByteArray? = try {
        fetcher.get(url, 0L).use { r ->
            if (r.code != 200) return null
            if (r.contentType.orEmpty().lowercase().startsWith("text/html")) return null
            if (r.contentLength > maxManifestBytes) return null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = r.body.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > maxManifestBytes) return null
            }
            out.toByteArray()
        }
    } catch (_: IOException) {
        null
    }
}

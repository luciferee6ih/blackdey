package com.uacspoofer.mobile.engine.download

import org.json.JSONObject

/**
 * `engines.json`: the signed list of in-app engine libraries, written by
 * `ci/build-engine-libs.sh manifest` and signed into `engines.json.sig` (detached Ed25519).
 *
 * ```
 * {"schema":1,"serial":1765600000,"version":"1.0.5","engines":[
 *   {"id":"lantern","version":"0.0.254","abi":"arm64-v8a","lib":"liblantern.so",
 *    "file":"blackdey-engine-lantern-arm64-v8a-0.0.254.so","size":26214400,
 *    "sha256":"<64 hex>","urls":["https://…"]}]}
 * ```
 *
 * [serial] only grows (CI writes the build time); the app refuses a manifest older than the newest
 * one it already accepted, so an old, validly signed list cannot be replayed to roll engines back.
 * Pure JVM: no Android types, so it is unit tested on the JVM.
 */
data class EngineManifest(
    val serial: Long,
    val version: String,
    val entries: List<Entry>,
) {
    data class Entry(
        val id: String,
        val version: String,
        val abi: String,
        /** Library name the app asks for (`liblantern.so`); the add-on table uses the same names. */
        val lib: String,
        /** File name on the mirrors and on disk. */
        val file: String,
        val size: Long,
        val sha256: String,
        val urls: List<String>,
    )

    fun entry(id: String, abi: String): Entry? = entries.firstOrNull { it.id == id && it.abi == abi }

    fun forLib(lib: String, abi: String): Entry? = entries.firstOrNull { it.lib == lib && it.abi == abi }

    fun forAbi(abi: String): List<Entry> = entries.filter { it.abi == abi }

    companion object {
        const val FILE = "engines.json"
        const val SIG_FILE = "engines.json.sig"

        /** Hard cap for one engine library. */
        const val MAX_LIB_BYTES: Long = 200L * 1024 * 1024

        private val HEX64 = Regex("^[0-9a-f]{64}$")
        private val SAFE_NAME = Regex("^[A-Za-z0-9._-]{1,120}$")
        private val SAFE_ID = Regex("^[a-z0-9_-]{1,40}$")

        /** True for a plain file name that cannot leave the engines folder. */
        fun isSafeFileName(name: String): Boolean =
            SAFE_NAME.matches(name) && name != "." && name != ".." && !name.startsWith(".") && name.endsWith(".so")

        /** Only https downloads. */
        fun isHttps(url: String): Boolean {
            val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
            return u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrBlank()
        }

        /**
         * Parses a manifest whose signature was already checked. Entries with a missing or unsafe
         * field are dropped (never trusted half-way); anything that is not a manifest throws.
         */
        fun parse(text: String): EngineManifest {
            val root = JSONObject(text)
            require(root.optInt("schema", 0) == 1) { "unknown engine manifest schema" }
            val serial = root.optLong("serial", -1L)
            require(serial >= 0) { "engine manifest has no serial" }
            val arr = root.optJSONArray("engines") ?: throw IllegalArgumentException("no engines in manifest")
            val entries = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                val abi = o.optString("abi").trim()
                val lib = o.optString("lib").trim()
                val file = o.optString("file").trim()
                val sha = o.optString("sha256").trim().lowercase()
                val size = o.optLong("size", 0L)
                if (!SAFE_ID.matches(id) || abi.isEmpty() || !SAFE_NAME.matches(abi)) return@mapNotNull null
                if (!isSafeFileName(file) || !isSafeFileName(lib)) return@mapNotNull null
                if (!HEX64.matches(sha) || size <= 0L || size > MAX_LIB_BYTES) return@mapNotNull null
                val urls = o.optJSONArray("urls")?.let { u -> (0 until u.length()).map { u.optString(it).trim() } }
                    .orEmpty().filter(::isHttps)
                Entry(id, o.optString("version").trim(), abi, lib, file, size, sha, urls)
            }
            return EngineManifest(serial, root.optString("version"), entries)
        }
    }
}

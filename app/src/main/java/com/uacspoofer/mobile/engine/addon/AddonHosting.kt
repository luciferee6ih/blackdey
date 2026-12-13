package com.uacspoofer.mobile.engine.addon

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Where add-on APKs and their manifest are published: THE one place to set hosting.
 *
 * Every base below is a folder that holds `addons.json` (see [AddonManifest]) and the
 * `blackdey-addon-<id>-<abi>.apk` files. They are tried in this order, and after them the
 * mirror the user typed on the add-ons page and the Cloudflare Worker proxy, if set
 * ([AddonPrefs]). A URL listed inside the manifest itself for an add-on is tried first.
 *
 * The first base is a neutral public mirror (a plain release folder that carries the same files);
 * the `luciferee6ih/blackdey` entries after it are placeholders until that release exists. jsDelivr
 * serves files up to 20 MB from a GitHub repo, so the larger add-ons need the release or the
 * Worker.
 */
object AddonHosting {
    /** GitHub repo that carries the add-on release and the `addons` branch (owner sets it). */
    const val REPO = "luciferee6ih/blackdey"

    /** Release tag and branch name the add-ons are published under. */
    const val CHANNEL = "addons"

    /** Neutral public mirror: a release folder with `addons.json` and the add-on APKs. */
    const val PUBLIC_MIRROR = "https://github.com/aboutsg99-png/assets-cache/releases/download/v1/"

    /** Mirror bases, tried in order. */
    val BASES: List<String> = listOf(
        // 0. Neutral public mirror (release assets, anonymous download).
        PUBLIC_MIRROR,
        // 1. GitHub release assets.
        "https://github.com/$REPO/releases/download/$CHANNEL/",
        // 2. jsDelivr CDN in front of the public repo's `addons` branch (files <= 20 MB).
        "https://cdn.jsdelivr.net/gh/$REPO@$CHANNEL/",
        // 3. Raw GitHub of the same branch.
        "https://raw.githubusercontent.com/$REPO/$CHANNEL/",
    )

    const val MANIFEST_FILE = "addons.json"

    /** Default Cloudflare Worker proxy (empty: none until the owner deploys one). See ci/addon-proxy-worker.js. */
    const val DEFAULT_WORKER_PROXY = ""

    /** Folder URL with exactly one trailing slash. */
    fun folder(base: String): String = base.trim().trimEnd('/') + "/"

    /**
     * [url] through a Worker proxy. A proxy that contains `{url}` gets the URL-encoded target
     * there; any other proxy is used as a prefix: `https://proxy.example.workers.dev/<target>`.
     */
    fun viaWorker(worker: String, url: String): String {
        val w = worker.trim()
        if (w.isEmpty()) return url
        return if (w.contains("{url}")) w.replace("{url}", URLEncoder.encode(url, "UTF-8")) else folder(w) + url
    }

    /**
     * The bases to try, in order: the built-in [BASES], then the user's own mirror, then each of
     * those through the Worker proxy. Duplicates and non-https entries are dropped.
     */
    fun bases(userMirror: String?, workerProxy: String?): List<String> {
        val plain = (BASES + listOfNotNull(userMirror?.trim()?.takeIf { it.isNotEmpty() })).map(::folder)
        val worker = workerProxy?.trim().orEmpty()
        val proxied = if (worker.isEmpty() || !AddonPrefs.isAllowedUrl(viaWorker(worker, plain.first()))) {
            emptyList()
        } else {
            plain.map { viaWorker(worker, it) }
        }
        return (plain + proxied).filter(AddonPrefs::isAllowedUrl).distinct()
    }

    /** Manifest URLs to try, in order. */
    fun manifestUrls(userMirror: String?, workerProxy: String?): List<String> {
        val plain = (BASES + listOfNotNull(userMirror?.trim()?.takeIf { it.isNotEmpty() })).map { folder(it) + MANIFEST_FILE }
        val worker = workerProxy?.trim().orEmpty()
        val proxied = if (worker.isEmpty()) emptyList() else plain.map { viaWorker(worker, it) }
        return (plain + proxied).filter(AddonPrefs::isAllowedUrl).distinct()
    }

    /**
     * Download URLs for one add-on file, in order: the manifest entry's own URLs, then every base
     * (plain, then through the Worker). When the Worker proxy is set, the manifest's absolute URLs
     * are also tried through it at the end.
     */
    fun fileUrls(fileName: String, entry: AddonManifest.Entry?, userMirror: String?, workerProxy: String?): List<String> {
        val own = entry?.urls.orEmpty()
        val fromBases = bases(userMirror, workerProxy).map { it + fileName }
        val worker = workerProxy?.trim().orEmpty()
        val ownProxied = if (worker.isEmpty()) emptyList() else own.map { viaWorker(worker, it) }
        return (own + fromBases + ownProxied).filter(AddonPrefs::isAllowedUrl).distinct()
    }
}

/**
 * `addons.json`, written by `ci/build-addons.sh manifest`:
 * ```
 * {"schema":1,"version":"1.2.3","addons":[
 *   {"id":"geph","abi":"arm64-v8a","file":"blackdey-addon-geph-arm64-v8a.apk",
 *    "size":7340032,"sha256":"<64 hex>","urls":["https://…"]}]}
 * ```
 */
data class AddonManifest(val version: String, val entries: List<Entry>) {
    data class Entry(
        val id: String,
        val abi: String,
        val file: String,
        val size: Long,
        val sha256: String?,
        val urls: List<String>,
    )

    fun entry(id: String, abi: String): Entry? = entries.firstOrNull { it.id == id && it.abi == abi }

    companion object {
        private val HEX64 = Regex("^[0-9a-f]{64}$")

        /** Parses a manifest; throws on anything that is not one. */
        fun parse(text: String): AddonManifest {
            val root = JSONObject(text)
            require(root.optInt("schema", 0) == 1) { "unknown add-on manifest schema" }
            val arr = root.optJSONArray("addons") ?: throw IllegalArgumentException("no addons in manifest")
            val entries = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                val abi = o.optString("abi").trim()
                val file = o.optString("file").trim()
                if (id.isEmpty() || abi.isEmpty() || file.isEmpty() || file.contains('/')) return@mapNotNull null
                val sha = o.optString("sha256").trim().lowercase().takeIf { HEX64.matches(it) }
                val urls = o.optJSONArray("urls")?.let { u -> (0 until u.length()).map { u.optString(it).trim() } }
                    .orEmpty().filter(AddonPrefs::isAllowedUrl)
                Entry(id, abi, file, o.optLong("size", 0L).coerceAtLeast(0L), sha, urls)
            }
            return AddonManifest(root.optString("version"), entries)
        }
    }
}

package com.uacspoofer.mobile.v2free

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Public, auto-updated free config lists. Third-party servers: the app tests each config before
 * use and never trusts one blindly. Each feed is read with a byte cap so a huge list never costs
 * much data or memory. Which feeds exist is decided in one place, [FreeConfigSources].
 */
object FreeConfigFeeds {
    data class Feed(
        val id: String,
        val name: String,
        val path: String,
        val iranFocused: Boolean,
        val maxBytes: Int = 600_000,
        /** Tried in order when [path] gives nothing (same "owner/repo/branch/file" form). */
        val fallbacks: List<String> = emptyList(),
        /** Switched on for a new install. */
        val defaultOn: Boolean = false,
    )

    /** The feeds from [FreeConfigSources] (remote list when fetched, else the bundled one). */
    fun feeds(context: android.content.Context): List<Feed> = FreeConfigSources.feeds(context)

    /** path = "owner/repo/branch/file", mirrored as raw GitHub, then jsDelivr; fallbacks after. */
    fun mirrors(feed: Feed): List<String> = (listOf(feed.path) + feed.fallbacks).flatMap(::mirrorsOf)

    private fun mirrorsOf(path: String): List<String> {
        val parts = path.split('/', limit = 4)
        if (parts.size < 4) return listOf("https://raw.githubusercontent.com/$path")
        val (owner, repo, branch, file) = parts
        return listOf(
            "https://raw.githubusercontent.com/$owner/$repo/$branch/$file",
            "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$file",
            "https://fastly.jsdelivr.net/gh/$owner/$repo@$branch/$file",
        )
    }
    private val SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://", "hysteria2://", "hy2://", "tuic://")

    /** Plain or base64 list → config lines (deduped by everything before the #name). */
    fun parse(body: String, limit: Int = 300): List<String> {
        val text = if (SCHEMES.any { body.contains(it, ignoreCase = true) }) body else decodeBase64(body) ?: body
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (SCHEMES.none { line.startsWith(it, ignoreCase = true) }) continue
            if (!seen.add(dedupeKey(line))) continue
            out += line
            if (out.size >= limit) break
        }
        return out
    }

    fun dedupeKey(line: String): String =
        if (line.startsWith("vmess://", ignoreCase = true)) line.substringBefore('#') else line.substringBefore('#').lowercase()

    private fun decodeBase64(s: String): String? = runCatching {
        val clean = s.filterNot { it.isWhitespace() }
        String(Base64.decode(clean, Base64.DEFAULT or Base64.NO_WRAP), Charsets.UTF_8)
    }.getOrNull()?.takeIf { d -> SCHEMES.any { d.contains(it, ignoreCase = true) } }

    /** Downloads one feed (first mirror that answers), reading at most feed.maxBytes. Blocking; call on IO. */
    fun fetch(feed: Feed, timeoutMs: Int = 10_000, limit: Int = 300): List<String> {
        for (url in mirrors(feed)) {
            val body = runCatching { readCapped(url, timeoutMs, feed.maxBytes) }.getOrNull() ?: continue
            val list = parse(body, limit)
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    private fun readCapped(url: String, timeoutMs: Int, max: Int): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (c.responseCode !in 200..299) return null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            c.inputStream.use { input ->
                while (out.size() < max) {
                    val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            // Cut at the last full line so a capped read never ends mid-config.
            val s = out.toString(Charsets.UTF_8.name())
            return if (out.size() >= max) s.substringBeforeLast('\n') else s
        } finally {
            runCatching { c.disconnect() }
        }
    }
}

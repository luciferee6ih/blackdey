package com.uacspoofer.mobile.engine.scanner

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Remote candidate IP/CIDR feeds for the clean-IP scanner.
 *
 * Remote feeds are strictly unverified candidates (measured outside Iran) and MUST be probed
 * locally before use. Fetched at most once every 6h through the active tunnel when available,
 * else direct, with a 10s timeout and 2 MB cap, cached in `filesDir/clean_ips/feeds.json`.
 */
object CleanIpFeeds {
    const val CF_IPV4_FEED_URL =
        "https://raw.githubusercontent.com/NiREvil/vless/main/sub/Cf-ipv4.json"
    const val CDN_DATABASE_FEED_URL =
        "https://raw.githubusercontent.com/mansourjabin/cdn-ip-database/main/data/resolved_ips.json"

    const val REFRESH_INTERVAL_MS = 6L * 60L * 60L * 1000L
    const val TIMEOUT_MS = 10_000
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    const val CACHE_RELATIVE_PATH = "clean_ips/feeds.json"
    const val SEED_ASSET_PATH = "clean_ips/seed.json"

    data class FeedCandidate(
        val ip: String,
        val colo: String? = null,
        val latencyMs: Long? = null,
        val time: String? = null,
        val externalOnly: Boolean = true,
    )

    data class FeedCache(
        val fetchedAtMs: Long,
        val cfCandidates: List<FeedCandidate>,
        val providerEntries: Map<CdnProvider, List<String>>,
    )

    fun cacheFile(filesDir: File): File = File(filesDir, CACHE_RELATIVE_PATH)

    fun isCacheFresh(cache: FeedCache, nowMs: Long = System.currentTimeMillis()): Boolean =
        cache.fetchedAtMs > 0L && nowMs >= cache.fetchedAtMs && (nowMs - cache.fetchedAtMs) < REFRESH_INTERVAL_MS

    fun loadCache(filesDir: File): FeedCache? {
        val file = cacheFile(filesDir)
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return parseCache(text)
    }

    fun saveCache(filesDir: File, cache: FeedCache) {
        val file = cacheFile(filesDir)
        file.parentFile?.mkdirs()
        file.writeText(cacheToJson(cache), Charsets.UTF_8)
    }

    /**
     * Refreshes feeds if no fresh (< 6h) cache exists (or if [force] is true).
     * Uses [proxyProvider] to route via the active tunnel when available, else direct.
     */
    suspend fun refreshIfNeeded(
        filesDir: File,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false,
        proxyProvider: () -> Proxy? = ::defaultTunnelProxy,
        fetcher: suspend (url: String, proxy: Proxy?) -> String? = { url, proxy ->
            withContext(Dispatchers.IO) { httpGet(url, proxy) }
        },
    ): FeedCache {
        val existing = loadCache(filesDir)
        if (!force && existing != null && isCacheFresh(existing, nowMs)) {
            return existing
        }

        val proxy = runCatching { proxyProvider() }.getOrNull()
        val cfRaw = runCatching { fetcher(CF_IPV4_FEED_URL, proxy) }.getOrNull()
        val dbRaw = runCatching { fetcher(CDN_DATABASE_FEED_URL, proxy) }.getOrNull()

        val parsedCf = cfRaw?.let(::parseCfIpv4Feed)
        val parsedDb = dbRaw?.let(::parseResolvedIpsFeed)

        if (parsedCf == null && parsedDb == null) {
            return existing ?: FeedCache(0L, emptyList(), emptyMap())
        }

        val merged = FeedCache(
            fetchedAtMs = nowMs,
            cfCandidates = parsedCf ?: existing?.cfCandidates.orEmpty(),
            providerEntries = parsedDb ?: existing?.providerEntries.orEmpty(),
        )
        runCatching { saveCache(filesDir, merged) }
        return merged
    }

    /**
     * Parses the public Cloudflare IPv4 candidate feed: JSON array of objects with `"ip"`, `"colo"`, `"latency"`, `"time"`.
     * Unknown fields ignored, invalid entries dropped. Treated as external candidates only.
     */
    fun parseCfIpv4Feed(json: String): List<FeedCandidate> {
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? List<*> ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<FeedCandidate>()
        for (item in root) {
            val obj = item as? Map<*, *> ?: continue
            val rawIp = (obj["ip"] as? String)?.trim() ?: continue
            if (!isValidIpv4(rawIp) && !isValidIpv6(rawIp)) continue
            if (!seen.add(rawIp)) continue
            val colo = (obj["colo"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val latency = when (val l = obj["latency"]) {
                is Number -> l.toLong()
                is String -> l.trim().toLongOrNull()
                else -> null
            }
            val time = (obj["time"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            out += FeedCandidate(
                ip = rawIp,
                colo = colo,
                latencyMs = latency,
                time = time,
                externalOnly = true,
            )
        }
        return out
    }

    /**
     * Parses the public CDN resolved-IP database feed: object keyed by provider name, each value having
     * `"asns"` and `"ips"` lists of CIDRs/IPs. Only Cloudflare, Fastly, Gcore, CloudFront are kept.
     * Unknown fields ignored, invalid entries dropped, IPv4 + IPv6 supported.
     */
    fun parseResolvedIpsFeed(json: String): Map<CdnProvider, List<String>> {
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<CdnProvider, List<String>>()
        for ((k, v) in root) {
            val providerName = k as? String ?: continue
            val provider = providerFromName(providerName) ?: continue
            val obj = v as? Map<*, *> ?: continue
            val rawIps = obj["ips"] as? List<*> ?: continue
            val seen = LinkedHashSet<String>()
            for (entry in rawIps) {
                val s = (entry as? String)?.trim() ?: continue
                if (isValidIpOrCidr(s)) {
                    seen.add(s)
                }
            }
            if (seen.isNotEmpty()) {
                val existing = out[provider]
                out[provider] = if (existing == null) seen.toList() else (existing + seen).distinct()
            }
        }
        return out
    }

    /** Parses bundled `assets/clean_ips/seed.json` (`{"updated":"...","cloudflare_v4":[...]}`). */
    fun parseSeed(json: String): List<String> {
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *> ?: return emptyList()
        val arr = root["cloudflare_v4"] as? List<*> ?: return emptyList()
        val out = LinkedHashSet<String>()
        for (item in arr) {
            val s = (item as? String)?.trim() ?: continue
            if (isValidIpv4(s) || isValidCidr4(s)) {
                out.add(s)
            }
        }
        return out.toList()
    }

    fun cacheToJson(cache: FeedCache): String {
        val cfJson = cache.cfCandidates.map { c ->
            linkedMapOf<String, Any?>(
                "ip" to c.ip,
                "colo" to c.colo,
                "latency" to c.latencyMs,
                "time" to c.time,
            )
        }
        val providersJson = LinkedHashMap<String, Any?>()
        for ((provider, list) in cache.providerEntries) {
            providersJson[provider.name.lowercase()] = list
        }
        return MiniJson.stringify(
            linkedMapOf(
                "fetchedAtMs" to cache.fetchedAtMs,
                "cfCandidates" to cfJson,
                "providers" to providersJson,
            )
        )
    }

    fun parseCache(json: String): FeedCache? {
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *> ?: return null
        val fetchedAtMs = (root["fetchedAtMs"] as? Number)?.toLong() ?: 0L
        val cfList = ArrayList<FeedCandidate>()
        val seenCf = HashSet<String>()
        val rawCf = root["cfCandidates"] as? List<*>
        if (rawCf != null) {
            for (item in rawCf) {
                val obj = item as? Map<*, *> ?: continue
                val ip = (obj["ip"] as? String)?.trim() ?: continue
                if (!isValidIpv4(ip) && !isValidIpv6(ip)) continue
                if (!seenCf.add(ip)) continue
                val colo = (obj["colo"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val latency = (obj["latency"] as? Number)?.toLong()
                val time = (obj["time"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                cfList += FeedCandidate(ip, colo, latency, time, externalOnly = true)
            }
        }
        val providersMap = LinkedHashMap<CdnProvider, List<String>>()
        val rawProviders = root["providers"] as? Map<*, *>
        if (rawProviders != null) {
            for ((k, v) in rawProviders) {
                val provider = providerFromName(k as? String ?: continue) ?: continue
                val arr = v as? List<*> ?: continue
                val valid = LinkedHashSet<String>()
                for (entry in arr) {
                    val s = (entry as? String)?.trim() ?: continue
                    if (isValidIpOrCidr(s)) valid.add(s)
                }
                if (valid.isNotEmpty()) providersMap[provider] = valid.toList()
            }
        }
        return FeedCache(fetchedAtMs, cfList, providersMap)
    }

    fun providerFromName(name: String): CdnProvider? = when (name.trim().lowercase()) {
        "cloudflare" -> CdnProvider.CLOUDFLARE
        "fastly" -> CdnProvider.FASTLY
        "gcore" -> CdnProvider.GCORE
        "cloudfront" -> CdnProvider.CLOUDFRONT
        else -> null
    }

    fun isValidIpOrCidr(s: String): Boolean =
        isValidIpv4(s) || isValidCidr4(s) || isValidIpv6(s) || isValidCidr6(s)

    fun isValidIpv4(s: String): Boolean {
        val parts = s.split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            p.length in 1..3 && p.all { it in '0'..'9' } && (p.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }

    fun isValidCidr4(s: String): Boolean {
        val slash = s.indexOf('/')
        if (slash <= 0 || slash != s.lastIndexOf('/')) return false
        val addr = s.substring(0, slash)
        val prefixStr = s.substring(slash + 1)
        if (!isValidIpv4(addr)) return false
        if (prefixStr.isEmpty() || !prefixStr.all { it in '0'..'9' }) return false
        val prefix = prefixStr.toIntOrNull() ?: return false
        return prefix in 8..32
    }

    fun isValidIpv6(s: String): Boolean {
        if (s.isEmpty() || !s.contains(':') || s.contains(":::")) return false
        val dblIdx = s.indexOf("::")
        if (dblIdx >= 0 && s.indexOf("::", dblIdx + 2) >= 0) return false
        return if (dblIdx >= 0) {
            val leftRaw = s.substring(0, dblIdx)
            val rightRaw = s.substring(dblIdx + 2)
            val left = if (leftRaw.isEmpty()) emptyList() else leftRaw.split(':')
            val right = if (rightRaw.isEmpty()) emptyList() else rightRaw.split(':')
            val (rightHex, v4Count) = splitTrailingIpv4(right) ?: return false
            if (!left.all(::isHexGroup) || !rightHex.all(::isHexGroup)) return false
            val total = left.size + rightHex.size + v4Count
            total <= 7
        } else {
            val groups = s.split(':')
            val (hexGroups, v4Count) = splitTrailingIpv4(groups) ?: return false
            if (!hexGroups.all(::isHexGroup)) return false
            hexGroups.size + v4Count == 8
        }
    }

    fun isValidCidr6(s: String): Boolean {
        val slash = s.indexOf('/')
        if (slash <= 0 || slash != s.lastIndexOf('/')) return false
        val addr = s.substring(0, slash)
        val prefixStr = s.substring(slash + 1)
        if (!isValidIpv6(addr)) return false
        if (prefixStr.isEmpty() || !prefixStr.all { it in '0'..'9' }) return false
        val prefix = prefixStr.toIntOrNull() ?: return false
        return prefix in 8..128
    }

    private fun splitTrailingIpv4(groups: List<String>): Pair<List<String>, Int>? {
        if (groups.isEmpty()) return groups to 0
        val last = groups.last()
        return if (last.contains('.')) {
            if (!isValidIpv4(last)) null else groups.dropLast(1) to 2
        } else {
            groups to 0
        }
    }

    private fun isHexGroup(g: String): Boolean =
        g.length in 1..4 && g.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    internal fun defaultTunnelProxy(): Proxy? {
        // TODO: Query active tunnel's local SOCKS/HTTP proxy when UacVpnService/tunnel exposes it.
        return null
    }

    internal fun httpGet(url: String, proxy: Proxy?): String? {
        val conn = (URL(url).openConnection(proxy ?: Proxy.NO_PROXY) as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Blackdey-CleanIpFeeds/1.0")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val contentLength = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            if (contentLength > MAX_RESPONSE_BYTES) return null
            conn.inputStream.use { input -> readBoundedUtf8(input, MAX_RESPONSE_BYTES) }
        } finally {
            conn.disconnect()
        }
    }

    internal fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_RESPONSE_BYTES): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/**
 * Pure-Kotlin JSON parser/serializer so feed parsing has zero dependency on Android's `org.json`
 * stubs in pure-JVM tests.
 */
internal object MiniJson {
    private const val MAX_DEPTH = 32

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val value = p.readValue(0)
        p.skipWs()
        if (!p.eof()) throw IllegalArgumentException("Trailing content at ${p.pos}")
        return value
    }

    fun stringify(value: Any?): String = StringBuilder().apply { appendJson(value) }.toString()

    private fun StringBuilder.appendJson(value: Any?) {
        when (value) {
            null -> append("null")
            is Boolean, is Number -> append(value.toString())
            is String -> appendQuoted(value)
            is Map<*, *> -> {
                append('{')
                var first = true
                for ((k, v) in value) {
                    if (k !is String) continue
                    if (!first) append(',')
                    first = false
                    appendQuoted(k)
                    append(':')
                    appendJson(v)
                }
                append('}')
            }
            is Iterable<*> -> {
                append('[')
                var first = true
                for (item in value) {
                    if (!first) append(',')
                    first = false
                    appendJson(item)
                }
                append(']')
            }
            else -> appendQuoted(value.toString())
        }
    }

    private fun StringBuilder.appendQuoted(s: String) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun eof(): Boolean = pos >= s.length

        fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\t' || s[pos] == '\n' || s[pos] == '\r')) {
                pos++
            }
        }

        fun readValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw IllegalArgumentException("Max JSON depth exceeded")
            skipWs()
            if (eof()) throw IllegalArgumentException("Unexpected EOF")
            return when (s[pos]) {
                '{' -> readObject(depth + 1)
                '[' -> readArray(depth + 1)
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected char '${s[pos]}' at $pos")
            }
        }

        private fun readObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            skipWs()
            val map = LinkedHashMap<String, Any?>()
            if (!eof() && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (eof() || s[pos] != '"') throw IllegalArgumentException("Expected key at $pos")
                val key = readString()
                skipWs()
                if (eof() || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = readValue(depth)
                map[key] = value
                skipWs()
                if (eof()) throw IllegalArgumentException("Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readArray(depth: Int): List<Any?> {
            pos++ // '['
            skipWs()
            val list = ArrayList<Any?>()
            if (!eof() && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += readValue(depth)
                skipWs()
                if (eof()) throw IllegalArgumentException("Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (eof()) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IllegalArgumentException("Bad \\u escape")
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Bad \\u hex")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape '\\$esc'")
                        }
                    }
                    c.code < 0x20 -> throw IllegalArgumentException("Control char in string")
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun <T> readLiteral(lit: String, value: T): T {
            if (!s.startsWith(lit, pos)) throw IllegalArgumentException("Expected $lit at $pos")
            pos += lit.length
            return value
        }

        private fun readNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            if (eof()) throw IllegalArgumentException("Bad number")
            if (s[pos] == '0') {
                pos++
            } else if (s[pos] in '1'..'9') {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            } else {
                throw IllegalArgumentException("Bad number at $pos")
            }
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                if (eof() || s[pos] !in '0'..'9') throw IllegalArgumentException("Bad fraction")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (eof() || s[pos] !in '0'..'9') throw IllegalArgumentException("Bad exponent")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val raw = s.substring(start, pos)
            return if (isFloat) raw.toDouble() else (raw.toLongOrNull() ?: raw.toDouble())
        }
    }
}

package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.profiles.Base64Codec
import com.uacspoofer.mobile.simorgh.flux.CountryHint
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

class OutlineParseException(message: String) : IllegalArgumentException(message)

/**
 * Reads the user's own Outline access keys from whatever they hand over. Pure Kotlin (no Android
 * types), so every shape is covered by unit tests:
 *  - `ss://BASE64URL(method:secret)@host:port/?outline=1&prefix=…#name` (SIP002, Outline's own);
 *  - `ss://BASE64(method:secret@host:port)#name` (the legacy form) and `ss://method:secret@host:port`;
 *  - `ssconf://host/path#name`: an Outline dynamic key, returned as [Parsed.dynamic] for the
 *    caller to fetch over https ([parseDynamicBody] reads the answer);
 *  - a list (one key per line), or the same list base64-encoded as a subscription;
 *  - JSON: Outline's `{server, server_port, password, method, prefix}`, SIP008
 *    `{"servers": […]}`, or an array of such objects (a `.json` file).
 *
 * Refused with a reason: plugins (obfs, v2ray-plugin: a transport the core does not build),
 * ciphers the Outline core does not speak (stream ciphers, 2022-blake3, xchacha), a prefix longer
 * than the cipher's salt, and addresses that can never be a server (private ranges, loopback).
 */
object OutlineKeyParser {

    /** The AEAD ciphers of the Outline SDK, with the salt size each one has. */
    val CIPHERS: Map<String, Int> = linkedMapOf(
        "chacha20-ietf-poly1305" to 32,
        "aes-256-gcm" to 32,
        "aes-192-gcm" to 24,
        "aes-128-gcm" to 16,
    )

    /** Other spellings of the same ciphers seen in keys and server configs. */
    private val ALIASES = mapOf(
        "chacha20-poly1305" to "chacha20-ietf-poly1305",
        "aead_chacha20_poly1305" to "chacha20-ietf-poly1305",
        "aead_aes_256_gcm" to "aes-256-gcm",
        "aead_aes_192_gcm" to "aes-192-gcm",
        "aead_aes_128_gcm" to "aes-128-gcm",
    )

    /** Static keys found, and dynamic (`ssconf://`) keys still to fetch: https address and name. */
    data class Parsed(val keys: List<OutlineKey>, val dynamic: List<Pair<String, String?>>)

    /** True when [text] looks like something this parser can read. */
    fun looksLikeKey(text: String): Boolean = KEY.containsMatchIn(text) || text.trim().let { it.startsWith("{") || it.startsWith("[") }

    /**
     * Every key in [text]. Throws [OutlineParseException] with a reason when there is none (and
     * no dynamic key to fetch either).
     */
    fun parseAll(
        text: String,
        nameHint: String? = null,
        now: Long = System.currentTimeMillis(),
        sourceLabel: String? = null,
    ): Parsed {
        val label = normalizeSourceLabel(sourceLabel)
        var clean = text.trim().trim('\uFEFF')
        // A subscription: the whole list as one base64 blob.
        if (!clean.contains("://") && !clean.startsWith("{") && !clean.startsWith("[") && clean.length > 16) {
            decodeText(clean.replace(Regex("\\s"), ""))?.takeIf { it.contains("://") }?.let { clean = it }
        }
        val keys = LinkedHashMap<String, OutlineKey>()
        val dynamic = LinkedHashMap<String, String?>()
        var firstError: String? = null
        fun add(k: OutlineKey) { keys.putIfAbsent(k.id, k) }

        if (clean.startsWith("{") || clean.startsWith("[")) {
            runCatching { parseJson(clean, nameHint, now, label) }
                .onSuccess { it.forEach(::add) }
                .onFailure { firstError = firstError ?: it.message }
        }
        val found = KEY.findAll(clean).map { it.value.trimEnd(',', '.', ')', ']', ';') }.toList()
        found.forEachIndexed { n, link ->
            if (link.startsWith("ssconf://", ignoreCase = true)) {
                runCatching { ssconfUrl(link) }
                    .onSuccess { (url, name) -> dynamic.putIfAbsent(url, name ?: nameHint) }
                    .onFailure { firstError = firstError ?: it.message }
            } else {
                val hint = nameHint?.let { if (found.size > 1) "$it ${n + 1}" else it }
                runCatching { parseLink(link, hint, now, label) }
                    .onSuccess(::add)
                    .onFailure { firstError = firstError ?: it.message }
            }
        }
        if (keys.isEmpty() && dynamic.isEmpty()) {
            throw OutlineParseException(firstError ?: "هیچ کلید Outline (ss:// یا ssconf://) پیدا نشد")
        }
        return Parsed(keys.values.take(MAX_KEYS), dynamic.entries.take(MAX_KEYS).map { it.key to it.value })
    }

    /** One `ss://` key in any of its three shapes. */
    fun parseLink(
        uri: String,
        nameHint: String? = null,
        now: Long = System.currentTimeMillis(),
        sourceLabel: String? = null,
    ): OutlineKey {
        val link = uri.trim()
        if (!link.startsWith("ss://", ignoreCase = true)) throw OutlineParseException("این لینک ss:// نیست")
        val afterScheme = link.substring(5)
        val name = afterScheme.substringAfter('#', "").let(::urlDecode).trim()
        val noFrag = afterScheme.substringBefore('#')
        val query = noFrag.substringAfter('?', "")
        val params = query.split('&').mapNotNull { kv ->
            val e = kv.indexOf('=')
            if (e > 0) kv.substring(0, e).lowercase() to kv.substring(e + 1) else null
        }.toMap()
        if (!params["plugin"].isNullOrBlank()) {
            throw OutlineParseException("این کلید افزونه (plugin) دارد؛ هستهٔ Outline فقط Shadowsocks ساده را اجرا می‌کند")
        }
        val main = noFrag.substringBefore('?').trimEnd('/')

        val credentials: String
        val endpoint: String
        val at = main.lastIndexOf('@')
        if (at < 0) {
            val decoded = decodeText(main) ?: throw OutlineParseException("لینک ss:// خوانده نشد")
            val split = decoded.lastIndexOf('@')
            if (split < 0) throw OutlineParseException("آدرس سرور در لینک ss:// نیست")
            credentials = decoded.substring(0, split)
            endpoint = decoded.substring(split + 1)
        } else {
            val userInfo = urlDecode(main.substring(0, at))
            credentials = if (userInfo.contains(':')) userInfo else decodeText(userInfo) ?: throw OutlineParseException("روش و رمز کلید خوانده نشد")
            endpoint = main.substring(at + 1)
        }
        val colon = credentials.indexOf(':')
        if (colon <= 0) throw OutlineParseException("روش و رمز کلید خوانده نشد")
        val (host, port) = splitHostPort(endpoint)
        val prefix = params["prefix"]?.let(::decodePrefix)
        return build(
            credentials.substring(0, colon), credentials.substring(colon + 1), host, port, prefix,
            name.ifBlank { nameHint.orEmpty() }, now, sourceLabel,
        )
    }

    /**
     * The body an `ssconf://` key's address answered with: one `ss://` key, Outline's JSON
     * (`server`, `server_port`, `password`, `method`, optional `prefix`), or the YAML form of a
     * plain Shadowsocks transport. The key keeps [url] so it is fetched again before each connect.
     */
    fun parseDynamicBody(
        body: String,
        url: String,
        name: String?,
        now: Long = System.currentTimeMillis(),
        sourceLabel: String? = null,
    ): OutlineKey {
        val label = normalizeSourceLabel(sourceLabel)
        val text = body.trim().trim('\uFEFF')
        if (text.isEmpty()) throw OutlineParseException("کلید پویا پاسخ خالی داد")
        val key = when {
            text.startsWith("{") -> {
                val o = runCatching { JSONObject(text) }.getOrElse { throw OutlineParseException("پاسخ کلید پویا JSON درستی نیست") }
                o.optJSONObject("error")?.let { e ->
                    throw OutlineParseException("سرور کلید پویا خطا داد: " + e.optString("message").ifBlank { "نامعلوم" }.take(120))
                }
                fromJson(o, name, now, label) ?: throw OutlineParseException("پاسخ کلید پویا کلید Shadowsocks کاملی ندارد")
            }
            text.lineSequence().any { it.trim().startsWith("ss://", ignoreCase = true) } ->
                parseLink(text.lineSequence().map { it.trim() }.first { it.startsWith("ss://", ignoreCase = true) }, name, now, label)
            else -> parseYaml(text, name, now, label)
        }
        return key.copy(
            id = dynamicId(url),
            dynamicUrl = url,
            name = name?.takeIf { it.isNotBlank() } ?: key.name,
            sourceLabel = label ?: key.sourceLabel,
        )
    }

    /** `ssconf://host/path#name` -> the https address it stands for, and the name. */
    fun ssconfUrl(key: String): Pair<String, String?> {
        val k = key.trim()
        if (!k.startsWith("ssconf://", ignoreCase = true)) throw OutlineParseException("این کلید ssconf:// نیست")
        val rest = k.substring(9)
        val name = rest.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(::urlDecode)
        val addr = rest.substringBefore('#')
        val host = addr.substringBefore('/').substringBefore('?').substringAfterLast('@')
        if (addr.isBlank() || host.isBlank() || host.any { it.isWhitespace() }) throw OutlineParseException("آدرس کلید ssconf:// خراب است")
        return "https://$addr" to name
    }

    /** JSON the user handed over: one Outline/SIP008 object, `{"servers": […]}`, or an array. */
    private fun parseJson(text: String, nameHint: String?, now: Long, sourceLabel: String?): List<OutlineKey> {
        val items = ArrayList<JSONObject>()
        if (text.startsWith("[")) {
            val a = JSONArray(text)
            for (i in 0 until a.length()) a.optJSONObject(i)?.let(items::add)
        } else {
            val o = JSONObject(text)
            val servers = o.optJSONArray("servers") ?: o.optJSONArray("configs")
            if (servers != null) for (i in 0 until servers.length()) servers.optJSONObject(i)?.let(items::add) else items += o
        }
        var firstError: String? = null
        val out = items.mapIndexedNotNull { n, o ->
            val hint = nameHint?.let { if (items.size > 1) "$it ${n + 1}" else it }
            runCatching { fromJson(o, hint, now, sourceLabel) }.onFailure { firstError = firstError ?: it.message }.getOrNull()
        }
        if (out.isEmpty()) throw OutlineParseException(firstError ?: "در فایل JSON کلید Shadowsocks کاملی نبود")
        return out
    }

    private fun fromJson(o: JSONObject, nameHint: String?, now: Long, sourceLabel: String?): OutlineKey? {
        val method = o.optString("method").ifBlank { o.optString("cipher") }
        val password = o.optString("password").ifBlank { o.optString("secret") }
        val host = o.optString("server").ifBlank { o.optString("address") }
        if (method.isBlank() || password.isBlank() || host.isBlank()) return null
        val plugin = o.optString("plugin").takeIf { it != "null" }.orEmpty()
        if (plugin.isNotBlank()) throw OutlineParseException("این کلید افزونه (plugin) دارد؛ هستهٔ Outline فقط Shadowsocks ساده را اجرا می‌کند")
        val port = o.optInt("server_port", o.optString("server_port").toIntOrNull() ?: o.optInt("port", 0))
        if (port !in 1..65535) throw OutlineParseException("پورت سرور نامعتبر است")
        val prefix = o.optString("prefix").takeIf { it.isNotEmpty() }?.let(::checkPrefixChars)
        val name = o.optString("remarks").ifBlank { o.optString("name") }.takeIf { it != "null" }.orEmpty()
        return build(method, password, host.trim('[', ']'), port, prefix, name.ifBlank { nameHint.orEmpty() }, now, sourceLabel)
    }

    /**
     * The YAML form of a dynamic key, for a plain Shadowsocks transport only:
     * `endpoint: host:port`, `cipher: …`, `secret: …`, optional `prefix: "…"`, at any depth.
     * A key with another transport (WebSocket, TLS, a dialer chain) is refused with a reason.
     */
    private fun parseYaml(text: String, name: String?, now: Long, sourceLabel: String?): OutlineKey {
        val types = Regex("(?m)\\\$type\\s*:\\s*([A-Za-z0-9_-]+)").findAll(text).map { it.groupValues[1].lowercase() }.toSet()
        val other = types - setOf("tcpudp", "shadowsocks")
        if (other.isNotEmpty()) {
            throw OutlineParseException("این کلید پویا از انتقال «${other.first()}» استفاده می‌کند که موتور Outline فعلاً اجرا نمی‌کند")
        }
        fun value(key: String): String? = Regex("(?m)^\\s*$key\\s*:\\s*(.+?)\\s*$").find(text)?.groupValues?.get(1)?.let(::unquoteYaml)
        val endpoint = value("endpoint") ?: throw OutlineParseException("پاسخ کلید پویا قابل خواندن نیست")
        val cipher = value("cipher") ?: throw OutlineParseException("cipher در کلید پویا نیست")
        val secret = value("secret") ?: throw OutlineParseException("secret در کلید پویا نیست")
        val (host, port) = splitHostPort(endpoint)
        val prefix = value("prefix")?.takeIf { it.isNotEmpty() }?.let(::checkPrefixChars)
        return build(cipher, secret, host, port, prefix, name.orEmpty(), now, sourceLabel)
    }

    private fun build(
        method: String,
        secret: String,
        host: String,
        port: Int,
        prefix: String?,
        name: String,
        now: Long,
        sourceLabel: String? = null,
    ): OutlineKey {
        val m = method.trim().lowercase().let { ALIASES[it] ?: it }
        val salt = CIPHERS[m] ?: throw OutlineParseException("روش رمز «${method.take(40)}» در هستهٔ Outline پشتیبانی نمی‌شود (فقط chacha20-ietf-poly1305 و aes-128/192/256-gcm)")
        if (secret.isEmpty()) throw OutlineParseException("رمز کلید خالی است")
        val h = host.trim().trim('[', ']').lowercase()
        if (!usableHost(h)) throw OutlineParseException("آدرس سرور کلید قابل استفاده نیست")
        if (port !in 1..65535) throw OutlineParseException("پورت سرور نامعتبر است")
        if (prefix != null && prefix.length > salt) throw OutlineParseException("پیشوند (prefix) کلید از ${salt} بایت بلندتر است")
        val shown = name.trim().ifBlank { h }.take(60)
        return OutlineKey(
            id = staticId(m, secret, h, port), name = shown, host = h, port = port, method = m, secret = secret,
            prefix = prefix?.takeIf { it.isNotEmpty() }, countryCode = CountryHint.of(shown), addedAt = now,
            sourceLabel = normalizeSourceLabel(sourceLabel),
        )
    }

    internal fun normalizeSourceLabel(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.take(40)

    /** The same server in two imports is one row: identity is what the server checks, not the name. */
    fun staticId(method: String, secret: String, host: String, port: Int): String = "outline:" + digest("$method|$secret|${host.lowercase()}|$port")

    /** A dynamic key is one row whatever server it points at today. */
    fun dynamicId(url: String): String = "outline:dyn:" + digest(url)

    private fun digest(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** A share link with the key's own name (for the user's clipboard; never logged). */
    fun toLink(k: OutlineKey): String {
        val userInfo = Base64Codec.encode("${k.method}:${k.secret}".toByteArray(Charsets.UTF_8)).trimEnd('=').replace('+', '-').replace('/', '_')
        val q = k.prefix?.let { "/?outline=1&prefix=" + encodePrefix(it) }.orEmpty()
        return "ss://$userInfo@${k.endpoint}$q#" + URLEncoder.encode(k.name, "UTF-8").replace("+", "%20")
    }

    internal fun splitHostPort(endpoint: String): Pair<String, Int> {
        val e = endpoint.trim()
        if (e.startsWith("[")) {
            val close = e.indexOf(']')
            if (close < 0) throw OutlineParseException("آدرس سرور نامعتبر است")
            val port = e.substring(close + 1).removePrefix(":").toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw OutlineParseException("پورت سرور نامعتبر است")
            return e.substring(1, close) to port
        }
        val sep = e.lastIndexOf(':')
        if (sep <= 0 || e.count { it == ':' } > 1) throw OutlineParseException("آدرس سرور نامعتبر است")
        val port = e.substring(sep + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw OutlineParseException("پورت سرور نامعتبر است")
        val host = e.substring(0, sep).trim()
        if (host.isEmpty() || host.any { it.isWhitespace() || it == '/' }) throw OutlineParseException("آدرس سرور نامعتبر است")
        return host to port
    }

    /** Not a server anywhere: private, loopback, link-local, CGNAT, multicast or unspecified. */
    fun usableHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty() || h == "localhost" || h.contains(' ')) return false
        val v4 = h.split('.').takeIf { it.size == 4 && it.all { p -> p.isNotEmpty() && p.all(Char::isDigit) } }?.map { it.toInt() }
        if (v4 != null) {
            val (a, b) = v4[0] to v4[1]
            if (v4.any { it > 255 }) return false
            if (a == 0 || a == 10 || a == 127 || a >= 224) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 100 && b in 64..127) return false
        }
        if (h == "::" || h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") && h.contains(':') || h.startsWith("fd") && h.contains(':')) return false
        return true
    }

    /**
     * Outline writes the prefix URL-encoded, one code point per byte (`%16%03%01%00%C2%A8%01%01`
     * is the bytes 16 03 01 00 a8 01 01). Anything above U+00FF cannot be a byte.
     */
    internal fun decodePrefix(raw: String): String = checkPrefixChars(urlDecode(raw))

    private fun checkPrefixChars(p: String): String {
        if (p.any { it.code > 0xFF }) throw OutlineParseException("پیشوند (prefix) کلید خراب است")
        return p
    }

    internal fun encodePrefix(p: String): String = buildString {
        p.forEach { c ->
            if (c.isLetterOrDigit() && c.code < 0x80 || c in "-._~") append(c)
            else c.toString().toByteArray(Charsets.UTF_8).forEach { append('%').append("%02X".format(it.toInt() and 0xFF)) }
        }
    }

    private fun unquoteYaml(v: String): String {
        val t = v.substringBefore(" #").trim()
        return when {
            t.length >= 2 && t.startsWith('"') && t.endsWith('"') -> unescapeYaml(t.substring(1, t.length - 1))
            t.length >= 2 && t.startsWith('\'') && t.endsWith('\'') -> t.substring(1, t.length - 1).replace("''", "'")
            else -> t
        }
    }

    /** YAML double-quoted escapes a prefix uses: `\xNN`, `\uNNNN`, `\\`, `\"`. */
    private fun unescapeYaml(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { sb.append(c); i++; continue }
            when (val n = s[i + 1]) {
                'x' -> {
                    val v = s.substring(i + 2, minOf(i + 4, s.length)).toIntOrNull(16)
                    if (v != null && i + 4 <= s.length) { sb.append(v.toChar()); i += 4 } else { sb.append(c); i++ }
                }
                'u' -> {
                    val v = s.substring(i + 2, minOf(i + 6, s.length)).toIntOrNull(16)
                    if (v != null && i + 6 <= s.length) { sb.append(v.toChar()); i += 6 } else { sb.append(c); i++ }
                }
                '\\', '"', '/' -> { sb.append(n); i += 2 }
                'n' -> { sb.append('\n'); i += 2 }
                't' -> { sb.append('\t'); i += 2 }
                '0' -> { sb.append('\u0000'); i += 2 }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    /** Base64 (standard or url-safe, padding optional) that decodes to text; null otherwise. */
    private fun decodeText(raw: String): String? = runCatching {
        val bytes = Base64Codec.decode(raw.trim())
        val text = String(bytes, Charsets.UTF_8)
        text.takeIf { !it.contains('\uFFFD') && it.isNotBlank() }
    }.getOrNull()

    private fun urlDecode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private val KEY = Regex("(?i)(?<![a-z])(?:ssconf|ss)://[^\\s\"'<>]+")
    const val MAX_KEYS = 400
}

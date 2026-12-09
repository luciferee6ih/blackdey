package com.uacspoofer.mobile.engine.openvpn

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

class OpenVpnParseException(message: String) : IllegalArgumentException(message)

/**
 * Reads OpenVPN client profiles (`.ovpn` / `.conf`) into [OpenVpnProfile]s the OpenVPN core can run.
 *
 * Only what the core supports is accepted, and a profile that needs more is refused with the
 * reason, never half-imported:
 *  - inline `<ca>`, `<cert>`, `<key>` and `<auth-user-pass>` (files referenced by path cannot be
 *    read from an imported text);
 *  - `cipher` / `data-ciphers` AES-CBC or AES-GCM, `auth` SHA1/SHA256/SHA512;
 *  - no compression, `compress`, `compress stub` or `comp-lzo [no]`;
 *  - no `tls-auth` / `tls-crypt` / `tls-crypt-v2` (the core has no control-channel wrapping).
 * The first `remote` is used; `proto` (or the `remote`'s own proto) picks TCP or UDP.
 *
 * Free of Android imports so it runs in JVM tests.
 */
object OpenVpnProfileParser {

    const val MAX_PROFILES = 200

    /** True when [text] looks like an OpenVPN client profile. */
    fun looksLikeProfile(text: String): Boolean =
        REMOTE_LINE.containsMatchIn(text) && (text.contains("<ca>") || text.contains("client", ignoreCase = true))

    /** Every profile in [text] (one `.ovpn`, or several pasted one after another). */
    fun parseAll(text: String, nameHint: String? = null, now: Long = System.currentTimeMillis()): List<OpenVpnProfile> {
        val clean = text.trim().trim('\uFEFF')
        if (clean.isEmpty()) throw OpenVpnParseException("متنی برای وارد کردن پیدا نشد")
        // Several profiles pasted together: each starts at a line that is exactly "client".
        val parts = clean.split(Regex("(?m)^(?=\\s*client\\s*$)")).map { it.trim() }.filter { REMOTE_LINE.containsMatchIn(it) }
        val chunks = if (parts.size > 1) parts else listOf(clean)
        val out = ArrayList<OpenVpnProfile>()
        var firstError: String? = null
        chunks.forEachIndexed { n, chunk ->
            val name = when {
                chunks.size == 1 -> nameHint
                nameHint != null -> "$nameHint ${n + 1}"
                else -> null
            }
            runCatching { parse(chunk, name, now) }
                .onSuccess { out += it }
                .onFailure { firstError = firstError ?: it.message }
        }
        if (out.isEmpty()) throw OpenVpnParseException(firstError ?: "پروفایل OpenVPN پیدا نشد")
        return out.take(MAX_PROFILES)
    }

    /** Every `.ovpn` / `.conf` inside a zip. */
    fun parseZip(bytes: ByteArray, now: Long = System.currentTimeMillis()): List<OpenVpnProfile> {
        val out = ArrayList<OpenVpnProfile>()
        var firstError: String? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val entryName = entry.name.substringAfterLast('/')
                if (entry.isDirectory || !(entryName.endsWith(".ovpn", true) || entryName.endsWith(".conf", true))) continue
                val body = zip.readBytes().take(MAX_ENTRY_BYTES).toByteArray().decodeToString()
                runCatching { parseAll(body, entryName.substringBeforeLast('.'), now) }
                    .onSuccess { out += it }
                    .onFailure { firstError = firstError ?: "$entryName: ${it.message}" }
                if (out.size >= MAX_PROFILES) break
            }
        }
        if (out.isEmpty()) throw OpenVpnParseException(firstError ?: "در فایل zip پروفایل OpenVPN نبود")
        return out.take(MAX_PROFILES)
    }

    /** One profile. Throws [OpenVpnParseException] with the reason when the core cannot run it. */
    fun parse(
        text: String,
        name: String?,
        now: Long = System.currentTimeMillis(),
        countryCode: String? = null,
        allowPendingAuth: Boolean = false,
    ): OpenVpnProfile {
        val blocks = HashMap<String, String>()
        val directives = ArrayList<List<String>>()
        var openTag: String? = null
        val body = StringBuilder()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            val tag = openTag
            if (tag != null) {
                if (line.equals("</$tag>", ignoreCase = true)) {
                    blocks[tag] = body.toString().trim() + "\n"
                    body.setLength(0)
                    openTag = null
                } else {
                    body.append(line).append('\n')
                }
                continue
            }
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val open = OPEN_TAG.matchEntire(line)
            if (open != null) {
                openTag = open.groupValues[1].lowercase()
                continue
            }
            directives += line.split(WS).filter { it.isNotEmpty() }
        }
        if (openTag != null) throw OpenVpnParseException("بلوک <$openTag> بسته نشده است")

        fun first(key: String): List<String>? = directives.firstOrNull { it[0].equals(key, ignoreCase = true) }
        fun has(key: String): Boolean = directives.any { it[0].equals(key, ignoreCase = true) }

        // Features the core does not have: refuse with the reason rather than fail at connect.
        for (unsupported in listOf("tls-auth", "tls-crypt", "tls-crypt-v2")) {
            if (has(unsupported) || blocks.containsKey(unsupported)) {
                throw OpenVpnParseException("این پروفایل $unsupported دارد که هستهٔ OpenVPN برنامه پشتیبانی نمی‌کند")
            }
        }
        if (has("pkcs12") || blocks.containsKey("pkcs12")) throw OpenVpnParseException("پروفایل pkcs12 پشتیبانی نمی‌شود؛ <cert> و <key> لازم است")

        val remote = first("remote") ?: throw OpenVpnParseException("خط remote در پروفایل نیست")
        val host = remote.getOrNull(1)?.trim('[', ']')?.takeIf { it.isNotBlank() }
            ?: throw OpenVpnParseException("آدرس سرور در خط remote نیست")
        val port = remote.getOrNull(2)?.toIntOrNull()
            ?: first("port")?.getOrNull(1)?.toIntOrNull()
            ?: first("rport")?.getOrNull(1)?.toIntOrNull()
            ?: DEFAULT_PORT
        if (port !in 1..65535) throw OpenVpnParseException("پورت سرور نامعتبر است")
        val proto = normalizeProto(remote.getOrNull(3) ?: first("proto")?.getOrNull(1) ?: "udp")

        val cipher = cipherOf(first("cipher")?.getOrNull(1), first("data-ciphers")?.getOrNull(1) ?: first("ncp-ciphers")?.getOrNull(1))
        val auth = (first("auth")?.getOrNull(1) ?: OpenVpnProfile.DEFAULT_AUTH).uppercase()
        if (auth !in OpenVpnProfile.SUPPORTED_AUTH) throw OpenVpnParseException("auth $auth پشتیبانی نمی‌شود (SHA1، SHA256 یا SHA512)")
        val compress = compressOf(first("compress"), first("comp-lzo"))

        if (first("ca")?.size?.let { it > 1 } == true && !blocks.containsKey("ca")) {
            throw OpenVpnParseException("گواهی ca در فایل جدا است؛ پروفایلی با <ca> داخل فایل لازم است")
        }
        val ca = blocks["ca"]?.takeIf { it.contains("BEGIN CERTIFICATE") }
            ?: throw OpenVpnParseException("گواهی <ca> در پروفایل نیست")
        val cert = blocks["cert"]?.takeIf { it.contains("BEGIN CERTIFICATE") }.orEmpty()
        val key = blocks["key"]?.takeIf { it.contains("PRIVATE KEY") }.orEmpty()
        val creds = blocks["auth-user-pass"]?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val username = creds.getOrNull(0).orEmpty()
        val password = creds.getOrNull(1).orEmpty()
        val hasCert = cert.isNotEmpty() && key.isNotEmpty()
        val wantsPassword = has("auth-user-pass")
        if (wantsPassword && !allowPendingAuth && (username.isEmpty() || password.isEmpty())) {
            throw OpenVpnParseException("این پروفایل نام کاربری و رمز می‌خواهد؛ آن‌ها را در بلوک <auth-user-pass> (دو خط) داخل فایل بگذارید")
        }
        if (!hasCert && !allowPendingAuth && username.isEmpty()) throw OpenVpnParseException("پروفایل نه <cert>/<key> دارد نه نام کاربری و رمز")

        val label = name?.trim()?.takeIf { it.isNotEmpty() } ?: host
        val id = ID_PREFIX + digest("$host|$port|$proto|${cert.hashCode()}|$username")
        return OpenVpnProfile(
            id = id, name = label.take(60), remoteHost = host, port = port, proto = proto,
            ca = ca, cert = cert, key = key, username = username, password = password,
            cipher = cipher, auth = auth, compress = compress,
            countryCode = countryCode?.uppercase()?.takeIf { it.length == 2 }, addedAt = now,
        )
    }

    internal fun normalizeProto(raw: String): String = when (raw.lowercase()) {
        "tcp", "tcp-client", "tcp4", "tcp4-client", "tcp6", "tcp6-client" -> "tcp"
        "udp", "udp4", "udp6" -> "udp"
        else -> throw OpenVpnParseException("proto $raw پشتیبانی نمی‌شود")
    }

    internal fun cipherOf(cipher: String?, dataCiphers: String?): String {
        val explicit = cipher?.uppercase()
        if (explicit != null && explicit in OpenVpnProfile.SUPPORTED_CIPHERS) return explicit
        // A server that negotiates (data-ciphers) takes the first supported one it lists.
        dataCiphers?.split(':')?.map { it.trim().uppercase() }?.firstOrNull { it in OpenVpnProfile.SUPPORTED_CIPHERS }?.let { return it }
        if (explicit != null) throw OpenVpnParseException("cipher $explicit پشتیبانی نمی‌شود (AES-CBC یا AES-GCM)")
        return OpenVpnProfile.DEFAULT_CIPHER
    }

    internal fun compressOf(compress: List<String>?, compLzo: List<String>?): String {
        if (compress != null) {
            return when (compress.getOrNull(1)?.lowercase()) {
                null -> "empty"
                "stub" -> "stub"
                else -> throw OpenVpnParseException("فشرده‌سازی ${compress.getOrNull(1)} پشتیبانی نمی‌شود")
            }
        }
        if (compLzo != null) {
            // Only the "no compression" framing: the core never compresses and cannot inflate.
            return when (compLzo.getOrNull(1)?.lowercase()) {
                null, "no", "adaptive" -> "lzo-no"
                else -> throw OpenVpnParseException("فشرده‌سازی comp-lzo پشتیبانی نمی‌شود")
            }
        }
        return ""
    }

    internal fun digest(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    const val ID_PREFIX = "own:"
    private const val DEFAULT_PORT = 1194
    private const val MAX_ENTRY_BYTES = 512 * 1024
    private val WS = Regex("\\s+")
    private val OPEN_TAG = Regex("^<([A-Za-z0-9-]+)>$")
    private val REMOTE_LINE = Regex("(?m)^\\s*remote\\s+\\S+")
}

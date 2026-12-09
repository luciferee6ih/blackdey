package com.uacspoofer.mobile.engine.openvpn.tunnelbear

import com.uacspoofer.mobile.engine.openvpn.OpenVpnParseException
import com.uacspoofer.mobile.engine.openvpn.OpenVpnProfile
import com.uacspoofer.mobile.engine.openvpn.OpenVpnProfileParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Converts TunnelBear's official OpenVPN bundle (`openvpn.zip`) into self-contained inline
 * [OpenVpnProfile]s parsed by [OpenVpnProfileParser].
 *
 * No credentials are bundled or invented here: `auth-user-pass <file>` is normalized to plain
 * `auth-user-pass`, and the caller supplies the user's own [TunnelBearAccount] credentials when
 * building runnable profiles.
 */
object TunnelBearBundle {

    const val OFFICIAL_BUNDLE_URL = "https://tunnelbear.s3.amazonaws.com/support/linux/openvpn.zip"
    const val MAX_BUNDLE_BYTES = 5 * 1024 * 1024

    private const val MAX_ENTRY_BYTES = 512 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private val INLINE_DIRECTIVES = setOf("ca", "cert", "key", "tls-auth", "tls-crypt")
    private val OPEN_TAG = Regex("^<([A-Za-z0-9-]+)>$")

    data class ConvertedEntry(
        val fileName: String,
        val displayName: String,
        val ovpnText: String,
        val profile: OpenVpnProfile,
    )

    private data class ZipFiles(
        val ovpnEntries: List<Pair<String, String>>,
        val byPath: Map<String, String>,
        val byPathLower: Map<String, String>,
        val byBaseName: Map<String, String>,
        val byBaseNameLower: Map<String, String>,
    )

    /**
     * Extracts every `.ovpn` (or `.conf`) from [zipBytes], inlines referenced certificate/key files
     * (`ca`, `cert`, `key`, `tls-auth`, `tls-crypt`), removes their external path directives,
     * replaces `auth-user-pass <file>` with plain `auth-user-pass`, derives the display name from
     * the file name, and parses the result via [OpenVpnProfileParser.parse].
     */
    fun convert(zipBytes: ByteArray, now: Long = System.currentTimeMillis()): List<ConvertedEntry> {
        val archive = readArchive(zipBytes)
        if (archive.ovpnEntries.isEmpty()) {
            throw OpenVpnParseException("No .ovpn profiles found in TunnelBear zip")
        }
        val out = ArrayList<ConvertedEntry>(archive.ovpnEntries.size)
        var firstError: String? = null
        for ((entryPath, rawOvpn) in archive.ovpnEntries) {
            val displayName = displayNameFromFileName(entryPath)
            runCatching {
                val inlined = inlineConfig(rawOvpn, entryPath, archive)
                val profile = OpenVpnProfileParser.parse(
                    text = inlined,
                    name = displayName,
                    now = now,
                    allowPendingAuth = true,
                )
                ConvertedEntry(
                    fileName = entryPath.substringAfterLast('/'),
                    displayName = displayName,
                    ovpnText = inlined,
                    profile = profile,
                )
            }.onSuccess { out += it }
                .onFailure { firstError = firstError ?: "$displayName: ${it.message}" }
            if (out.size >= OpenVpnProfileParser.MAX_PROFILES) break
        }
        if (out.isEmpty()) {
            throw OpenVpnParseException(firstError ?: "No valid TunnelBear OpenVPN profiles found")
        }
        return out
    }

    /**
     * Pure Kotlin conversion returning [OpenVpnProfile]s for every `.ovpn` inside [zipBytes].
     * Optional [username] and [password] from [TunnelBearAccount] are attached only when supplied.
     */
    fun parse(
        zipBytes: ByteArray,
        username: String = "",
        password: String = "",
        now: Long = System.currentTimeMillis(),
    ): List<OpenVpnProfile> {
        val user = username.trim()
        val entries = convert(zipBytes, now)
        if (user.isEmpty() || password.isEmpty()) return entries.map { it.profile }
        return entries.map { it.profile.copy(username = user, password = password) }
    }

    /**
     * Downloads the official TunnelBear OpenVPN zip bundle using [HttpURLConnection] with
     * bounded timeouts and a 5 MB size cap. Never invoked automatically.
     */
    fun downloadBundle(
        url: String = OFFICIAL_BUNDLE_URL,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        maxBytes: Int = MAX_BUNDLE_BYTES,
    ): ByteArray {
        val cap = maxBytes.coerceIn(1, MAX_BUNDLE_BYTES)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("TunnelBear bundle download failed (HTTP $code)")
            }
            val declaredLength = conn.contentLengthLong
            if (declaredLength > cap) {
                throw IOException("TunnelBear bundle exceeds $cap byte limit")
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > cap) {
                        throw IOException("TunnelBear bundle exceeds $cap byte limit")
                    }
                    out.write(buf, 0, read)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    internal fun inlineConfig(
        rawOvpn: String,
        entryPath: String,
        filesByRelativePath: Map<String, String>,
    ): String {
        val byPath = LinkedHashMap<String, String>()
        val byPathLower = LinkedHashMap<String, String>()
        val byBase = LinkedHashMap<String, String>()
        val byBaseLower = LinkedHashMap<String, String>()
        filesByRelativePath.forEach { (k, v) ->
            val norm = normalizeZipPath(k)
            val base = norm.substringAfterLast('/')
            byPath[norm] = v
            byPathLower[norm.lowercase()] = v
            byBase.putIfAbsent(base, v)
            byBaseLower.putIfAbsent(base.lowercase(), v)
        }
        return inlineConfig(
            rawOvpn = rawOvpn,
            entryPath = entryPath,
            archive = ZipFiles(emptyList(), byPath, byPathLower, byBase, byBaseLower),
        )
    }

    private fun inlineConfig(rawOvpn: String, entryPath: String, archive: ZipFiles): String {
        val entryDir = normalizeZipPath(entryPath).substringBeforeLast('/', "")
        val outLines = ArrayList<String>()
        val inlinedBlocks = LinkedHashMap<String, String>()
        var keyDirection: String? = null
        var hasKeyDirection = false
        var openTag: String? = null

        for (rawLine in rawOvpn.trimStart('\uFEFF').lineSequence()) {
            val trimmed = rawLine.trim()
            val activeTag = openTag
            if (activeTag != null) {
                outLines += rawLine
                if (trimmed.equals("</$activeTag>", ignoreCase = true)) {
                    openTag = null
                }
                continue
            }
            val openMatch = OPEN_TAG.matchEntire(trimmed)
            if (openMatch != null) {
                openTag = openMatch.groupValues[1].lowercase()
                outLines += rawLine
                continue
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) {
                outLines += rawLine
                continue
            }

            val tokens = tokenizeDirective(trimmed)
            val key = tokens.firstOrNull()?.lowercase().orEmpty()
            if (key in INLINE_DIRECTIVES && tokens.size >= 2) {
                val ref = tokens[1]
                if (!ref.equals("[inline]", ignoreCase = true)) {
                    val content = resolveReferencedFile(entryDir, ref, archive)
                        ?: throw OpenVpnParseException("Referenced $key file '$ref' not found in zip")
                    inlinedBlocks[key] = content.trim()
                    if (key == "tls-auth" && tokens.size >= 3 && (tokens[2] == "0" || tokens[2] == "1")) {
                        keyDirection = tokens[2]
                    }
                }
                continue
            }
            if (key == "auth-user-pass") {
                outLines += "auth-user-pass"
                continue
            }
            if (key == "key-direction") {
                hasKeyDirection = true
            }
            outLines += rawLine
        }

        if (keyDirection != null && !hasKeyDirection) {
            outLines += "key-direction $keyDirection"
        }
        inlinedBlocks.forEach { (tag, content) ->
            outLines += "<$tag>"
            outLines += content
            outLines += "</$tag>"
        }
        return outLines.joinToString("\n")
    }

    private fun readArchive(zipBytes: ByteArray): ZipFiles {
        val ovpnEntries = ArrayList<Pair<String, String>>()
        val byPath = LinkedHashMap<String, String>()
        val byPathLower = LinkedHashMap<String, String>()
        val byBase = LinkedHashMap<String, String>()
        val byBaseLower = LinkedHashMap<String, String>()
        var totalRead = 0

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val normPath = normalizeZipPath(entry.name)
                val baseName = normPath.substringAfterLast('/')
                if (normPath.isEmpty() || normPath.startsWith("__MACOSX/") || baseName.startsWith("._")) {
                    continue
                }
                val entryBytes = readBoundedEntry(zip, MAX_ENTRY_BYTES)
                totalRead += entryBytes.size
                if (totalRead > MAX_BUNDLE_BYTES * 4) {
                    throw OpenVpnParseException("TunnelBear zip expanded past safety cap")
                }
                val text = entryBytes.decodeToString()
                byPath[normPath] = text
                byPathLower[normPath.lowercase()] = text
                byBase.putIfAbsent(baseName, text)
                byBaseLower.putIfAbsent(baseName.lowercase(), text)
                if (baseName.endsWith(".ovpn", ignoreCase = true) || baseName.endsWith(".conf", ignoreCase = true)) {
                    ovpnEntries += normPath to text
                }
            }
        }
        return ZipFiles(ovpnEntries, byPath, byPathLower, byBase, byBaseLower)
    }

    private fun readBoundedEntry(zip: ZipInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw OpenVpnParseException("Zip entry exceeds $maxBytes byte limit")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun resolveReferencedFile(entryDir: String, rawRef: String, archive: ZipFiles): String? {
        val cleanRef = normalizeZipPath(rawRef)
        val candidates = ArrayList<String>(3)
        if (entryDir.isNotEmpty()) {
            candidates += resolveRelativePath(entryDir, cleanRef)
        }
        candidates += cleanRef
        for (c in candidates) {
            archive.byPath[c]?.let { return it }
            archive.byPathLower[c.lowercase()]?.let { return it }
        }
        val base = cleanRef.substringAfterLast('/')
        return archive.byBaseName[base] ?: archive.byBaseNameLower[base.lowercase()]
    }

    private fun resolveRelativePath(dir: String, ref: String): String {
        val stack = ArrayList<String>()
        for (part in dir.split('/')) {
            if (part.isNotEmpty() && part != ".") stack += part
        }
        for (part in ref.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack += part
            }
        }
        return stack.joinToString("/")
    }

    private fun normalizeZipPath(path: String): String =
        path.replace('\\', '/').trim().trimStart('/').removePrefix("./")

    internal fun displayNameFromFileName(entryPath: String): String {
        val base = entryPath.substringAfterLast('/').substringBeforeLast('.')
        return base.replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifBlank { "TunnelBear" }
    }

    internal fun tokenizeDirective(line: String): List<String> {
        val tokens = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (quote != null) {
                if (c == quote) {
                    quote = null
                } else if (c == '\\' && quote == '"' && i + 1 < line.length) {
                    cur.append(line[++i])
                } else {
                    cur.append(c)
                }
            } else {
                when {
                    c == '"' || c == '\'' -> quote = c
                    c.isWhitespace() -> {
                        if (cur.isNotEmpty()) {
                            tokens += cur.toString()
                            cur.setLength(0)
                        }
                    }
                    c == '#' || c == ';' -> break
                    else -> cur.append(c)
                }
            }
            i++
        }
        if (cur.isNotEmpty()) tokens += cur.toString()
        return tokens
    }
}

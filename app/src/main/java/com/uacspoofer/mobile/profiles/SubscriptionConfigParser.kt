package com.uacspoofer.mobile.profiles

import java.util.ArrayDeque

data class SubscriptionParseResult(
    val profiles: List<ProxyProfile>,
    val invalidCount: Int,
    val decodedPayloadCount: Int,
    val truncated: Boolean,
)


object SubscriptionConfigParser {
    private val ZERO_WIDTH_OR_BOM = Regex("[\uFEFF\u200B\u200C\u200D\u2060]")

    fun sanitizeInput(raw: String): String =
        raw.replace(ZERO_WIDTH_OR_BOM, "")
            .replace("&", "&", ignoreCase = true)

    fun parse(raw: String, maxProfiles: Int = MAX_PROFILES): SubscriptionParseResult {
        if (raw.isBlank()) return SubscriptionParseResult(emptyList(), 0, 0, false)
        val sanitized = sanitizeInput(raw)
        val sourceWasTruncated = sanitized.length > MAX_SOURCE_CHARS
        val payloads = expandPayloads(sanitized)
        val uris = LinkedHashSet<String>()
        var truncated = false
        payloads.forEach { payload ->
            ProfileUriParser.extractUris(payload).forEach { uri ->
                if (uris.size < maxProfiles) uris += uri else truncated = true
            }
        }

        val profiles = ArrayList<ProxyProfile>(uris.size)
        val signatures = HashSet<String>(uris.size)
        var invalid = 0
        uris.forEach { uri ->
            runCatching { ProfileUriParser.parseForSniMaker(uri) }
                .onSuccess { profile ->
                    val signature = ProfileUriParser.canonicalUri(profile)
                    if (signatures.add(signature)) profiles += profile
                }
                .onFailure { invalid++ }
        }
        return SubscriptionParseResult(
            profiles = profiles,
            invalidCount = invalid,
            decodedPayloadCount = (payloads.size - 1).coerceAtLeast(0),
            truncated = truncated || sourceWasTruncated,
        )
    }

    private fun expandPayloads(raw: String): List<String> {
        val queue = ArrayDeque<Pair<String, Int>>()
        val payloads = ArrayList<String>()
        val seenPayloads = HashSet<String>()

        fun enqueue(text: String, depth: Int) {
            val clean = sanitizeInput(text).trim().take(MAX_SOURCE_CHARS)
            if (clean.isNotBlank() && seenPayloads.add(clean)) queue.add(clean to depth)
        }

        enqueue(raw, 0)
        while (queue.isNotEmpty() && payloads.size < MAX_DECODED_PAYLOADS) {
            val (text, depth) = queue.removeFirst()
            payloads += text
            if (depth >= MAX_BASE64_DEPTH) continue

            // Support data:text/plain;base64,... subscription payloads
            if (text.startsWith("data:", ignoreCase = true) && text.contains("base64,", ignoreCase = true)) {
                val b64 = text.substringAfter("base64,", "").trim()
                decodeCandidate(b64)?.let { enqueue(it, depth + 1) }
            }

            val collapsed = text.trim().trim('`', '"', '\'').filterNot(Char::isWhitespace)
            decodeCandidate(collapsed)?.let { enqueue(it, depth + 1) }
            text.lineSequence().take(MAX_BASE64_LINES).forEach { line ->
                val trimmedLine = line.trim().trim('`', '"', '\'')
                if (trimmedLine.startsWith("data:", ignoreCase = true) && trimmedLine.contains("base64,", ignoreCase = true)) {
                    decodeCandidate(trimmedLine.substringAfter("base64,", "").trim())?.let { enqueue(it, depth + 1) }
                } else {
                    decodeCandidate(trimmedLine)?.let { enqueue(it, depth + 1) }
                }
            }
        }
        return payloads
    }

    private fun decodeCandidate(value: String): String? {
        if (value.length !in MIN_BASE64_LENGTH..MAX_BASE64_LENGTH) return null
        if (value.contains("://")) return null
        val normalized = value.trimEnd('=')
        if (normalized.length < MIN_BASE64_LENGTH - 2) return null
        if (!normalized.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '-' || it == '_' }) return null
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            1 -> return null
            else -> normalized
        }
        return runCatching { Base64Codec.decode(padded).toString(Charsets.UTF_8) }
            .getOrNull()
            ?.takeIf { decoded ->
                !decoded.contains('\uFFFD') && (
                    decoded.contains("://") || decoded.count { it == '\n' } >= 1 ||
                        decoded.filterNot(Char::isWhitespace).let { nested ->
                            nested.length >= MIN_BASE64_LENGTH && nested.all {
                                it.isLetterOrDigit() || it == '+' || it == '/' || it == '-' || it == '_' || it == '='
                            }
                        }
                    )
            }
    }

    private const val MAX_PROFILES = 10_000
    private const val MAX_SOURCE_CHARS = 24 * 1024 * 1024
    private const val MAX_DECODED_PAYLOADS = MAX_PROFILES + 32
    private const val MAX_BASE64_LINES = 12_000
    private const val MAX_BASE64_DEPTH = 3
    private const val MIN_BASE64_LENGTH = 24
    private const val MAX_BASE64_LENGTH = 24 * 1024 * 1024
}

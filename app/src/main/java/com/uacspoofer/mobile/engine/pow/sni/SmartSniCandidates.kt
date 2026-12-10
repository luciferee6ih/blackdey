package com.uacspoofer.mobile.engine.pow.sni

import java.util.Locale

object SmartSniCandidates {
    const val DEFAULT_SNI = "www.cloudflare.com"

    /**
     * Candidate Cloudflare-fronted hostnames for MASQUE-h2 SNI rotation.
     * - "chatgpt.com": verified working on 2026-12-07 when www.cloudflare.com was blocked over IPv4.
     * - All other entries below are UNVERIFIED plausible Cloudflare-fronted, commonly whitelisted hostnames.
     */
    val DEFAULTS: List<String> = listOf(
        "chatgpt.com",
        "discord.com", // unverified
        "cdn.discordapp.com", // unverified
        "claude.ai", // unverified
        "speed.cloudflare.com", // unverified
        "one.one.one.one", // unverified
        "medium.com", // unverified
        "notion.so", // unverified
    )

    private const val MAX_CUSTOM_ENTRIES = 64
    private const val MAX_CUSTOM_TEXT_LENGTH = 4096
    private val LABEL_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val SPLIT_REGEX = Regex("[,;\\r\\n]+")

    fun candidates(customSnis: String = ""): List<String> {
        val custom = parseCustomSnis(customSnis)
        val merged = LinkedHashSet<String>(custom.size + DEFAULTS.size)
        // Hybrid mode: user's manual entries are always tried first, then smart defaults.
        merged.addAll(custom)
        merged.addAll(DEFAULTS)
        return merged.toList()
    }

    fun parseCustomSnis(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.take(MAX_CUSTOM_TEXT_LENGTH)
            .split(SPLIT_REGEX)
            .asSequence()
            .map { it.trim().lowercase(Locale.US) }
            .filter(::isValidHostname)
            .distinct()
            .take(MAX_CUSTOM_ENTRIES)
            .toList()
    }

    fun normalizeCustomSnis(raw: String): String =
        parseCustomSnis(raw).joinToString(",")

    fun isValidHostname(raw: String): Boolean {
        val host = raw.trim().lowercase(Locale.US)
        if (host.length !in 1..253) return false
        if (host.startsWith('.') || host.endsWith('.')) return false
        if (!host.contains('.')) return false
        if (host.any { it.isWhitespace() || it == ':' || it == '/' || it == '\\' }) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        if (!labels.all { it.length in 1..63 && LABEL_REGEX.matches(it) }) return false
        // Reject numeric IPv4 literals such as 1.1.1.1 by requiring at least one letter in the TLD.
        val tld = labels.last()
        return tld.any { it in 'a'..'z' }
    }
}

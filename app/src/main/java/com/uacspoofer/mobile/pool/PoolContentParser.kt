package com.uacspoofer.mobile.pool

import java.util.regex.Pattern

object PoolContentParser {
    fun links(text: String, schemes: Set<String>): List<String> {
        if (text.isBlank() || schemes.isEmpty()) return emptyList()
        val normalizedSchemes = schemes.map { it.removeSuffix("://").lowercase() }.filter { it.isNotEmpty() }
        if (normalizedSchemes.isEmpty()) return emptyList()
        val schemePattern = normalizedSchemes.joinToString("|") { Pattern.quote(it) }
        val regex = Pattern.compile("(?i)(?:^|(?<=[^a-zA-Z0-9_-]))(($schemePattern)://[^\\s<>\"'`]+)")
        val matcher = regex.matcher(text)
        val result = LinkedHashSet<String>()

        while (matcher.find()) {
            var raw = matcher.group(1) ?: continue
            raw = stripWrappingAndTrailing(raw)
            raw = TelegramHtmlExtractor.decodeHtml(raw)
            if (raw.isNotBlank()) {
                result.add(raw)
            }
        }
        return result.toList()
    }

    private fun stripWrappingAndTrailing(input: String): String {
        var s = input.trim()
        val leadingWrapping = setOf('`', '\'', '"', '<', '(', '[', '{')
        while (s.isNotEmpty() && s.first() in leadingWrapping) {
            s = s.substring(1)
        }
        val trailingPunctuation = setOf('`', '\'', '"', '>', ')', ']', '}', ',', '.', ';', ':')
        while (s.isNotEmpty() && s.last() in trailingPunctuation) {
            s = s.substring(0, s.length - 1)
        }
        return s
    }

    fun wireGuardConfigs(text: String): List<String> {
        val clean = text.trim().trim('\uFEFF')
        if (!clean.contains("[Interface]", ignoreCase = true)) return emptyList()
        val blocks = clean.split(Regex("(?im)^(?=\\s*\\[Interface\\])"))
            .map { it.trim() }
            .filter { it.contains("[Interface]", ignoreCase = true) && it.contains("[Peer]", ignoreCase = true) }
        val out = LinkedHashSet<String>()
        for (block in blocks) {
            if (block.isNotBlank()) {
                out.add(block)
            }
        }
        return out.toList()
    }
}

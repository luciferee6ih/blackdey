package com.uacspoofer.mobile.pool

import java.util.regex.Pattern

object TelegramHtmlExtractor {
    private val MESSAGE_BLOCK_REGEX = Pattern.compile(
        "<div[^>]+class=\"[^\"]*tgme_widget_message_text[^\"]*\"[^>]*>(.*?)</div>\\s*(?=<div[^>]+class=\"[^\"]*tgme_widget_message_footer|<div[^>]+class=\"[^\"]*tgme_widget_message_info|$)",
        Pattern.DOTALL or Pattern.CASE_INSENSITIVE
    )
    private val BR_TAG_REGEX = Pattern.compile("<br\\s*/?>", Pattern.CASE_INSENSITIVE)
    private val HTML_TAG_REGEX = Pattern.compile("<[^>]+>")
    private val ENTITY_REGEX = Pattern.compile("&(#?[a-zA-Z0-9]+);")

    fun extract(html: String): List<String> {
        val out = mutableListOf<String>()
        val matcher = MESSAGE_BLOCK_REGEX.matcher(html)
        while (matcher.find()) {
            val rawBlock = matcher.group(1) ?: continue
            val withNewlines = BR_TAG_REGEX.matcher(rawBlock).replaceAll("\n")
            val stripped = HTML_TAG_REGEX.matcher(withNewlines).replaceAll("")
            val decoded = decodeHtml(stripped).trim()
            if (decoded.isNotEmpty()) {
                out.add(decoded)
            }
        }
        return out
    }

    fun decodeHtml(text: String): String {
        val matcher = ENTITY_REGEX.matcher(text)
        val sb = StringBuffer()
        while (matcher.find()) {
            val entity = matcher.group(1) ?: ""
            val replacement = when {
                entity.equals("amp", ignoreCase = true) -> "&"
                entity.equals("lt", ignoreCase = true) -> "<"
                entity.equals("gt", ignoreCase = true) -> ">"
                entity.equals("quot", ignoreCase = true) -> "\""
                entity.equals("apos", ignoreCase = true) || entity == "#39" -> "'"
                entity.equals("nbsp", ignoreCase = true) -> " "
                entity.startsWith("#x", ignoreCase = true) -> {
                    entity.substring(2).toIntOrNull(16)?.toChar()?.toString() ?: matcher.group(0)
                }
                entity.startsWith("#") -> {
                    entity.substring(1).toIntOrNull(10)?.toChar()?.toString() ?: matcher.group(0)
                }
                else -> matcher.group(0)
            }
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement))
        }
        matcher.appendTail(sb)
        return sb.toString()
    }
}

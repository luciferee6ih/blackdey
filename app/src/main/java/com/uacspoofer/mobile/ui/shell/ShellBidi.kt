package com.uacspoofer.mobile.ui.shell

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily

/*
 * Latin words inside Persian shell text. The Persian UI font (Vazirmatn FD) draws every digit as a
 * Persian digit, so "SOCKS5" showed as "SOCKS۵" and "HTTP/2" as "HTTP/۲". And in a right-to-left
 * sentence a Latin token that starts with punctuation, like ".ir" in "(.ir)", lost its dot to the
 * wrong side. Pure helpers (ShellBidiTest); applied by SText in the Persian UI.
 */

private const val LRI = '\u2066'
private const val PDI = '\u2069'

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
private fun Char.isTokenChar() = isAsciiLetter() || this in '0'..'9' || this == '.' || this == '-' || this == '_' || this == '/' || this == ':' || this == '+'
private fun Char.isRtlLetter() = this in '\u0600'..'\u06FF' || this in '\uFB50'..'\uFDFF' || this in '\uFE70'..'\uFEFF'

/**
 * Ranges of the Latin tokens in [text]: runs of letters, digits and . - _ / : + with a Latin letter,
 * without trailing punctuation.
 */
internal fun latinTokens(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    var i = 0
    while (i < text.length) {
        if (!text[i].isTokenChar()) { i++; continue }
        val start = i
        while (i < text.length && text[i].isTokenChar()) i++
        // Punctuation after the token is the sentence's ("… Hysteria2." / "SOCKS5:"), not the token's.
        var end = i
        while (end > start && !text[end - 1].isLetterOrDigit()) end--
        if ((start until end).any { text[it].isAsciiLetter() }) out.add(start until end)
    }
    return out
}

/**
 * In a right-to-left sentence, isolates (LRI ... PDI) each Latin token that starts with
 * punctuation (".ir", "/api", "-plain"), so the punctuation stays on its own token. Text already
 * using isolates, and text without Persian letters, is returned as it is.
 */
internal fun isolatePunctuatedLatin(text: String): String {
    if (text.none { it.isRtlLetter() } || text.any { it in '\u2066'..'\u2069' }) return text
    val tokens = latinTokens(text).filter { r ->
        !text[r.first].isLetterOrDigit()
    }
    if (tokens.isEmpty()) return text
    val sb = StringBuilder(text.length + tokens.size * 2)
    var at = 0
    for (r in tokens) {
        sb.append(text, at, r.first)
        sb.append(LRI).append(text, r.first, r.last + 1).append(PDI)
        at = r.last + 1
    }
    sb.append(text, at, text.length)
    return sb.toString()
}

/** Index ranges of the ASCII digits that belong to a Latin token ("SOCKS5", "HTTP/2", "IPv6"). */
internal fun latinTokenDigits(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    for (r in latinTokens(text)) {
        var i = r.first
        while (i <= r.last) {
            if (text[i] in '0'..'9') {
                val s = i
                while (i <= r.last && text[i] in '0'..'9') i++
                out.add(s until i)
            } else {
                i++
            }
        }
    }
    return out
}

/** Persian-UI shell text: punctuated Latin tokens isolated, Latin-token digits in the default font. */
internal fun shellPersianText(text: String): AnnotatedString {
    val shown = isolatePunctuatedLatin(text)
    val digits = latinTokenDigits(shown)
    if (digits.isEmpty()) return AnnotatedString(shown)
    val latin = SpanStyle(fontFamily = FontFamily.Default)
    return buildAnnotatedString {
        append(shown)
        for (r in digits) addStyle(latin, r.first, r.last + 1)
    }
}

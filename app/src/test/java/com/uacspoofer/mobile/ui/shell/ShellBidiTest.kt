package com.uacspoofer.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellBidiTest {
    @Test fun protocolDigitsAreMarkedLatin() {
        val t = "پراکسی‌های رایگان SOCKS5"
        val d = latinTokenDigits(t)
        assertEquals(1, d.size)
        assertEquals("5", t.substring(d[0].first, d[0].last + 1))
        val h = "HTTPS (MASQUE، HTTP/1 · 2 · 3) و IPv6"
        val digits = latinTokenDigits(h).map { h.substring(it.first, it.last + 1) }
        assertEquals(listOf("1", "6"), digits)
    }

    @Test fun plainNumbersAndPersianDigitsAreLeftAlone() {
        assertTrue(latinTokenDigits("۲۰۲۲ و 120 ثانیه").isEmpty())
    }

    @Test fun leadingDotTokenIsIsolatedSentencePunctuationIsNot() {
        val t = "سایت‌های ایرانی (.ir) مستقیم"
        assertEquals("سایت‌های ایرانی (\u2066.ir\u2069) مستقیم", isolatePunctuatedLatin(t))
        val end = "از Hysteria2."
        assertEquals(end, isolatePunctuatedLatin(end))
        assertEquals("Hysteria2", end.substring(latinTokens(end)[0].first, latinTokens(end)[0].last + 1))
    }

    @Test fun latinOnlyAndPreIsolatedTextUnchanged() {
        assertEquals("(.ir)", isolatePunctuatedLatin("(.ir)"))
        val pre = "پورت \u20661080\u2069"
        assertEquals(pre, isolatePunctuatedLatin(pre))
    }

    @Test fun annotatedKeepsTheText() {
        val a = shellPersianText("یک SOCKS5 محلی")
        assertEquals("یک SOCKS5 محلی", a.text)
        assertEquals(1, a.spanStyles.size)
    }
}

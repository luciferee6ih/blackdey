package com.uacspoofer.mobile.engine.foxy.arman

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArmanSignInDigitNormalizationTest {
    @Test
    fun normalizesPersianDigitsToAsciiAndTrims() {
        assertEquals("0123456789", ArmanSignInInput.normalizeDigits("  ۰۱۲۳۴۵۶۷۸۹  "))
    }

    @Test
    fun normalizesArabicIndicDigitsToAsciiAndTrims() {
        assertEquals("0123456789", ArmanSignInInput.normalizeDigits("\t٠١٢٣٤٥٦٧٨٩\n"))
    }

    @Test
    fun normalizesMixedDigitsAndPreservesLetters() {
        assertEquals("a1b2C9z0", ArmanSignInInput.normalizeDigits(" a۱b٢C۹z0 "))
    }

    @Test
    fun normalizesChallengeValuesPerStep() {
        assertEquals(
            "123456",
            ArmanSignInInput.normalizeChallengeValue(ArmanSignInStep.NEED_TOTP, " ۱۲۳-۴۵۶ "),
        )
        assertEquals(
            "654321",
            ArmanSignInInput.normalizeChallengeValue(ArmanSignInStep.NEED_EMAIL_CODE, " ٦٥٤ ٣٢١ "),
        )
        assertEquals(
            "AB12CD34",
            ArmanSignInInput.normalizeChallengeValue(ArmanSignInStep.NEED_UNBLOCK_CODE, " AB۱۲ CD۳۴ "),
        )
        assertEquals(
            "Xy9Z3",
            ArmanSignInInput.normalizeChallengeValue(ArmanSignInStep.NEED_CAPTCHA, "  Xy۹Z٣  "),
        )
    }

    @Test
    fun decodesValidCaptchaDataUrlAndRejectsInvalidOnes() {
        val dataUrl = "data:image/png;base64,SGVsbG8="
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), ArmanSignInInput.decodeCaptchaDataUrl(dataUrl))

        val multiline = "  data:image/jpeg;base64, SGVs\nbG8=  "
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), ArmanSignInInput.decodeCaptchaDataUrl(multiline))

        assertNull(ArmanSignInInput.decodeCaptchaDataUrl(""))
        assertNull(ArmanSignInInput.decodeCaptchaDataUrl("https://example.com/captcha.png"))
        assertNull(ArmanSignInInput.decodeCaptchaDataUrl("data:text/plain;base64,SGVsbG8="))
        assertNull(ArmanSignInInput.decodeCaptchaDataUrl("data:image/png;base64,%%%"))
    }
}

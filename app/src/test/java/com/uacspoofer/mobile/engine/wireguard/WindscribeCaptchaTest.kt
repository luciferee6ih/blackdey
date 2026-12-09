package com.uacspoofer.mobile.engine.wireguard

import java.net.URLDecoder
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindscribeCaptchaTest {

    @Test
    fun normalizeCaptchaAnswer_normalizesPersianArabicAndFullwidthDigitsAndStripsWhitespace() {
        assertEquals("1234", WsApi.normalizeCaptchaAnswer("  1234  "))
        assertEquals("0123456789", WsApi.normalizeCaptchaAnswer("۰۱۲۳۴۵۶۷۸۹"))
        assertEquals("0123456789", WsApi.normalizeCaptchaAnswer("٠١٢٣٤٥٦٧٨٩"))
        assertEquals("0123456789", WsApi.normalizeCaptchaAnswer("０１２３４５６７８９"))
        assertEquals("4290", WsApi.normalizeCaptchaAnswer("  ۴ ۲\u200C۹ ٠\u200F "))
        assertEquals("aB79", Windscribe.normalizeCaptchaAnswer(" a B ۷\u200E۹ "))
        assertEquals("", WsApi.normalizeCaptchaAnswer(" \t\n\u200C "))
    }

    @Test
    fun decodeCaptchaArt_preservesWhitespaceAndDecodesWrappedAndUnpaddedBase64() {
        val art = "   ___  \n  / _ \\ \n | | | |\n  \\___/ "
        val encoded = Base64.getEncoder().encodeToString(art.toByteArray(Charsets.UTF_8))
        val wrapped = encoded.chunked(12).joinToString("\n")
        val unpadded = encoded.trimEnd('=')

        assertEquals(art, WsApi.decodeCaptchaArt(encoded))
        assertEquals(art, WsApi.decodeCaptchaArt(wrapped))
        assertEquals(art, WsApi.decodeCaptchaArt(unpadded))

        val crlfArt = "  __ \r\n /_ |\r\n  |_|"
        val crlfEncoded = Base64.getEncoder().encodeToString(crlfArt.toByteArray(Charsets.UTF_8))
        assertEquals("  __ \n /_ |\n  |_|", WsApi.decodeCaptchaArt(crlfEncoded))

        // Already plain ASCII art and plain short digits stay unchanged.
        assertEquals(art, WsApi.decodeCaptchaArt(art))
        assertEquals("1234", WsApi.decodeCaptchaArt("1234"))
    }

    @Test
    fun parseAuthToken_handlesNullAsciiArtForPuzzleCaptcha() {
        val obj = JSONObject(
            """
            {
              "token": "tok-puzzle",
              "captcha": {
                "ascii_art": null,
                "background": "abc"
              }
            }
            """.trimIndent(),
        )
        val parsed = WsApi.parseAuthToken(obj)
        assertEquals("tok-puzzle", parsed.token)
        assertNull(parsed.asciiCaptcha)
        assertTrue(parsed.puzzleCaptcha)
    }

    @Test
    fun loginRequest_includesSecureTokenSigAndNormalizedSolutions() {
        val req = WsApi.login(" alice ", "pw", " ۱ ۲ ۳ ۴ ۵ ۶ ", "sec-tok", " ۵ ۶ ۷ ۸ ")
        val params = WsApi.finalParams(req, 1_700_000_000L).toMap()
        assertEquals("alice", params["username"])
        assertEquals("pw", params["password"])
        assertEquals("123456", params["2fa_code"])
        assertEquals("sec-tok", params["secure_token"])
        assertEquals(WsApi.secureTokenSig("sec-tok"), params["secure_token_sig"])
        assertEquals("5678", params["captcha_solution"])

        val http = WsApi.toHttp(req, WsApi.PRIMARY, 1_700_000_000L)
        val decodedBody = URLDecoder.decode(http.body, "UTF-8")
        assertTrue(decodedBody.contains("captcha_solution=5678"))
        assertTrue(decodedBody.contains("secure_token_sig=${WsApi.secureTokenSig("sec-tok")}"))
    }

    @Test
    fun executeLogin_retriesFreshAuthTokenAfterErrBadCaptcha708() {
        val firstArt = "  ## \n  ## "
        val secondArt = "  ** \n  ** "
        val secondArtB64 = Base64.getEncoder().encodeToString(secondArt.toByteArray(Charsets.UTF_8))
        val sentBodies = mutableListOf<String>()
        var authTokenCalls = 0
        var sessionCalls = 0

        val client = WsClient(
            transport = { http, _ ->
                if (http.url.endsWith("/AuthToken/login")) {
                    authTokenCalls++
                    200 to """{"data":{"token":"tok-$authTokenCalls","captcha":{"ascii_art":"$secondArtB64"}}}"""
                } else {
                    sessionCalls++
                    sentBodies += http.body.orEmpty()
                    403 to """{"errorCode":708,"errorMessage":"Bad captcha"}"""
                }
            },
            clock = { 1_700_000_000L },
        )

        val result = Windscribe.executeLogin(
            c = client,
            username = "user",
            password = "pw",
            code2fa = "",
            token = "tok-0",
            answer = " ۹ ۸ ۷ ۶ ",
            onLog = {},
            onSignedIn = { error("should not sign in on 708") },
        )

        assertEquals(1, sessionCalls)
        assertEquals(1, authTokenCalls)
        assertTrue(sentBodies.single().contains("captcha_solution=9876"))
        assertTrue(sentBodies.single().contains("secure_token=tok-0"))
        assertTrue(sentBodies.single().contains("secure_token_sig=${WsApi.secureTokenSig("tok-0")}"))

        val captcha = result as Windscribe.LoginResult.Captcha
        assertEquals(secondArt, captcha.art)
        assertEquals("tok-1", captcha.token)
        assertNotNull(captcha.error)
        assertFalse(firstArt == captcha.art)
    }

    @Test
    fun executeBeginAndLogin_supportsAsciiCaptchaAnd2faCodes1340And1341() {
        val art = "  _ \n | |\n |_|"
        val artB64 = Base64.getEncoder().encodeToString(art.toByteArray(Charsets.UTF_8))
        var stage = 0
        val client = WsClient(
            transport = { http, _ ->
                when {
                    http.url.endsWith("/AuthToken/login") ->
                        200 to """{"data":{"token":"t1","captcha":{"ascii_art":"$artB64"}}}"""
                    http.url.endsWith("/Session") -> {
                        stage++
                        when (stage) {
                            1 -> 403 to """{"errorCode":1340,"errorMessage":"2FA required"}"""
                            2 -> 403 to """{"errorCode":1341,"errorMessage":"Invalid 2FA"}"""
                            else -> 200 to """{"data":{"session_auth_hash":"hash-ok","username":"alice","traffic_used":0,"traffic_max":10737418240,"is_premium":0,"status":1,"loc_hash":"lh"}}"""
                        }
                    }
                    else -> error("unexpected ${http.url}")
                }
            },
            clock = { 1_700_000_000L },
        )

        val step1 = Windscribe.executeBegin(client, "alice", "pw", "", onLog = {}) {
            error("unexpected sign-in")
        }
        assertTrue(step1 is Windscribe.LoginResult.Captcha)
        assertEquals(art, (step1 as Windscribe.LoginResult.Captcha).art)

        val step2Need2fa = Windscribe.executeLogin(client, "alice", "pw", "", step1.token, "۱۲۳۴", onLog = {}) {
            error("unexpected sign-in")
        }
        assertTrue(step2Need2fa is Windscribe.LoginResult.Need2fa)

        val step2Bad2fa = Windscribe.executeLogin(client, "alice", "pw", "۰۰۰۰۰۰", step1.token, "۱۲۳۴", onLog = {}) {
            error("unexpected sign-in")
        }
        assertTrue(step2Bad2fa is Windscribe.LoginResult.Need2fa)

        val step2Ok = Windscribe.executeLogin(client, "alice", "pw", "۱۲۳۴۵۶", step1.token, "۱۲۳۴", onLog = {}) { s ->
            Windscribe.Account(token = s.authHash, username = s.username, deviceId = "dev-1", trafficUsed = s.trafficUsed, trafficMax = s.trafficMax)
        }
        assertTrue(step2Ok is Windscribe.LoginResult.Ok)
        assertEquals("hash-ok", (step2Ok as Windscribe.LoginResult.Ok).account.token)
    }
}

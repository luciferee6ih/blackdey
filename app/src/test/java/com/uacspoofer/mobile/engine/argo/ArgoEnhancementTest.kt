package com.uacspoofer.mobile.engine.argo

import com.uacspoofer.mobile.profiles.Base64Codec
import com.uacspoofer.mobile.profiles.ProfileUriParser
import com.uacspoofer.mobile.profiles.SubscriptionConfigParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoEnhancementTest {

    @Test
    fun collectorUrlShipsEmpty() {
        assertEquals("", Argo.OWNER_COLLECTOR_URL)
    }

    @Test
    fun subscriptionParserHandlesZeroWidthCharsUnpaddedBase64AndDataUri() {
        val vless = "vless://11111111-1111-1111-1111-111111111111@argo.example.com:443?type=ws&security=tls&sni=argo.example.com&host=argo.example.com&path=%2Fws#Argo1"
        val trojan = "trojan://secretpass@argo2.example.com:443?type=grpc&security=tls&sni=argo2.example.com&serviceName=grpc#Argo2"
        val rawList = "\uFEFF\u200B$vless\n$trojan\u200C"
        val unpaddedB64 = Base64Codec.encode(rawList.toByteArray(Charsets.UTF_8)).trimEnd('=')

        val fromB64 = SubscriptionConfigParser.parse(unpaddedB64)
        assertEquals(2, fromB64.profiles.size)
        assertEquals(0, fromB64.invalidCount)

        val fromDataUri = SubscriptionConfigParser.parse("data:text/plain;base64,$unpaddedB64")
        assertEquals(2, fromDataUri.profiles.size)
        assertEquals(0, fromDataUri.invalidCount)
    }

    @Test
    fun subscriptionParserHandlesHtmlAmpersandsAndBackticks() {
        val messy = "`vless://22222222-2222-2222-2222-222222222222@104.16.1.1:443?type=xhttp&security=tls&sni=cf.example.com&path=%2Fsplit#ArgoXhttp`"
        val res = SubscriptionConfigParser.parse(messy)
        assertEquals(1, res.profiles.size)
        assertEquals("xhttp", res.profiles.first().network)
        assertEquals("cf.example.com", res.profiles.first().sni)
    }

    @Test
    fun cloudflareFrontedDetectionMatchesOnlyFrontableTlsProfiles() {
        val wsTls = ProfileUriParser.parse(
            "vless://33333333-3333-3333-3333-333333333333@104.18.1.1:443?type=ws&security=tls&sni=cdn.example.com&path=%2F#CF",
        )
        assertTrue(Argo.isCloudflareFronted(wsTls))

        val reality = ProfileUriParser.parse(
            "vless://33333333-3333-3333-3333-333333333333@198.51.100.2:443?type=tcp&security=reality&sni=www.google.com&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=abcd#Reality",
        )
        assertFalse(Argo.isCloudflareFronted(reality))

        val plainTcp = ProfileUriParser.parse(
            "vless://33333333-3333-3333-3333-333333333333@198.51.100.3:80?type=tcp&security=none#Plain",
        )
        assertFalse(Argo.isCloudflareFronted(plainTcp))
    }

    @Test
    fun fragmentDecisionOnlyEnablesWhenLiveProbeProvesItWorks() {
        // Both fail (e.g., carrier blocks both or server down) -> OFF
        assertFalse(Argo.decideFragmentation(plainMs = null, fragmentMs = null).enableFragment)

        // Plain works, fragment blocked (11 Aban carrier behavior) -> OFF
        assertFalse(Argo.decideFragmentation(plainMs = 210L, fragmentMs = null).enableFragment)

        // Plain works and fragment is similar or slower -> OFF
        assertFalse(Argo.decideFragmentation(plainMs = 200L, fragmentMs = 195L).enableFragment)

        // Plain blocked, fragment succeeds -> ON
        assertTrue(Argo.decideFragmentation(plainMs = null, fragmentMs = 280L).enableFragment)

        // Fragment significantly faster (>15% improvement) -> ON
        assertTrue(Argo.decideFragmentation(plainMs = 500L, fragmentMs = 320L).enableFragment)
    }
}


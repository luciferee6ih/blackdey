package com.uacspoofer.mobile.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacktickLinkTest {

    @Test
    fun extractUrisStripsBackticksAndWrappingCharacters() {
        val vless = "vless://11111111-1111-1111-1111-111111111111@edge.example.com:443?type=ws&security=tls&sni=edge.example.com&path=%2Fws#EdgeNode"
        val trojan = "trojan://secretpass@trojan.example.com:443?type=grpc&security=tls&sni=trojan.example.com&serviceName=grpc#TrojanNode"

        val input = """
            Here is a single link: `$vless`,
            And a fenced block:
            ```txt
            $trojan
            ```
            And inline triple backticks: ```$vless```
            And wrapped in parens: (`$trojan`)
        """.trimIndent()

        val extracted = ProfileUriParser.extractUris(input)
        assertEquals(listOf(vless, trojan), extracted)
    }

    @Test
    fun subscriptionParserParsesBacktickAndFencedLinks() {
        val vless = "vless://22222222-2222-2222-2222-222222222222@104.16.1.1:443?type=xhttp&security=tls&sni=cf.example.com&path=%2Fsplit#ArgoXhttp"
        val trojan = "trojan://pass123@t.example.com:443?type=ws&security=tls&sni=t.example.com&path=%2F#TrojanWs"
        val fenced = """
            ```
            `$vless`
            *$trojan*
            ```
        """.trimIndent()

        val result = SubscriptionConfigParser.parse(fenced)
        assertEquals(2, result.profiles.size)
        assertEquals(0, result.invalidCount)
        assertEquals("xhttp", result.profiles[0].network)
        assertEquals("cf.example.com", result.profiles[0].sni)
        assertEquals(ProxyProtocol.TROJAN, result.profiles[1].protocol)
    }

    @Test
    fun subscriptionParserParsesBacktickWrappedBase64Subscription() {
        val vless = "vless://33333333-3333-3333-3333-333333333333@sub.example.com:443?type=ws&security=tls&sni=sub.example.com&path=%2F#SubNode"
        val b64 = Base64Codec.encode(vless.toByteArray(Charsets.UTF_8))
        val wrapped = "```\n$b64\n```"

        val result = SubscriptionConfigParser.parse(wrapped)
        assertEquals(1, result.profiles.size)
        assertTrue(result.decodedPayloadCount >= 1)
        assertEquals("SubNode", result.profiles.first().name)
    }
}

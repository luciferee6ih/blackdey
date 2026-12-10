package com.uacspoofer.mobile.engine.pow.sni

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSniCandidatesTest {
    @Test
    fun defaultsStartWithChatGpt() {
        val list = SmartSniCandidates.candidates()
        assertTrue(list.isNotEmpty())
        assertEquals("chatgpt.com", list.first())
    }

    @Test
    fun parseCustomSnisMergesDedupesAndValidates() {
        val raw = """
            API.Example.org, chatgpt.com
            1.1.1.1
            not_a_domain
            localhost
            https://bad.example.com/path
            bad.example.com:443
            sub.valid-host.io
            api.example.org
        """.trimIndent()

        val parsed = SmartSniCandidates.parseCustomSnis(raw)
        assertEquals(listOf("api.example.org", "chatgpt.com", "sub.valid-host.io"), parsed)

        val merged = SmartSniCandidates.candidates(raw)
        assertEquals("api.example.org", merged.first())
        assertEquals(1, merged.count { it == "chatgpt.com" })
        assertEquals(1, merged.count { it == "api.example.org" })
        assertTrue("sub.valid-host.io" in merged)
        assertFalse("1.1.1.1" in merged)
        assertFalse("localhost" in merged)
    }

    @Test
    fun normalizeCustomSnisFiltersInvalidEntries() {
        assertEquals(
            "foo.example.com,bar.org",
            SmartSniCandidates.normalizeCustomSnis(" FOO.example.com , 192.168.1.1 , bar.org \n bad host "),
        )
        assertEquals("", SmartSniCandidates.normalizeCustomSnis("   "))
    }
}

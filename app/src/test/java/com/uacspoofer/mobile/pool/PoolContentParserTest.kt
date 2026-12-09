package com.uacspoofer.mobile.pool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PoolContentParserTest {

    @Test
    fun linksExtractsAndStripsPunctuationAndBackticks() {
        val text = """
            Here are some links:
            `vless://11111111-2222-3333-4433-555555555555@example.com:443?type=ws&amp;security=tls#Argo1`,
            "trojan://secret@198.51.100.1:443#Trojan1";
            Check (vmess://ewogICJ2IjogIjIiCn0=:443#vm1).
            Duplicate: `vless://11111111-2222-3333-4433-555555555555@example.com:443?type=ws&amp;security=tls#Argo1`
        """.trimIndent()

        val links = PoolContentParser.links(text, setOf("vless", "trojan", "vmess"))
        assertEquals(3, links.size)
        assertEquals("vless://11111111-2222-3333-4433-555555555555@example.com:443?type=ws&security=tls#Argo1", links[0])
        assertEquals("trojan://secret@198.51.100.1:443#Trojan1", links[1])
        assertEquals("vmess://ewogICJ2IjogIjIiCn0=:443#vm1", links[2])
    }

    @Test
    fun linksWithSchemeIncludingSuffix() {
        val text = "ss://Y2hhY2hhMjA6cGFzc3dvcmQ@1.2.3.4:8388#Server"
        val links = PoolContentParser.links(text, setOf("ss://"))
        assertEquals(1, links.size)
        assertEquals("ss://Y2hhY2hhMjA6cGFzc3dvcmQ@1.2.3.4:8388#Server", links[0])
    }

    @Test
    fun wireGuardConfigsExtractsCompleteBlocks() {
        val text = """
            Random intro text
            [Interface]
            PrivateKey = aaaaa=
            Address = 10.0.0.2/32
            [Peer]
            PublicKey = bbbbb=
            Endpoint = 1.2.3.4:51820

            Some commentary in between

            [Interface]
            PrivateKey = ccccc=
            Address = 10.0.0.3/32
            [Peer]
            PublicKey = ddddd=
            Endpoint = 5.6.7.8:51820
        """.trimIndent()

        val blocks = PoolContentParser.wireGuardConfigs(text)
        assertEquals(2, blocks.size)
        assertTrue(blocks[0].startsWith("[Interface]"))
        assertTrue(blocks[0].contains("[Peer]"))
        assertTrue(blocks[0].contains("1.2.3.4:51820"))
        assertTrue(blocks[1].startsWith("[Interface]"))
        assertTrue(blocks[1].contains("[Peer]"))
        assertTrue(blocks[1].contains("5.6.7.8:51820"))
    }

    @Test
    fun wireGuardConfigsIgnoresIncompleteBlocks() {
        val text = """
            [Interface]
            PrivateKey = aaaaa=
            Address = 10.0.0.2/32
            No peer here
        """.trimIndent()

        val blocks = PoolContentParser.wireGuardConfigs(text)
        assertTrue(blocks.isEmpty())
    }
}

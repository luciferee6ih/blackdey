package com.uacspoofer.mobile.engine.npv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NpvImportTest {
    @Test fun linksGoToTheEngineThatRunsThem() {
        val text = """
            vless://id@203.0.113.10:443?security=tls#a
            trojan://pw@203.0.113.11:443#b, ss://YWVzLTI1Ni1nY206cHc@203.0.113.12:8388#c
            hy2://pw@203.0.113.13:443#d tuic://u:p@203.0.113.14:443#e
            socks://203.0.113.15:1080 https://example.com/post
            vless://id@203.0.113.10:443?security=tls#a
        """.trimIndent()
        val s = NpvImport.split(text)
        assertEquals(2, s.xray.size)
        assertEquals(1, s.shadowsocks.size)
        assertEquals(2, s.quic.size)
        assertEquals(1, s.unsupported)
        assertTrue(s.shadowsocks.single().endsWith("#c"))
    }

    @Test fun lockedFilesAreRecognised() {
        assertTrue(NpvImport.isLocked("server.npvt", ByteArray(0)))
        assertTrue(NpvImport.isLocked("x.NPVS", ByteArray(0)))
        assertTrue(NpvImport.isLocked(null, "NPVT1....".toByteArray()))
        assertFalse(NpvImport.isLocked("configs.txt", "vless://x".toByteArray()))
    }

    @Test fun lockedResultSaysSo() {
        val m = NpvImport.message(NpvImport.Result(locked = true))
        assertTrue(m.contains("NPV Tunnel"))
    }
}

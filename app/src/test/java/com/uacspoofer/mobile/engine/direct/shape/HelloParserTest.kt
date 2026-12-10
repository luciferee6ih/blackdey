package com.uacspoofer.mobile.engine.direct.shape

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelloParserTest {
    @Test
    fun parsesValidClientHelloWithSni() {
        val raw = buildSampleClientHello("api.example.com")
        val parsed = HelloParser.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals(raw.size, parsed.totalLength)
        assertEquals("api.example.com", parsed.sniHost)
        assertEquals("api.example.com".length, parsed.sniLength)
        assertNotNull(parsed.sniStart)
        val extracted = String(raw, parsed.sniStart!!, parsed.sniLength, Charsets.US_ASCII)
        assertEquals("api.example.com", extracted)
        assertFalse(parsed.hasPaddingExtension)
    }

    @Test
    fun parsesValidClientHelloWithoutSni() {
        val raw = buildSampleClientHello(sniHost = null)
        val parsed = HelloParser.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertNull(parsed.sniHost)
        assertNull(parsed.sniStart)
        assertEquals(0, parsed.sniLength)
    }

    @Test
    fun rejectsMalformedOrTruncatedInputsWithoutThrowing() {
        assertNull(HelloParser.parse(ByteArray(0)))
        assertNull(HelloParser.parse(ByteArray(10)))
        assertNull(HelloParser.parse("GET / HTTP/1.1\r\n\r\n".toByteArray()))

        val valid = buildSampleClientHello("example.org")
        assertNull(HelloParser.parse(valid.copyOf(valid.size - 1)))

        val serverHello = valid.copyOf()
        serverHello[5] = 0x02
        assertNull(HelloParser.parse(serverHello))

        val badLen = valid.copyOf()
        badLen[3] = 0x7F
        badLen[4] = 0xFF.toByte()
        assertNull(HelloParser.parse(badLen))

        val badSid = valid.copyOf()
        badSid[43] = 0x7F
        assertNull(HelloParser.parse(badSid))

        assertTrue(HelloParser.parse(valid) != null)
    }

    companion object {
        fun buildSampleClientHello(sniHost: String?): ByteArray {
            val body = ByteArrayOutputStream()
            // Legacy version TLS 1.2
            body.write(0x03)
            body.write(0x03)
            // 32 random bytes
            for (i in 0 until 32) body.write((i + 1) and 0xFF)
            // Session ID len = 0
            body.write(0x00)
            // Cipher suites: 2 suites (4 bytes)
            body.write(0x00); body.write(0x04)
            body.write(0x13); body.write(0x01)
            body.write(0x13); body.write(0x02)
            // Compression methods: 1 method (null)
            body.write(0x01); body.write(0x00)

            val exts = ByteArrayOutputStream()
            if (sniHost != null) {
                val hostBytes = sniHost.toByteArray(Charsets.US_ASCII)
                val listLen = 3 + hostBytes.size
                val extLen = 2 + listLen
                exts.write(0x00); exts.write(0x00) // SNI extension type
                exts.write((extLen shr 8) and 0xFF); exts.write(extLen and 0xFF)
                exts.write((listLen shr 8) and 0xFF); exts.write(listLen and 0xFF)
                exts.write(0x00) // host_name
                exts.write((hostBytes.size shr 8) and 0xFF); exts.write(hostBytes.size and 0xFF)
                exts.write(hostBytes)
            }
            // Supported versions extension (0x002b)
            exts.write(0x00); exts.write(0x2b)
            exts.write(0x00); exts.write(0x03)
            exts.write(0x02); exts.write(0x03); exts.write(0x04)

            val extBytes = exts.toByteArray()
            body.write((extBytes.size shr 8) and 0xFF)
            body.write(extBytes.size and 0xFF)
            body.write(extBytes)

            val bodyBytes = body.toByteArray()
            val hsLen = bodyBytes.size
            val recLen = 4 + hsLen

            val out = ByteArrayOutputStream()
            out.write(0x16)
            out.write(0x03); out.write(0x01)
            out.write((recLen shr 8) and 0xFF); out.write(recLen and 0xFF)
            out.write(0x01)
            out.write((hsLen shr 16) and 0xFF)
            out.write((hsLen shr 8) and 0xFF)
            out.write(hsLen and 0xFF)
            out.write(bodyBytes)
            return out.toByteArray()
        }
    }
}

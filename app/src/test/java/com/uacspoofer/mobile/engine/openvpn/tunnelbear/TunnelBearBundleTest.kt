package com.uacspoofer.mobile.engine.openvpn.tunnelbear

import com.uacspoofer.mobile.engine.openvpn.OpenVpnProfileParser
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelBearBundleTest {

    private val sampleCaPem = """
        -----BEGIN CERTIFICATE-----
        MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAtestCertificateBody
        -----END CERTIFICATE-----
    """.trimIndent()

    @Test
    fun convertsZipEntryWithInlinedCaNoExternalPathAndPlainAuthUserPass() {
        val sampleOvpn = """
            client
            dev tun
            proto udp
            remote ca.tunnelbear.com 443
            resolv-retry infinite
            nobind
            persist-key
            persist-tun
            ca CACertificate.crt
            auth-user-pass /etc/openvpn/credentials.txt
            cipher AES-256-CBC
            auth SHA256
            comp-lzo
        """.trimIndent()

        val zipBytes = buildZip(
            "openvpn/CACertificate.crt" to sampleCaPem,
            "openvpn/TunnelBear Canada.ovpn" to sampleOvpn,
            "__MACOSX/openvpn/._TunnelBear Canada.ovpn" to "junk",
        )

        val converted = TunnelBearBundle.convert(zipBytes)
        assertEquals(1, converted.size)

        val entry = converted.first()
        assertEquals("TunnelBear Canada", entry.displayName)
        assertTrue(entry.ovpnText.contains("<ca>\n$sampleCaPem\n</ca>"))
        assertFalse(entry.ovpnText.contains("CACertificate.crt"))
        assertFalse(entry.ovpnText.contains("credentials.txt"))
        assertTrue(entry.ovpnText.lines().any { it.trim() == "auth-user-pass" })

        val profile = entry.profile
        assertEquals("TunnelBear Canada", profile.name)
        assertEquals("ca.tunnelbear.com", profile.remoteHost)
        assertEquals(443, profile.port)
        assertEquals("udp", profile.proto)
        assertEquals("AES-256-CBC", profile.cipher)
        assertEquals("SHA256", profile.auth)
        assertEquals("lzo-no", profile.compress)
        assertTrue(profile.ca.contains("BEGIN CERTIFICATE"))
        assertEquals("", profile.username)
        assertEquals("", profile.password)

        // Parsing the converted text directly with OpenVpnProfileParser works when pending auth is allowed.
        val reparsed = OpenVpnProfileParser.parse(entry.ovpnText, entry.displayName, allowPendingAuth = true)
        assertEquals(profile.id, reparsed.id)
    }

    @Test
    fun parseAttachesSuppliedUserCredentialsOnlyWhenProvided() {
        val sampleOvpn = """
            client
            remote us.tunnelbear.com 443 udp
            ca "certs/CACertificate.crt"
            auth-user-pass auth.txt
            cipher AES-256-GCM
            auth SHA256
        """.trimIndent()

        val zipBytes = buildZip(
            "certs/CACertificate.crt" to sampleCaPem,
            "TunnelBear_United_States.ovpn" to sampleOvpn,
        )

        val profiles = TunnelBearBundle.parse(zipBytes, username = "user@example.com", password = "user-pass")
        assertEquals(1, profiles.size)
        val p = profiles.first()
        assertEquals("TunnelBear United States", p.name)
        assertEquals("user@example.com", p.username)
        assertEquals("user-pass", p.password)
    }

    @Test
    fun inlineConfigSupportsCertKeyTlsAuthAndTlsCrypt() {
        val ovpn = """
            client
            remote de.tunnelbear.com 443
            ca ca.crt
            cert client.crt
            key client.key
            tls-auth ta.key 1
            tls-crypt tc.key
            auth-user-pass secret.txt
        """.trimIndent()

        val inlined = TunnelBearBundle.inlineConfig(
            rawOvpn = ovpn,
            entryPath = "de.ovpn",
            filesByRelativePath = mapOf(
                "ca.crt" to sampleCaPem,
                "client.crt" to "-----BEGIN CERTIFICATE-----\nCERT\n-----END CERTIFICATE-----",
                "client.key" to "-----BEGIN PRIVATE KEY-----\nKEY\n-----END PRIVATE KEY-----",
                "ta.key" to "-----BEGIN OpenVPN Static key V1-----\nTA\n-----END OpenVPN Static key V1-----",
                "tc.key" to "-----BEGIN OpenVPN Static key V1-----\nTC\n-----END OpenVPN Static key V1-----",
            ),
        )

        assertFalse(inlined.contains("ca.crt"))
        assertFalse(inlined.contains("client.crt"))
        assertFalse(inlined.contains("client.key"))
        assertFalse(inlined.contains("ta.key"))
        assertFalse(inlined.contains("tc.key"))
        assertFalse(inlined.contains("secret.txt"))
        assertTrue(inlined.contains("<ca>"))
        assertTrue(inlined.contains("<cert>"))
        assertTrue(inlined.contains("<key>"))
        assertTrue(inlined.contains("<tls-auth>"))
        assertTrue(inlined.contains("<tls-crypt>"))
        assertTrue(inlined.contains("key-direction 1"))
        assertTrue(inlined.lines().any { it.trim() == "auth-user-pass" })
    }

    private fun buildZip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

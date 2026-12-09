package com.uacspoofer.mobile.vpn

import com.uacspoofer.mobile.profiles.ProfileUriParser
import com.uacspoofer.mobile.profiles.ProxyProtocol
import com.uacspoofer.mobile.settings.LanShareMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpLinkTest {
    @Test
    fun buildsLinkOnlyForListeningSocks5LanIpv4() {
        val valid = LanShareEndpoint(
            listening = true,
            address = "192.168.43.1",
            port = LanSharePolicy.PORT,
            mode = LanShareMode.SOCKS5,
        )
        assertEquals("socks://192.168.43.1:18080#Blackdey%20Jump", JumpLink.forEndpoint(valid))

        val lan10 = valid.copy(address = "10.0.0.5")
        assertEquals("socks://10.0.0.5:18080#Blackdey%20Jump", JumpLink.forEndpoint(lan10))

        val lan172 = valid.copy(address = "172.16.10.2")
        assertEquals("socks://172.16.10.2:18080#Blackdey%20Jump", JumpLink.forEndpoint(lan172))
    }

    @Test
    fun returnsNullWhenNotListeningOrInvalidAddressOrMode() {
        val base = LanShareEndpoint(
            listening = true,
            address = "192.168.43.1",
            port = LanSharePolicy.PORT,
            mode = LanShareMode.SOCKS5,
        )
        assertNull(JumpLink.forEndpoint(base.copy(listening = false)))
        assertNull(JumpLink.forEndpoint(base.copy(address = null)))
        assertNull(JumpLink.forEndpoint(base.copy(address = "")))
        assertNull(JumpLink.forEndpoint(base.copy(address = "127.0.0.1")))
        assertNull(JumpLink.forEndpoint(base.copy(address = "0.0.0.0")))
        assertNull(JumpLink.forEndpoint(base.copy(address = "8.8.8.8")))
        assertNull(JumpLink.forEndpoint(base.copy(address = "100.64.0.1")))
        assertNull(JumpLink.forEndpoint(base.copy(address = "198.18.0.1")))
        assertNull(JumpLink.forEndpoint(base.copy(port = 0)))
        assertNull(JumpLink.forEndpoint(base.copy(port = 65536)))

        LanShareMode.values().firstOrNull { it != LanShareMode.SOCKS5 }?.let { otherMode ->
            assertNull(JumpLink.forEndpoint(base.copy(mode = otherMode)))
        }
    }

    @Test
    fun recognizesJumpLinksAndRejectsOthers() {
        val link = JumpLink.forEndpoint(
            LanShareEndpoint(
                listening = true,
                address = "192.168.43.1",
                port = LanSharePolicy.PORT,
                mode = LanShareMode.SOCKS5,
            ),
        )!!
        assertTrue(JumpLink.isJumpLink(link))
        assertTrue(JumpLink.isJumpLink("socks5://10.0.0.2:18080#Blackdey%20Jump"))

        assertFalse(JumpLink.isJumpLink(""))
        assertFalse(JumpLink.isJumpLink("not a link"))
        assertFalse(JumpLink.isJumpLink("vless://4e4f1f70-5e56-4a76-bb9d-db087f4690c4@192.168.43.1:443#Blackdey%20Jump"))
        assertFalse(JumpLink.isJumpLink("socks://8.8.8.8:18080#Blackdey%20Jump"))
        assertFalse(JumpLink.isJumpLink("socks://127.0.0.1:18080#Blackdey%20Jump"))
        assertFalse(JumpLink.isJumpLink("socks://192.168.43.1:0#Blackdey%20Jump"))
        assertFalse(JumpLink.isJumpLink("socks://192.168.43.1:18080#Other"))
    }

    @Test
    fun jumpLinkRoundTripsThroughProfileUriParser() {
        val link = JumpLink.forEndpoint(
            LanShareEndpoint(
                listening = true,
                address = "192.168.43.1",
                port = LanSharePolicy.PORT,
                mode = LanShareMode.SOCKS5,
            ),
        )!!
        val profile = ProfileUriParser.parse(link)
        assertEquals(ProxyProtocol.SOCKS, profile.protocol)
        assertEquals("Blackdey Jump", profile.name)
        assertEquals("192.168.43.1", profile.serverHost)
        assertEquals(LanSharePolicy.PORT, profile.serverPort)
        assertEquals("", profile.credential)
        assertEquals("tcp", profile.network)
        assertEquals("none", profile.security)
    }
}

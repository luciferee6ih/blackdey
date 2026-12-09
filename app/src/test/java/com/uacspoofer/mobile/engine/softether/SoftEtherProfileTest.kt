package com.uacspoofer.mobile.engine.softether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SoftEtherProfileTest {
    @Test
    fun parsesAndRoundTripsTcpLink() {
        val link = "softether://vpn:vpn@203.0.113.10:443/VPNGATE?transport=tcp#Tokyo-01"
        val profile = SoftEtherProfile.fromLink(link)

        assertEquals("203.0.113.10", profile.host)
        assertEquals(443, profile.port)
        assertEquals("VPNGATE", profile.hub)
        assertEquals("vpn", profile.username)
        assertEquals("vpn", profile.password)
        assertEquals(SoftEtherTransport.TCP, profile.transport)
        assertEquals("Tokyo-01", profile.label)
        assertEquals(link, profile.toLink())
    }

    @Test
    fun parsesRudpLinkWithEmptyPasswordAndDefaultsPort() {
        val profile = SoftEtherProfile.fromLink("softether://alice@vpn.example.com/MYHUB?transport=rudp#Office")

        assertEquals("vpn.example.com", profile.host)
        assertEquals(443, profile.port)
        assertEquals("MYHUB", profile.hub)
        assertEquals("alice", profile.username)
        assertEquals("", profile.password)
        assertEquals(SoftEtherTransport.RUDP, profile.transport)
        assertEquals("Office", profile.label)
        assertEquals(profile, SoftEtherProfile.fromLink(profile.toLink()))
    }

    @Test
    fun parsesLinkWithoutCredentialsOrLabel() {
        val profile = SoftEtherProfile.fromLink("softether://198.51.100.2:5555/DEFAULT")

        assertEquals("198.51.100.2", profile.host)
        assertEquals(5555, profile.port)
        assertEquals("DEFAULT", profile.hub)
        assertEquals("", profile.username)
        assertEquals("", profile.password)
        assertEquals(SoftEtherTransport.TCP, profile.transport)
        assertEquals("", profile.label)
        assertEquals("softether://198.51.100.2:5555/DEFAULT?transport=tcp", profile.toLink())
    }

    @Test
    fun roundTripsIpv6AndSpecialCharacters() {
        val original = SoftEtherProfile(
            host = "2001:db8::42",
            port = 8443,
            hub = "CORP/HUB",
            username = "user+name@corp",
            password = "p@ss:w#rd%1+2",
            transport = SoftEtherTransport.RUDP,
            label = "Edge #1 (JP)",
        )

        val encoded = original.toLink()
        val decoded = SoftEtherProfile.fromLink(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun toStringNeverIncludesPassword() {
        val secret = "SuperSecretPass987!"
        val profile = SoftEtherProfile(
            host = "203.0.113.5",
            port = 443,
            hub = "VPNGATE",
            username = "alice",
            password = secret,
            label = "Relay",
        )

        assertFalse(profile.toString().contains(secret))
    }

    @Test
    fun rejectsInvalidLinks() {
        assertThrows(IllegalArgumentException::class.java) {
            SoftEtherProfile.fromLink("https://203.0.113.10:443/VPNGATE")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftEtherProfile.fromLink("softether:///VPNGATE")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftEtherProfile.fromLink("softether://203.0.113.10:70000/VPNGATE")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SoftEtherProfile.fromLink("softether://203.0.113.10:443/VPNGATE?transport=quic")
        }
        assertNull(SoftEtherProfile.parseLinkOrNull("not a uri at all"))
    }
}

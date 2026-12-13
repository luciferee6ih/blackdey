package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherLinkTest {

    @Test fun parsesAllFields() {
        val link = AetherLink.parse("aether://gw.example.net:2408?protocol=masque&scan=balanced&ip=v4&transport=h3#My%20Config")
        assertEquals("gw.example.net", link.host)
        assertEquals(2408, link.port)
        assertEquals("masque", link.protocol)
        assertEquals("balanced", link.scan)
        assertEquals("v4", link.ip)
        assertEquals("h3", link.transport)
        assertEquals("My Config", link.name)
    }

    @Test fun mapsOntoWarpMasqueSettings() {
        val link = AetherLink.parse("aether://1.2.3.4:443?protocol=masque&scan=balanced&ip=v4&transport=h3#x")
        val s = link.applyTo(PowEngineSettings.DEFAULT)
        assertEquals("masque", s.outerTransport)
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H3, s.linkRecipe)
        assertEquals("v4", s.masqueIpVersion)
        assertEquals(PowCoreConfig.SCAN_BALANCED, s.scanMode)
    }

    @Test fun h2TransportMapsToMasqueH2() {
        val link = AetherLink.parse("aether://h:443?protocol=masque&transport=h2&ip=both#x")
        val s = link.applyTo(PowEngineSettings.DEFAULT)
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, s.linkRecipe)
        assertEquals("both", s.masqueIpVersion)
    }

    @Test fun defaultsPortAndNameWhenOmitted() {
        val link = AetherLink.parse("aether://host.example?protocol=masque")
        assertEquals(443, link.port)
        assertTrue(link.name.contains("host.example"))
    }

    @Test fun detectsScheme() {
        assertTrue(AetherLink.isAetherLink("aether://x:1?protocol=masque"))
        assertTrue(AetherLink.isAetherLink("  AETHER://x:1  "))
        assertTrue(!AetherLink.isAetherLink("vless://x"))
    }

    @Test fun rejectsMalformed() {
        assertThrows(IllegalArgumentException::class.java) { AetherLink.parse("aether://") }
        assertThrows(IllegalArgumentException::class.java) { AetherLink.parse("vless://nope") }
    }
}

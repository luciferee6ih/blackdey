package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowGatewayMemoryTest {
    private val now = 1_800_000_000_000L

    @Test
    fun roundTripsThroughJson() {
        val pick = PowGatewayMemory.afterSuccess("162.159.199.2:8443", "H3", now)!!
        assertEquals("h3", pick.transport)
        assertEquals(pick, PowGatewayMemory.decode(PowGatewayMemory.encode(pick)))
    }

    @Test
    fun rejectsJunk() {
        assertNull(PowGatewayMemory.decode(null))
        assertNull(PowGatewayMemory.decode("not json"))
        assertNull(PowGatewayMemory.decode("""{"peer":"162.159.199.2"}"""))
        assertNull(PowGatewayMemory.afterSuccess("nope", "h3", now))
        assertTrue(PowGatewayMemory.isPeer("[2606:4700::1]:443"))
    }

    @Test
    fun outlivesTheTwelveMinuteFileCacheButNotAWeek() {
        val pick = PowGatewayPick("162.159.199.2:8443", "h3", now, 0)
        assertEquals(pick, PowGatewayMemory.usable(pick, "h3", now + 13 * 60_000L))
        assertEquals(pick, PowGatewayMemory.usable(pick, "h3", now + 6L * 24 * 3600_000L))
        assertNull(PowGatewayMemory.usable(pick, "h3", now + 8L * 24 * 3600_000L))
    }

    @Test
    fun transportMustMatch() {
        val pick = PowGatewayPick("162.159.199.2:8443", "h3", now, 0)
        assertNull(PowGatewayMemory.usable(pick, "h2", now))
        assertEquals(pick, PowGatewayMemory.usable(pick.copy(transport = ""), "h2", now)?.copy(transport = "h3"))
    }

    @Test
    fun droppedAfterTwoMissesInARow() {
        val pick = PowGatewayPick("162.159.199.2:8443", "h3", now, 0)
        val once = PowGatewayMemory.afterFailure(pick)
        assertEquals(1, once?.fails)
        assertEquals(once, PowGatewayMemory.usable(once, "h3", now))
        assertNull(PowGatewayMemory.afterFailure(once))
        assertNull(PowGatewayMemory.usable(pick.copy(fails = 2), "h3", now))
    }

    @Test
    fun onlyPlainMasqueHonoursAForcedPeer() {
        assertTrue(PowGatewayMemory.eligible(listOf("masque", "gool"), "h3", "auto"))
        assertTrue(PowGatewayMemory.eligible(listOf("masque"), "h2", PowCoreConfig.RECIPE_MASQUE_H2))
        assertFalse(PowGatewayMemory.eligible(listOf("gool", "wireguard"), "h3", "auto"))
        assertFalse(PowGatewayMemory.eligible(listOf("masque"), PowCoreConfig.NATIVE_H3_OVER_H2, "auto"))
        assertFalse(PowGatewayMemory.eligible(listOf("masque"), "h3", PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL))
        assertFalse(PowGatewayMemory.eligible(listOf("masque"), "h2", PowCoreConfig.RECIPE_MASQUE_H2_SAVED))
    }
}

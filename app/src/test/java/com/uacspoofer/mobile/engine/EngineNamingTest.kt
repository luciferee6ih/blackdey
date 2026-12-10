package com.uacspoofer.mobile.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One real name per engine, and settings saved under an old id keep working. */
class EngineNamingTest {
    @Test
    fun engineThreeAndFourCarryTheirRealNames() {
        assertEquals("warp_uac", EngineMode.UAC_POW.id)
        assertEquals("WARP UAC", EngineMode.UAC_POW.label)
        assertEquals("WARP UAC", EngineMode.UAC_POW.logTag)
        assertEquals("Engine 3 - WARP UAC", EngineMode.UAC_POW.numberedLabel)
        assertEquals("direct_uac", EngineMode.UAC_DIRECT.id)
        assertEquals("DIRECT UAC", EngineMode.UAC_DIRECT.label)
        assertEquals("Engine 4 - DIRECT UAC", EngineMode.UAC_DIRECT.numberedLabel)
    }

    @Test
    fun oldIdsStillSelectTheSameEngine() {
        assertEquals(EngineMode.UAC_POW, EngineMode.fromStored("uac_pow"))
        assertEquals(EngineMode.UAC_POW, EngineMode.fromStored("UAC_POW"))
        assertEquals(EngineMode.UAC_POW, EngineMode.fromStored("warp_uac"))
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.fromStored("uac_direct"))
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.fromStored("act_hitch"))
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.fromStored(" direct_uac "))
        assertEquals(EngineMode.UAC_POW, EngineMode.byId("uac_pow"))
        assertEquals(EngineMode.CLOUDFLARE, EngineMode.byId("cloudflare"))
        assertNull(EngineMode.byId("no_such_engine"))
        assertNull(EngineMode.byId(""))
        assertNull(EngineMode.byId(null))
    }

    @Test
    fun legacyIdsAreFlaggedForRewrite() {
        assertTrue(EngineMode.isLegacyId("uac_pow"))
        assertTrue(EngineMode.isLegacyId("uac_direct"))
        assertTrue(EngineMode.isLegacyId("act_hitch"))
        assertFalse(EngineMode.isLegacyId("warp_uac"))
        assertFalse(EngineMode.isLegacyId("WARP_UAC"))
        assertFalse(EngineMode.isLegacyId("xray_cf"))
        assertFalse(EngineMode.isLegacyId("nonsense"))
        assertFalse(EngineMode.isLegacyId(null))
    }

    @Test
    fun idsLabelsAndNumbersAreUnique() {
        val all = EngineMode.entries
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.label }.toSet().size)
        assertEquals(all.size, all.map { it.number }.toSet().size)
        val legacy = all.flatMap { it.legacyIds }
        assertEquals(legacy.size, legacy.toSet().size)
        // A legacy id never shadows a live id.
        assertTrue(legacy.none { old -> all.any { it.id.equals(old, ignoreCase = true) } })
        // Numbers run 1..n with no gap, so «Engine N» in the exported log matches the rail.
        assertEquals((1..all.size).toList(), all.map { it.number }.sorted())
    }
}

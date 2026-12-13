package com.uacspoofer.mobile.logging

import org.junit.Assert.assertEquals
import org.junit.Test

class BrandTextTest {
    @Test
    fun engineThreeOldWordsShowItsRealName() {
        assertEquals("WARP UAC ready", BrandText.apply("PoW ready"))
        assertEquals("WARP UAC", BrandText.apply("POW"))
        assertEquals("WARP UAC on", BrandText.apply("UAC PoW on"))
        assertEquals("DIRECT UAC on", BrandText.apply("UAC Direct on"))
    }

    @Test
    fun theTwoEngineLabelsAreNotRewritten() {
        assertEquals("WARP UAC", BrandText.apply("WARP UAC"))
        assertEquals("[DIRECT UAC] up", BrandText.apply("[DIRECT UAC] up"))
        assertEquals("Blackdey", BrandText.apply("UAC"))
    }

    @Test
    fun oldAppNameShowsAsBlackdey() {
        assertEquals("Blackdey ready", BrandText.apply("Simorgh ready"))
        assertEquals("Blackdey وصل شد", BrandText.apply("سیمرغ وصل شد"))
        // Identifiers are left alone.
        assertEquals("SimorghShell", BrandText.apply("SimorghShell"))
        assertEquals("com.uacspoofer.mobile.simorgh", BrandText.apply("com.uacspoofer.mobile.simorgh"))
    }
}

package com.uacspoofer.mobile.engine.urnetwork

import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.addon.EngineAddons
import com.uacspoofer.mobile.engine.chain.ChainOuter
import com.uacspoofer.mobile.engine.chain.ChainSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrnetworkSettingsTest {
    @Test fun signInNeedsAccountOrCode() {
        assertNotNull(UrnetworkSettings.problem("", "", "", ""))
        assertNotNull(UrnetworkSettings.problem("a@b.c", "", "", ""))
        assertNull(UrnetworkSettings.problem("a@b.c", "pw", "", ""))
        assertNull(UrnetworkSettings.problem("", "", "CODE", ""))
        assertNull(UrnetworkSettings.problem("", "", "", "jwt"))
    }

    @Test fun secretsGoInEnvAndDirectSetsTheProxy() {
        val args = UrnetworkSettings.args(41000, "Germany")
        assertEquals(listOf("--addr=127.0.0.1:41000", "--country=Germany"), args)
        assertFalse(args.any { "pw" in it })
        val alone = UrnetworkSettings.env("a@b.c", "pw", "", "", 0)
        assertEquals("pw", alone["PASSWORD"])
        assertFalse("HTTPS_PROXY" in alone)
        val over = UrnetworkSettings.env("", "", "CODE", "", 1080)
        assertEquals("CODE", over["AUTH_CODE"])
        assertEquals("socks5://127.0.0.1:1080", over["HTTPS_PROXY"])
    }

    @Test fun enginesAreWiredAsAddOnAndChain() {
        assertEquals(ChainOuter.NONE, ChainSpecs.of(EngineMode.URNETWORK)?.outer)
        assertEquals(ChainOuter.DIRECT, ChainSpecs.of(EngineMode.DIRECT_URNETWORK)?.outer)
        assertTrue(EngineMode.DIRECT_URNETWORK.isChain && EngineMode.URNETWORK.isSingleCore)
        assertEquals("liburnetwork.so", EngineAddons.forMode(EngineMode.DIRECT_URNETWORK).single().lib)
    }
}

package com.uacspoofer.mobile.simorgh

import com.uacspoofer.mobile.settings.BatteryPreset
import com.uacspoofer.mobile.settings.BatterySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPolicyTest {
    @Test
    fun storedModeWinsOverTheSwitches() {
        // Turning off animations alone used to switch the whole app to Ultra (no tunnel checks).
        val animationsOff = BatterySettings(staticHomeEffects = true, powerMode = PowerMode.BALANCED.id)
        assertEquals(PowerMode.BALANCED, PowerMode.of(animationsOff))
        assertEquals(PowerMode.SAVER, PowerMode.of(BatterySettings(powerMode = "saver")))
    }

    @Test
    fun olderSettingsStillReadTheirMode() {
        assertEquals(PowerMode.ULTRA, PowerMode.of(BatterySettings(staticHomeEffects = true)))
        assertEquals(PowerMode.SAVER, PowerMode.of(BatterySettings(slowNotification = true)))
        assertEquals(PowerMode.BALANCED, PowerMode.of(BatterySettings()))
    }

    @Test
    fun presetKeepsThePickedModeAndTunnelOnlySwitch() {
        val current = BatterySettings(tunnelOnlyWhenClosed = false, powerMode = "ultra")
        val next = BatteryPreset.SAVER.forEngine(current, direct = true)
        assertFalse(next.tunnelOnlyWhenClosed)
        assertEquals("ultra", next.powerMode)
    }

    @Test
    fun modesReallyDiffer() {
        assertEquals(60_000L, PowerPolicy.healthIntervalMs(PowerMode.BALANCED))
        assertEquals(180_000L, PowerPolicy.healthIntervalMs(PowerMode.SAVER))
        assertTrue(PowerPolicy.activeHealthProbes(PowerMode.SAVER))
        assertFalse(PowerPolicy.activeHealthProbes(PowerMode.ULTRA))
        assertTrue(PowerPolicy.networkWatchMs(PowerMode.BALANCED, screenOn = false) > PowerPolicy.networkWatchMs(PowerMode.BALANCED, screenOn = true))
        assertTrue(PowerPolicy.networkWatchMs(PowerMode.ULTRA, false) > PowerPolicy.networkWatchMs(PowerMode.SAVER, false))
        assertTrue(PowerPolicy.networkWatchMs(PowerMode.SAVER, false) > PowerPolicy.networkWatchMs(PowerMode.BALANCED, false))
        assertTrue(PowerPolicy.backgroundRefreshAllowed(PowerMode.SAVER))
        assertFalse(PowerPolicy.backgroundRefreshAllowed(PowerMode.ULTRA))
        assertFalse(PowerPolicy.qualityProbeAllowed(screenOn = false))
    }
}

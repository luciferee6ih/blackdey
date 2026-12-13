package com.uacspoofer.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePolicyTest {
    private fun inputs(
        screenOn: Boolean = true,
        appVisible: Boolean = false,
        tunnelOnly: Boolean = true,
        slowNotification: Boolean = false,
        slowStats: Boolean = false,
    ) = RuntimePolicy.Inputs(screenOn, appVisible, tunnelOnly, slowNotification, slowStats)

    @Test fun screenOffMeansNoUiWorkAndNoLiveNotification() {
        val off = inputs(screenOn = false, appVisible = true, tunnelOnly = false)
        assertFalse(RuntimePolicy.uiWorkWanted(off))
        assertNull(RuntimePolicy.notificationIntervalMs(off))
        assertEquals(RuntimePolicy.STATS_HIDDEN_MS, RuntimePolicy.statsIntervalMs(off))
        assertEquals(RuntimePolicy.STATS_HIDDEN_SLOW_MS, RuntimePolicy.statsIntervalMs(off.copy(slowBackgroundStats = true)))
    }

    @Test fun tunnelOnlyWhenClosedTrulyStopsUiWorkWhileTheAppIsClosed() {
        val closed = inputs(appVisible = false, tunnelOnly = true)
        assertFalse(RuntimePolicy.uiWorkWanted(closed))
        assertNull(RuntimePolicy.notificationIntervalMs(closed))
        assertEquals(RuntimePolicy.STATS_HIDDEN_MS, RuntimePolicy.statsIntervalMs(closed))
        // Same app, opened: live again.
        assertTrue(RuntimePolicy.uiWorkWanted(closed.copy(appVisible = true)))
        // Setting off: notification stays live with the app closed.
        assertTrue(RuntimePolicy.uiWorkWanted(closed.copy(tunnelOnlyWhenClosed = false)))
    }

    @Test fun notificationNeverRefreshesFasterThanTwoSeconds() {
        val live = inputs(appVisible = false, tunnelOnly = false)
        assertEquals(2_000L, RuntimePolicy.notificationIntervalMs(live))
        assertEquals(3_000L, RuntimePolicy.notificationIntervalMs(live.copy(slowNotification = true)))
        assertEquals(2_000L, RuntimePolicy.notificationIntervalMs(live.copy(appVisible = true)))
        for (screen in listOf(true, false)) for (vis in listOf(true, false)) for (t in listOf(true, false)) for (slow in listOf(true, false)) {
            val ms = RuntimePolicy.notificationIntervalMs(inputs(screen, vis, t, slow))
            assertTrue(ms == null || ms >= 2_000L)
        }
    }

    @Test fun closedAppStillRefreshesNotificationTotalsWhileTheScreenIsOn() {
        val closed = inputs(screenOn = true, appVisible = false, tunnelOnly = true)
        assertEquals(RuntimePolicy.STATS_HIDDEN_MS, RuntimePolicy.notificationTotalsIntervalMs(closed))
        assertNull(RuntimePolicy.notificationTotalsIntervalMs(closed.copy(screenOn = false)))
        assertNull(RuntimePolicy.notificationTotalsIntervalMs(closed.copy(appVisible = true)))
        assertNull(RuntimePolicy.notificationTotalsIntervalMs(closed.copy(tunnelOnlyWhenClosed = false)))
        // Totals refresh no faster than the counters are read with the app closed.
        assertEquals(RuntimePolicy.statsIntervalMs(closed), RuntimePolicy.notificationTotalsIntervalMs(closed))
    }

    @Test fun statsFollowWhoIsLooking() {
        assertEquals(1_000L, RuntimePolicy.statsIntervalMs(inputs(appVisible = true)))
        // App closed, notification live: sample no faster than the notification refreshes.
        assertEquals(2_000L, RuntimePolicy.statsIntervalMs(inputs(appVisible = false, tunnelOnly = false)))
        assertEquals(3_000L, RuntimePolicy.statsIntervalMs(inputs(appVisible = false, tunnelOnly = false, slowNotification = true)))
    }

    @Test fun widgetPingOnlyWithAWidgetScreenOnAppClosedAndNotTunnelOnly() {
        val base = inputs(screenOn = true, appVisible = false, tunnelOnly = false)
        assertTrue(RuntimePolicy.widgetPingWanted(true, base))
        assertFalse(RuntimePolicy.widgetPingWanted(false, base))
        assertFalse(RuntimePolicy.widgetPingWanted(true, base.copy(screenOn = false)))
        assertFalse(RuntimePolicy.widgetPingWanted(true, base.copy(appVisible = true)))
        assertFalse(RuntimePolicy.widgetPingWanted(true, base.copy(tunnelOnlyWhenClosed = true)))
    }

    @Test fun widgetMetersAreThrottledAndSkippedWithoutWidgets() {
        assertFalse(RuntimePolicy.widgetMetersDue(false, true, -1L))
        assertFalse(RuntimePolicy.widgetMetersDue(true, false, -1L))
        assertTrue(RuntimePolicy.widgetMetersDue(true, true, -1L))
        assertFalse(RuntimePolicy.widgetMetersDue(true, true, 500L))
        assertTrue(RuntimePolicy.widgetMetersDue(true, true, 2_000L))
    }

    @Test fun identicalNotificationTextIsNotPostedAgain() {
        assertTrue(RuntimePolicy.notificationChanged(null, "a"))
        assertFalse(RuntimePolicy.notificationChanged("a", "a"))
        assertTrue(RuntimePolicy.notificationChanged("a", "b"))
    }
}

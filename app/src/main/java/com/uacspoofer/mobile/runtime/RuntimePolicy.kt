package com.uacspoofer.mobile.runtime

/**
 * The one place that decides how often background UI work may run. Pure, so every rule is unit
 * tested. Tunnel health and network-change detection are NOT governed here: they keep the
 * connection alive and have their own (screen-aware) timers.
 *
 * Rules:
 *  - disconnected: callers do not start any of this at all;
 *  - screen off: no UI work (no live notification speed, no widget ping, slow counters);
 *  - app closed with «tunnel only when closed» (default on): same as screen off;
 *  - otherwise the live notification speed refreshes every 2 s (3 s in battery mode), never 1 s.
 */
object RuntimePolicy {
    data class Inputs(
        val screenOn: Boolean,
        val appVisible: Boolean,
        val tunnelOnlyWhenClosed: Boolean,
        val slowNotification: Boolean = false,
        val slowBackgroundStats: Boolean = false,
    )

    const val NOTIFICATION_MS = 2_000L
    const val NOTIFICATION_SLOW_MS = 3_000L
    const val STATS_VISIBLE_MS = 1_000L
    const val STATS_HIDDEN_MS = 15_000L
    const val STATS_HIDDEN_SLOW_MS = 30_000L
    const val WIDGET_PING_MS = 15_000L
    const val WIDGET_METERS_MIN_GAP_MS = 2_000L
    const val WIDGET_GLOW_FRAME_MS = 100L

    /** Someone can see live numbers: screen on and either the app is open or the user allows it closed. */
    fun uiWorkWanted(i: Inputs): Boolean = i.screenOn && (i.appVisible || !i.tunnelOnlyWhenClosed)

    /** How often the session counters are read. Cumulative, so a slow read loses nothing. */
    fun statsIntervalMs(i: Inputs): Long = when {
        !uiWorkWanted(i) -> if (i.slowBackgroundStats) STATS_HIDDEN_SLOW_MS else STATS_HIDDEN_MS
        // The open app shows a per-second speed.
        i.appVisible -> STATS_VISIBLE_MS
        // Only the notification / widget reads them: no point sampling faster than it refreshes.
        else -> notificationIntervalMs(i) ?: STATS_HIDDEN_MS
    }

    /** Null = do not post live speed at all now. */
    fun notificationIntervalMs(i: Inputs): Long? = when {
        !uiWorkWanted(i) -> null
        i.slowNotification -> NOTIFICATION_SLOW_MS
        else -> NOTIFICATION_MS
    }

    /**
     * App closed with «tunnel only» on but the screen on: no live speed, but the notification's
     * totals still move every [STATS_HIDDEN_MS] (they would otherwise freeze at the value they had
     * when the app was closed). Null when the live notification runs, or the screen is off.
     */
    fun notificationTotalsIntervalMs(i: Inputs): Long? = when {
        !i.screenOn || uiWorkWanted(i) -> null
        else -> STATS_HIDDEN_MS
    }

    /**
     * The widget's own tunnel ping: only with a widget on the home screen, screen on, and the app
     * closed (the open app pings already and shares the result), and never in «tunnel only».
     */
    fun widgetPingWanted(hasWidgets: Boolean, i: Inputs): Boolean =
        hasWidgets && i.screenOn && !i.appVisible && !i.tunnelOnlyWhenClosed

    /** Widget speed / ping text: only with a widget placed, screen on, at most every 2 s. */
    fun widgetMetersDue(hasWidgets: Boolean, screenOn: Boolean, sinceLastMs: Long): Boolean =
        hasWidgets && screenOn && (sinceLastMs < 0L || sinceLastMs >= WIDGET_METERS_MIN_GAP_MS)

    /** Notification text unchanged since the last post: skip the binder call and SystemUI redraw. */
    fun notificationChanged(previous: String?, next: String): Boolean = previous != next
}

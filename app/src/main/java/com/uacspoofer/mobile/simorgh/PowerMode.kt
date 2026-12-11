package com.uacspoofer.mobile.simorgh

import android.content.Context
import com.uacspoofer.mobile.settings.BatteryPreset
import com.uacspoofer.mobile.settings.BatterySettings
import com.uacspoofer.mobile.settings.BatterySettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The three battery modes. The mode is stored on its own ([BatterySettings.powerMode]); before
 * that it was guessed from the switches, so turning off animations alone silently switched the
 * whole app to «فوق‌کم‌مصرف» and stopped every tunnel check. The guess is kept only for settings
 * saved by an older build. What each mode really changes is [PowerPolicy].
 */
enum class PowerMode(val id: String, val titleFa: String, val subtitleFa: String) {
    BALANCED("balanced", "متعادل", "بررسی تونل هر دقیقه با صفحهٔ روشن، همهٔ انیمیشن‌ها"),
    SAVER("saver", "کم‌مصرف", "بررسی تونل هر ۳ دقیقه، آمار و اعلان کندتر، انیمیشن کم"),
    ULTRA("ultra", "فوق‌کم‌مصرف", "بدون بررسی دوره‌ای و انیمیشن؛ فقط با قطع موتور یا تغییر شبکه");

    companion object {
        fun fromId(raw: String?): PowerMode? = entries.firstOrNull { it.id == raw }

        internal fun of(settings: BatterySettings): PowerMode = fromId(settings.powerMode) ?: when {
            settings.staticHomeEffects -> ULTRA
            settings.slowNotification || settings.slowBackgroundStats -> SAVER
            else -> BALANCED
        }

        fun current(context: Context): PowerMode = of(BatterySettingsStore.get(context).snapshot())

        fun flow(context: Context): Flow<PowerMode> =
            BatterySettingsStore.get(context).settings.map { of(it) }.distinctUntilChanged()

        fun set(context: Context, mode: PowerMode) {
            val store = BatterySettingsStore.get(context)
            val preset = when (mode) {
                BALANCED -> BatteryPreset.BALANCED
                SAVER -> BatteryPreset.SAVER
                ULTRA -> BatteryPreset.MAX_SAVER
            }
            store.save(preset.forEngine(store.snapshot(), direct = true).copy(powerMode = mode.id))
        }
    }
}

/**
 * What each [PowerMode] changes while connected. Pure; every caller that runs on a timer asks
 * here instead of hard-coding its own interval.
 *
 * - Tunnel health probe (one small request through the tunnel): every 1 min / 3 min / never,
 *   screen on only in every mode. ULTRA still notices a dead engine process and a network change.
 * - Network watch (no traffic, reads Android's network state): 3 s / 5 s / 10 s with the screen
 *   on, 15 s / 30 s / 60 s with it off.
 * - Background list refreshes (built-in pools, free-config feeds, Firefox VPN data allowance,
 *   exit-IP re-check): on / on / off.
 * - Active quality probes of WARP / Psiphon: never with the screen off, in any mode (each probe
 *   wakes the phone's radio for several seconds).
 */
object PowerPolicy {
    fun healthIntervalMs(mode: PowerMode): Long = when (mode) {
        PowerMode.BALANCED -> 60_000L
        PowerMode.SAVER -> 180_000L
        PowerMode.ULTRA -> 300_000L
    }

    fun activeHealthProbes(mode: PowerMode): Boolean = mode != PowerMode.ULTRA

    fun networkWatchMs(mode: PowerMode, screenOn: Boolean): Long = when (mode) {
        PowerMode.BALANCED -> if (screenOn) 3_000L else 15_000L
        PowerMode.SAVER -> if (screenOn) 5_000L else 30_000L
        PowerMode.ULTRA -> if (screenOn) 10_000L else 60_000L
    }

    fun backgroundRefreshAllowed(mode: PowerMode): Boolean = mode != PowerMode.ULTRA

    fun qualityProbeAllowed(screenOn: Boolean): Boolean = screenOn
}

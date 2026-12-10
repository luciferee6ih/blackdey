package com.uacspoofer.mobile.engine.cloudflare

import android.content.Context

/**
 * «WARP از روی VLESS ورکر خودتان»: WARP's WireGuard runs on Xray with every packet carried by the
 * user's own VLESS outbound (their Cloudflare Worker, or any VLESS server), via Xray's dialerProxy.
 * It is the Cloudflare engine (engine 23) with connection type WARP and [CfEngineSettings.warpOverVless]
 * on; the VLESS side is the same worker setup as the Cloudflare engine's VLESS mode.
 *
 * Turning it on remembers the Cloudflare engine's own connection type and exit, and turning it off
 * (picking the Cloudflare row again) puts them back, so the two rows do not overwrite each other.
 */
object CfWarpOverVless {
    private const val PREFS = "cf_warp_over_vless_v1"
    private const val KEY_PREV_TYPE = "prev_type"
    private const val KEY_PREV_EXIT = "prev_exit"

    fun isOn(settings: CfEngineSettings): Boolean =
        settings.connectionType == CfConnectionType.WARP && settings.warpOverVless

    /** Switches the Cloudflare engine to WARP over VLESS (self exit). */
    fun enable(context: Context) {
        val s = CfEngineSettings.load(context)
        if (isOn(s) && s.exitMode == CfExitMode.SELF) return
        if (!s.warpOverVless) {
            prefs(context).edit()
                .putString(KEY_PREV_TYPE, s.connectionType.id)
                .putString(KEY_PREV_EXIT, s.exitMode.id)
                .apply()
        }
        CfEngineSettings.save(
            context,
            s.copy(connectionType = CfConnectionType.WARP, warpOverVless = true, exitMode = CfExitMode.SELF),
        )
    }

    /** Back to the Cloudflare engine's own setup, as it was before [enable]. */
    fun disable(context: Context) {
        val s = CfEngineSettings.load(context)
        if (!s.warpOverVless) return
        val p = prefs(context)
        val type = p.getString(KEY_PREV_TYPE, null)?.let { CfConnectionType.fromId(it) } ?: s.connectionType
        val exit = p.getString(KEY_PREV_EXIT, null)?.let { CfExitMode.fromId(it) } ?: s.exitMode
        CfEngineSettings.save(context, s.copy(connectionType = type, exitMode = exit, warpOverVless = false))
        p.edit().clear().apply()
    }

    /** What is still missing before WARP over VLESS can connect, in Persian; null when ready. */
    fun problem(settings: CfEngineSettings): String? = when {
        settings.workerHost.isBlank() -> "لینک VLESS ورکر خودتان را بچسبانید (یا در صفحهٔ Cloudflare ورکر بسازید)"
        !CfEngineSettings.isValidUuid(settings.uuid) -> "UUID لینک VLESS معتبر نیست"
        settings.warpAccount == null -> "حساب رایگان WARP هنوز ثبت نشده است"
        else -> null
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

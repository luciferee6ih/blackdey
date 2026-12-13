package com.uacspoofer.mobile.ui.shell

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * The launcher-icon picker was removed: the launcher entry is always `.ui.LauncherDefault` with
 * the default icon. An older build may have left another launcher alias enabled (and the default
 * one disabled) when the user picked an icon; those aliases stay declared in the manifest only so
 * such a phone never ends up without a launcher entry, and [resetOnce] puts every alias back to its
 * manifest state (default on, the rest off) the first time the app goes to the background after
 * the update. Flipping the alias the task was launched from closes the app on several launchers,
 * hence not while it is in front.
 */
object AppIconSwitcher {
    /** Same preferences file the picker used; only a new key is added. */
    private const val PREFS = "app_icon"
    private const val KEY_PENDING = "pending"
    private const val KEY_RESET = "launcher_reset_v1"
    private const val NAMESPACE = "com.uacspoofer.mobile"
    private const val DEFAULT_ALIAS = ".ui.LauncherDefault"
    private val OLD_ALIASES = listOf(
        ".ui.LauncherIcon1", ".ui.LauncherIcon2", ".ui.LauncherIcon3", ".ui.LauncherIcon4", ".ui.LauncherIcon5",
        ".ui.LauncherMidnight", ".ui.LauncherMono",
    )

    fun resetOnce(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_RESET, false)) return
        val pm = app.packageManager
        try {
            // Only aliases an older build actually switched are touched: on most phones nothing
            // was ever changed, and any launcher-entry change can make some launchers drop the
            // task. Default entry first, so the app never has zero launcher entries.
            (listOf(DEFAULT_ALIAS) + OLD_ALIASES).forEach { alias ->
                val component = ComponentName(app.packageName, NAMESPACE + alias)
                if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
            prefs.edit().remove(KEY_PENDING).putBoolean(KEY_RESET, true).apply()
        } catch (e: RuntimeException) {
            Log.w("AppIconSwitcher", "Could not reset the launcher entry", e)
        }
    }
}

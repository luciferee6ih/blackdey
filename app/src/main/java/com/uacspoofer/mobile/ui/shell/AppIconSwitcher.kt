package com.uacspoofer.mobile.ui.shell

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Switches the launcher icon by enabling one activity-alias and disabling the others (see the
 * manifest). Picking an icon only records it; the switch happens when the app goes to the
 * background ([applyPending] from MainActivity.onStop), because flipping the alias the task was
 * launched from closes the app on several launchers.
 */
object AppIconSwitcher {
    private const val PREFS = "app_icon"
    private const val KEY = "pending"

    fun request(context: Context, icon: AppIcon) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, icon.name).apply()
    }

    fun applyPending(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val name = prefs.getString(KEY, null) ?: return
        prefs.edit().remove(KEY).apply()
        val icon = AppIcon.entries.firstOrNull { it.name == name } ?: return
        apply(context.applicationContext, icon)
    }

    private fun apply(context: Context, icon: AppIcon) {
        val pm = context.packageManager
        // Aliases are declared relative to the namespace (com.uacspoofer.mobile), whatever the
        // application id of the build is.
        val namespace = "com.uacspoofer.mobile"
        try {
            // Enable the new one first so the app never has zero launcher entries.
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, namespace + icon.alias),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            (AppIcon.entries.filter { it != icon }.map { it.alias } + AppIcon.LEGACY_ALIASES).forEach { other ->
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, namespace + other),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        } catch (e: RuntimeException) {
            Log.w("AppIconSwitcher", "Could not switch the launcher icon", e)
        }
    }
}

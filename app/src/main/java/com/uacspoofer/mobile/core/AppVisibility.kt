package com.uacspoofer.mobile.core

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether any screen of the app is on display (main process only). The VPN service reads it to
 * drop UI-only work (live notification speed, fast stats, pings) while the app is closed, so only
 * the tunnel itself keeps running.
 */
object AppVisibility {
    private val started = AtomicInteger(0)
    @Volatile private var installed = false

    val visible: Boolean get() = started.get() > 0

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started.incrementAndGet() }
            override fun onActivityStopped(activity: Activity) {
                if (started.decrementAndGet() < 0) started.set(0)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}

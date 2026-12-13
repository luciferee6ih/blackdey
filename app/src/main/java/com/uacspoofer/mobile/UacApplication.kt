package com.uacspoofer.mobile

import android.app.Application
import android.content.Context
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.logging.CrashReportStore
import com.uacspoofer.mobile.ui.theme.AppThemeStore
import com.uacspoofer.mobile.widget.UacHomeWidgetProvider

class UacApplication : Application() {
    override fun attachBaseContext(base: Context) {
        UpgradeReset.run(base)
        super.attachBaseContext(base)
        // Before any gomobile library loads in this process: mobile Go runtime knobs.
        com.uacspoofer.mobile.runtime.GoRuntimeEnv.installInProcess(base)
    }

    override fun onCreate() {
        super.onCreate()
        CrashReportStore.install(this)
        // An engine host process (:engineN) only loads one engine library: none of the app's state.
        val processName = if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else
            runCatching { java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000').trim() }.getOrNull()
        if (com.uacspoofer.mobile.engine.host.EngineHostService.isHostProcess(processName)) return
        AppThemeStore.get(this)
        EngineModeStore.get(this)
        com.uacspoofer.mobile.extras.SimorghExtras.init(this)
        val mainProcess = android.os.Build.VERSION.SDK_INT < 28 || getProcessName() == packageName
        if (mainProcess) {
            // Widget collectors only in the main process: the engine processes (:uacpow, ...)
            // have their own empty copies of the stores and never draw the widget.
            UacHomeWidgetProvider.bind(this)
            com.uacspoofer.mobile.core.AppVisibility.install(this)
            com.uacspoofer.mobile.simorgh.SimorghRuntime.start(this)
            // Cores left running by an earlier, killed app process (parent = init) waste battery.
            val pkg = packageName
            Thread({ com.uacspoofer.mobile.runtime.OrphanReaper.reap(pkg, "app start") }, "orphan-reaper")
                .apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
                .start()
        }
    }
}

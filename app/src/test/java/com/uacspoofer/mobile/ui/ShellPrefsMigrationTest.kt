package com.uacspoofer.mobile.ui

import android.content.Context
import com.uacspoofer.mobile.ui.shell.AppIcon
import com.uacspoofer.mobile.ui.shell.UiDesign
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Saved Aurora / Liquid Glass designs (removed from the picker) open as the default design. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34])
class ShellPrefsMigrationTest {
    private fun designAfterReading(saved: String): UiDesign {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("simorgh_shell_v1", Context.MODE_PRIVATE).edit().putString("ui_design", saved).commit()
        // A fresh store (not the process singleton) reads what is on disk.
        val ctor = com.uacspoofer.mobile.ui.shell.ShellPrefsStore::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        return ctor.newInstance(app).snapshot().design
    }

    @Test fun auroraBecomesDefault() = assertEquals(UiDesign.BLACKDEY, designAfterReading("AURORA"))
    @Test fun glassBecomesDefault() = assertEquals(UiDesign.BLACKDEY, designAfterReading("GLASS"))
    @Test fun classicStays() = assertEquals(UiDesign.CLASSIC, designAfterReading("CLASSIC"))

    @Test fun appIconAliasesMatchTheManifestNames() {
        assertEquals(listOf(".ui.LauncherDefault", ".ui.LauncherMidnight", ".ui.LauncherMono"), AppIcon.entries.map { it.alias })
    }
}

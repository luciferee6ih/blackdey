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
        assertEquals(
            listOf(".ui.LauncherDefault", ".ui.LauncherIcon1", ".ui.LauncherIcon2", ".ui.LauncherIcon3", ".ui.LauncherIcon4", ".ui.LauncherIcon5"),
            AppIcon.entries.map { it.alias },
        )
        // Every alias (current and legacy) is declared in the manifest, exactly one enabled by default.
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        (AppIcon.entries.map { it.alias } + AppIcon.LEGACY_ALIASES).forEach { a ->
            assertEquals(a, 1, Regex("android:name=\"${Regex.escape(a)}\"").findAll(manifest).count())
        }
        val enabled = Regex("<activity-alias\\s+android:name=\"([^\"]+)\"\\s+android:enabled=\"true\"").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(listOf(".ui.LauncherDefault"), enabled)
    }

    @Test fun everyNewIconIsAFullAdaptiveIcon() {
        (1..5).forEach { n ->
            val xml = java.io.File("src/main/res/mipmap-anydpi-v26/ic_launcher_icon$n.xml").readText()
            listOf("background", "foreground", "monochrome").forEach { layer -> assert("ic_launcher_icon${n}_$layer" in xml) { "icon$n $layer" } }
            listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { d ->
                listOf("", "_round", "_foreground", "_background", "_monochrome").forEach { suf ->
                    assert(java.io.File("src/main/res/mipmap-$d/ic_launcher_icon$n$suf.png").isFile) { "missing $d icon$n$suf" }
                }
            }
        }
    }
}

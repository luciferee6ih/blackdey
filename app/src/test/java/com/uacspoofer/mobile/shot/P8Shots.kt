package com.uacspoofer.mobile.shot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.uacspoofer.mobile.ui.DrawerLanguage
import com.uacspoofer.mobile.ui.LanguageStore
import com.uacspoofer.mobile.ui.shell.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 1.0.5 checks: the engine list in both designs, the Game section, the design picker and the
 * app-icon picker. Output: `simorgh.shots.dir` (Gradle `-PshotsDir=`), default build/shots/p8.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class P8Shots {
    @get:Rule val rule = createComposeRule()

    private val dir = (System.getProperty("simorgh.shots.dir") ?: "build/shots") + "/p8"
    private val page = PaddingValues(16.dp, 30.dp, 16.dp, 110.dp)

    @After fun resetLanguage() {
        LanguageStore.get(org.robolectric.RuntimeEnvironment.getApplication()).set(DrawerLanguage.PERSIAN)
    }

    private fun shot(name: String, design: UiDesign, dark: Boolean, english: Boolean = false, content: @androidx.compose.runtime.Composable () -> Unit) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        ShellPrefsStore.get(app).update { it.copy(skin = if (dark) Skin.DARK else Skin.LIGHT, design = design) }
        LanguageStore.get(app).set(if (english) DrawerLanguage.ENGLISH else DrawerLanguage.PERSIAN)
        rule.setContent {
            SimorghShellTheme {
                val sx = LocalSx.current
                Box(Modifier.fillMaxSize().background(sx.bgTop)) { content() }
            }
        }
        repeat(4) {
            rule.mainClock.advanceTimeBy(600)
            Thread.sleep(500)
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun engines1LightFa() = shot("engines1-light-fa", UiDesign.BLACKDEY, false) { EnginesScreen({}, {}, page) }
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun engines2LightFa() = shot("engines2-light-fa", UiDesign.CLASSIC, false) { ClassicEnginesScreen({}, page) }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun game1LightFa() = shot("game1-light-fa", UiDesign.BLACKDEY, false) { GameScreen {} }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun game2DarkFa() = shot("game2-dark-fa", UiDesign.CLASSIC, true) { GameScreen {} }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun game1LightEn() = shot("game1-light-en", UiDesign.BLACKDEY, false, english = true) { GameScreen {} }
    @Config(qualifiers = "w412dp-h1100dp-xhdpi") @Test fun designPickerLightFa() = shot("personalize-designs-light-fa", UiDesign.BLACKDEY, false) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h915dp-xhdpi") @Test fun appIcons1LightFa() = shot("app-icons1-light-fa", UiDesign.BLACKDEY, false) { AppIconPage {} }
    @Config(qualifiers = "w412dp-h915dp-xhdpi") @Test fun appIcons2DarkEn() = shot("app-icons2-dark-en", UiDesign.CLASSIC, true, english = true) { AppIconPage {} }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun urnetwork1LightFa() = shot("urnetwork1-light-fa", UiDesign.BLACKDEY, false) { UrnetworkPage({}, {}) }
}

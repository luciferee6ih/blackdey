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
import com.uacspoofer.mobile.core.ConnectionState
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
 * The two designs (default and «رابط کاربری ۲»): both homes, the design-2 engine grid and
 * Personalize, in light and dark, Persian (RTL) and English (LTR).
 * Output: `simorgh.shots.dir` (Gradle `-PshotsDir=`), default build/shots/ui.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class UiShots {
    @get:Rule val rule = createComposeRule()

    private val dir = (System.getProperty("simorgh.shots.dir") ?: "build/shots") + "/ui"
    private val page = PaddingValues(16.dp, 30.dp, 16.dp, 110.dp)
    private val homePad = PaddingValues(bottom = 110.dp)

    @After fun resetLanguage() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        LanguageStore.get(app).set(DrawerLanguage.PERSIAN)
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
            Thread.sleep(700)
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun home1(state: ConnectionState) = @androidx.compose.runtime.Composable { HomeTab(state, {}, {}, {}, {}, homePad, 24.dp) }
    private fun home2(state: ConnectionState) = @androidx.compose.runtime.Composable {
        ClassicHomeTab(state, {}, {}, {}, {}, {}, {}, homePad, 24.dp)
    }

    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home1LightFa() = shot("home1-light-fa", UiDesign.BLACKDEY, false) { home1(ConnectionState.DISCONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home1DarkFa() = shot("home1-dark-fa-on", UiDesign.BLACKDEY, true) { home1(ConnectionState.CONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home1LightEn() = shot("home1-light-en", UiDesign.BLACKDEY, false, english = true) { home1(ConnectionState.DISCONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home2DarkFa() = shot("home2-dark-fa", UiDesign.CLASSIC, true) { home2(ConnectionState.DISCONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home2DarkFaOn() = shot("home2-dark-fa-on", UiDesign.CLASSIC, true) { home2(ConnectionState.CONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home2LightFa() = shot("home2-light-fa", UiDesign.CLASSIC, false) { home2(ConnectionState.CONNECTING)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home2DarkEn() = shot("home2-dark-en", UiDesign.CLASSIC, true, english = true) { home2(ConnectionState.DISCONNECTED)() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun home2LightEn() = shot("home2-light-en", UiDesign.CLASSIC, false, english = true) { home2(ConnectionState.CONNECTED)() }
    @Config(qualifiers = "w412dp-h1900dp-xhdpi") @Test fun engines2DarkFa() = shot("engines2-dark-fa", UiDesign.CLASSIC, true) { ClassicEnginesScreen({}, page) }
    @Config(qualifiers = "w412dp-h1900dp-xhdpi") @Test fun engines2LightFa() = shot("engines2-light-fa", UiDesign.CLASSIC, false) { ClassicEnginesScreen({}, page) }
    @Config(qualifiers = "w412dp-h1900dp-xhdpi") @Test fun engines2DarkEn() = shot("engines2-dark-en", UiDesign.CLASSIC, true, english = true) { ClassicEnginesScreen({}, page) }
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun personalizeLightFa() = shot("personalize-light-fa", UiDesign.BLACKDEY, false) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun personalizeDarkFa() = shot("personalize-dark-fa", UiDesign.CLASSIC, true) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun personalizeLightEn() = shot("personalize-light-en", UiDesign.BLACKDEY, false, english = true) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun personalizeDarkEn() = shot("personalize-dark-en", UiDesign.CLASSIC, true, english = true) { PersonalizeScreen({}, page) }
}

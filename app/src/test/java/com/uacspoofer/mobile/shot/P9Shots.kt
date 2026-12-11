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
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.simorgh.CurrentLocation
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.Selection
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
 * Engine-lifecycle round checks: Personalize in both designs (no glass slider, splash logos from
 * the app icons), home while connecting and after the watchdog stopped a stuck engine, the
 * engine-page note in RTL, and design 2's whole shell with its frosted floating bottom bar.
 * Output: `simorgh.shots.dir` (Gradle `-PshotsDir=`), default build/shots/p9.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class P9Shots {
    @get:Rule val rule = createComposeRule()

    private val dir = System.getProperty("simorgh.shots.dir") ?: "build/shots/p9"
    private val page = PaddingValues(16.dp, 30.dp, 16.dp, 110.dp)

    @After fun reset() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        LanguageStore.get(app).set(DrawerLanguage.PERSIAN)
        ConnectionStateStore.markDisconnected()
    }

    private fun shot(
        name: String,
        design: UiDesign,
        dark: Boolean,
        english: Boolean = false,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        ShellPrefsStore.get(app).update { it.copy(skin = if (dark) Skin.DARK else Skin.LIGHT, design = design) }
        LanguageStore.get(app).set(if (english) DrawerLanguage.ENGLISH else DrawerLanguage.PERSIAN)
        com.uacspoofer.mobile.ui.tour.TourPrefs.markDone(app)
        LocationState.setForPreview(CurrentLocation(selection = Selection(EngineMode.UAC_POW, "US", "", "")))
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

    private fun failedByWatchdog() {
        ConnectionStateStore.tryBeginConnect()
        ConnectionStateStore.markErrorNow("موتور گیر کرد و متوقف شد؛ دوباره لمس کنید یا موتور دیگری انتخاب کنید")
    }

    // ---- Personalize, both designs
    @Config(qualifiers = "w412dp-h3300dp-xhdpi") @Test fun personalizeD1DarkFa() =
        shot("personalize-d1-dark-fa", UiDesign.BLACKDEY, true) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h3300dp-xhdpi") @Test fun personalizeD2DarkFa() =
        shot("personalize-d2-dark-fa", UiDesign.CLASSIC, true) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h3300dp-xhdpi") @Test fun personalizeD1LightEn() =
        shot("personalize-d1-light-en", UiDesign.BLACKDEY, false, english = true) { PersonalizeScreen({}, page) }
    @Config(qualifiers = "w412dp-h3300dp-xhdpi") @Test fun personalizeD2LightFa() =
        shot("personalize-d2-light-fa", UiDesign.CLASSIC, false) { PersonalizeScreen({}, page) }

    // ---- home while connecting and after the watchdog ended a stuck connect
    @Test fun homeConnectingD1DarkFa() = shot("home-connecting-d1-dark-fa", UiDesign.BLACKDEY, true) {
        HomeTab(ConnectionState.CONNECTING, {}, {}, {}, {}, PaddingValues(bottom = 24.dp), 24.dp)
    }
    @Test fun homeFailedD1DarkFa() {
        failedByWatchdog()
        shot("home-failed-d1-dark-fa", UiDesign.BLACKDEY, true) {
            HomeTab(ConnectionState.ERROR, {}, {}, {}, {}, PaddingValues(bottom = 24.dp), 24.dp)
        }
    }
    @Test fun homeFailedD2DarkFa() {
        failedByWatchdog()
        shot("home-failed-d2-dark-fa", UiDesign.CLASSIC, true) {
            SimorghShell(ConnectionState.ERROR, {}, {}, {}, {}, {}, initialTab = 0)
        }
    }

    // ---- engine page "how it works" note (Persian sentence that starts with a Latin name)
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun urnetworkNoteLightFa() =
        shot("engine-note-urnetwork-light-fa", UiDesign.BLACKDEY, false) { UrnetworkPage({}, {}) }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun urnetworkNoteDarkEn() =
        shot("engine-note-urnetwork-dark-en", UiDesign.CLASSIC, true, english = true) { UrnetworkPage({}, {}) }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi") @Test fun gameLightFa() =
        shot("game-d1-light-fa", UiDesign.BLACKDEY, false) { GameScreen {} }

    // ---- design 2: the whole shell with its frosted floating bottom bar
    @Test fun shell2NavDarkFa() = shot("shell2-nav-dark-fa", UiDesign.CLASSIC, true) {
        SimorghShell(ConnectionState.DISCONNECTED, {}, {}, {}, {}, {}, initialTab = 0)
    }
    @Test fun shell2NavLightFa() = shot("shell2-nav-light-fa", UiDesign.CLASSIC, false) {
        SimorghShell(ConnectionState.DISCONNECTED, {}, {}, {}, {}, {}, initialTab = 0)
    }
}

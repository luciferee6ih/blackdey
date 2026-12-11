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
 * Motion round: the splash at three moments (intro, hold, fading out) and home while connecting
 * and connected in both designs, dark, Persian. Output: `simorgh.shots.dir`, default build/shots/p12.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class P12Shots {
    @get:Rule val rule = createComposeRule()

    private val dir = System.getProperty("simorgh.shots.dir") ?: "build/shots/p12"

    @After fun reset() {
        ConnectionStateStore.markDisconnected()
    }

    private fun shot(name: String, design: UiDesign, settleMs: Long = 2400, content: @androidx.compose.runtime.Composable () -> Unit) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        ShellPrefsStore.get(app).update { it.copy(skin = Skin.DARK, design = design, anim = AnimLevel.FULL) }
        LanguageStore.get(app).set(DrawerLanguage.PERSIAN)
        com.uacspoofer.mobile.ui.tour.TourPrefs.markDone(app)
        LocationState.setForPreview(CurrentLocation(selection = Selection(EngineMode.UAC_POW, "DE", "", "")))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            SimorghShellTheme {
                val sx = LocalSx.current
                Box(Modifier.fillMaxSize().background(sx.bgTop)) { content() }
            }
        }
        var left = settleMs
        while (left > 0) {
            rule.mainClock.advanceTimeBy(200)
            Thread.sleep(120)
            left -= 200
        }
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    // ---- splash (frozen moments of the 5 s timeline)
    @Test fun splashIntro() = shot("splash-1-intro-0700ms-dark-fa", UiDesign.BLACKDEY, 600) { BlackdeyIntro({}, frozenAtMs = 700f) }
    @Test fun splashHold() = shot("splash-2-hold-3200ms-dark-fa", UiDesign.BLACKDEY, 600) { BlackdeyIntro({}, frozenAtMs = 3200f) }
    @Test fun splashExit() = shot("splash-3-exit-4800ms-dark-fa", UiDesign.BLACKDEY, 600) { BlackdeyIntro({}, frozenAtMs = 4800f) }

    // ---- home, design 1 and design 2
    @Test fun homeConnectingD1() {
        ConnectionStateStore.tryBeginConnect()
        shot("home-connecting-d1-dark-fa", UiDesign.BLACKDEY) {
            HomeTab(ConnectionState.CONNECTING, {}, {}, {}, {}, PaddingValues(bottom = 24.dp), 24.dp)
        }
    }
    @Test fun homeConnectedD1() {
        ConnectionStateStore.tryBeginConnect()
        ConnectionStateStore.markConnected()
        shot("home-connected-d1-dark-fa", UiDesign.BLACKDEY) {
            HomeTab(ConnectionState.CONNECTED, {}, {}, {}, {}, PaddingValues(bottom = 24.dp), 24.dp)
        }
    }
    @Test fun homeConnectingD2() {
        ConnectionStateStore.tryBeginConnect()
        shot("home-connecting-d2-dark-fa", UiDesign.CLASSIC, settleMs = 5800) {
            SimorghShell(ConnectionState.CONNECTING, {}, {}, {}, {}, {}, initialTab = 0)
        }
    }
    @Test fun homeConnectedD2() {
        ConnectionStateStore.tryBeginConnect()
        ConnectionStateStore.markConnected()
        shot("home-connected-d2-dark-fa", UiDesign.CLASSIC, settleMs = 5800) {
            SimorghShell(ConnectionState.CONNECTED, {}, {}, {}, {}, {}, initialTab = 0)
        }
    }
}

package com.uacspoofer.mobile.shot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.ui.DrawerLanguage
import com.uacspoofer.mobile.ui.LanguageStore
import com.uacspoofer.mobile.ui.shell.EnginesScreen
import com.uacspoofer.mobile.ui.shell.GuideTab
import com.uacspoofer.mobile.ui.shell.HomeTab
import com.uacspoofer.mobile.ui.shell.LocalSx
import com.uacspoofer.mobile.ui.shell.ShellPrefsStore
import com.uacspoofer.mobile.ui.shell.SimorghShellTheme
import com.uacspoofer.mobile.ui.shell.Skin
import com.uacspoofer.mobile.ui.tour.OnboardingHost
import com.uacspoofer.mobile.ui.tour.TourNav
import com.uacspoofer.mobile.ui.tour.TourState
import com.uacspoofer.mobile.ui.tour.TourSteps
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renders the first-run screens and a few spotlight tour steps over the real screens. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class TourShots {
    @get:Rule val rule = createComposeRule()

    private val app get() = org.robolectric.RuntimeEnvironment.getApplication()

    @After fun resetLanguage() {
        LanguageStore.get(app).set(DrawerLanguage.PERSIAN)
    }

    private val nav = TourNav(tab = { 0 }, setTab = {}, pages = { emptyList() }, setPages = {})

    private fun tourAt(key: String): TourState {
        val s = TourState(app, firstRun = false)
        s.startTour()
        repeat(TourSteps.ALL.indexOfFirst { it.key == key }) { s.next() }
        return s
    }

    private fun shot(name: String, dark: Boolean = false, english: Boolean = false, ms: Long = 3_600, content: @Composable () -> Unit) {
        ShellPrefsStore.get(app).update { it.copy(skin = if (dark) Skin.DARK else Skin.LIGHT) }
        LanguageStore.get(app).set(if (english) DrawerLanguage.ENGLISH else DrawerLanguage.PERSIAN)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            SimorghShellTheme {
                val sx = LocalSx.current
                Box(Modifier.fillMaxSize().background(sx.bgTop)) { content() }
            }
        }
        var t = 0L
        while (t < ms) {
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(40)
            t += 100
        }
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    private val pad = PaddingValues(16.dp, 30.dp, 16.dp, 110.dp)

    @Composable private fun home() = HomeTab(ConnectionState.DISCONNECTED, {}, {}, {}, {}, PaddingValues(bottom = 110.dp), 24.dp)

    @Test fun welcome() = shot("tour-01-welcome") {
        OnboardingHost(androidx.compose.runtime.remember { TourState(app, firstRun = true) }, ready = true, nav = nav)
    }

    @Test fun welcomeDarkEnglish() = shot("tour-02-welcome-dark-en", dark = true, english = true) {
        OnboardingHost(androidx.compose.runtime.remember { TourState(app, firstRun = true) }, ready = true, nav = nav)
    }

    @Test fun intro() = shot("tour-03-intro") {
        val s = androidx.compose.runtime.remember { TourState(app, firstRun = true).also { it.toIntro() } }
        OnboardingHost(s, ready = true, nav = nav)
    }

    @Test fun connect() = shot("tour-10-connect") {
        home()
        OnboardingHost(androidx.compose.runtime.remember { tourAt("connect") }, ready = true, nav = nav)
    }

    @Test fun locationDark() = shot("tour-11-location-dark", dark = true) {
        home()
        OnboardingHost(androidx.compose.runtime.remember { tourAt("location") }, ready = true, nav = nav)
    }

    @Test fun mapScrolled() = shot("tour-12-map", ms = 5_000) {
        home()
        OnboardingHost(androidx.compose.runtime.remember { tourAt("map") }, ready = true, nav = nav)
    }

    @Test fun connectEnglish() = shot("tour-13-connect-en", english = true) {
        home()
        OnboardingHost(androidx.compose.runtime.remember { tourAt("connect") }, ready = true, nav = nav)
    }

    @Test fun engines() = shot("tour-14-engine-settings") {
        EnginesScreen({}, {}, pad)
        OnboardingHost(androidx.compose.runtime.remember { tourAt("engine_settings") }, ready = true, nav = nav)
    }

    @Test fun guideWhyDark() = shot("tour-15-guide-why-dark", dark = true, ms = 5_000) {
        GuideTab({}, {}, pad)
        OnboardingHost(androidx.compose.runtime.remember { tourAt("guide_why") }, ready = true, nav = nav)
    }

    @Test fun channel() = shot("tour-19-channel") {
        home()
        OnboardingHost(androidx.compose.runtime.remember { tourAt("channel") }, ready = true, nav = nav)
    }
}

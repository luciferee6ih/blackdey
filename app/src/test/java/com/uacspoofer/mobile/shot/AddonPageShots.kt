package com.uacspoofer.mobile.shot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.ui.i18n.I18n
import com.uacspoofer.mobile.ui.shell.LocalSx
import com.uacspoofer.mobile.ui.shell.Route
import com.uacspoofer.mobile.ui.shell.RouteHost
import com.uacspoofer.mobile.ui.shell.ShellPrefsStore
import com.uacspoofer.mobile.ui.shell.SimorghShellTheme
import com.uacspoofer.mobile.ui.shell.Skin
import com.uacspoofer.mobile.ui.shell.UiDesign
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The engine add-on manager in each of the three designs (Blackdey, Aurora, Liquid Glass), in
 * Persian and in English. Checks that the page composes and shows its title and rows; the PNGs
 * land next to the other page shots.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class AddonPageShots {
    @get:Rule val rule = createComposeRule()

    private val dir = System.getProperty("simorgh.shots.dir") ?: "build/shots/pages"

    @After fun persian() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        com.uacspoofer.mobile.ui.LanguageStore.get(app).set(com.uacspoofer.mobile.ui.DrawerLanguage.PERSIAN)
        I18n.setEnglish(app, false)
    }

    private fun shot(route: Route, design: UiDesign, english: Boolean, expect: String, name: String) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        ShellPrefsStore.get(app).update { it.copy(skin = Skin.DARK, design = design) }
        // The app's own language switch: SimorghShellTheme applies it to I18n.
        com.uacspoofer.mobile.ui.LanguageStore.get(app).set(if (english) com.uacspoofer.mobile.ui.DrawerLanguage.ENGLISH else com.uacspoofer.mobile.ui.DrawerLanguage.PERSIAN)
        rule.setContent {
            SimorghShellTheme {
                val sx = LocalSx.current
                Box(Modifier.fillMaxSize().background(sx.bgTop)) {
                    RouteHost(route, ConnectionState.DISCONNECTED, {}, {}, {}, {}, 24.dp, 0.dp)
                }
            }
        }
        repeat(3) {
            rule.mainClock.advanceTimeBy(600)
            Thread.sleep(300)
        }
        rule.waitForIdle()
        val found = rule.onAllNodesWithText(expect, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        rule.onRoot().captureRoboImage("$dir/$name.png")
        val texts = rule.onAllNodes(androidx.compose.ui.test.isRoot().not().or(androidx.compose.ui.test.isRoot()), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text } }
        assertTrue("\"$expect\" not shown on $name; texts: ${texts.take(12)}", found)
    }

    @Test fun addonsBlackdeyFa() = shot(Route.ENGINE_ADDONS, UiDesign.BLACKDEY, false, "افزونه موتورها", "page-addons-blackdey-fa")
    @Test fun addonsAuroraFa() = shot(Route.ENGINE_ADDONS, UiDesign.AURORA, false, "افزونه موتورها", "page-addons-aurora-fa")
    @Test fun addonsGlassFa() = shot(Route.ENGINE_ADDONS, UiDesign.GLASS, false, "افزونه موتورها", "page-addons-glass-fa")
    @Test fun addonsBlackdeyEn() = shot(Route.ENGINE_ADDONS, UiDesign.BLACKDEY, true, "Engine add-ons", "page-addons-blackdey-en")
    @Test fun addonsAuroraEn() = shot(Route.ENGINE_ADDONS, UiDesign.AURORA, true, "Engine add-ons", "page-addons-aurora-en")
    @Test fun addonsGlassEn() = shot(Route.ENGINE_ADDONS, UiDesign.GLASS, true, "Engine add-ons", "page-addons-glass-en")
    @Test fun addonsRowsEn() = shot(Route.ENGINE_ADDONS, UiDesign.BLACKDEY, true, "Not installed", "page-addons-rows-en")
    @Test fun personalizeDesignsFa() = shot(Route.PERSONALIZE, UiDesign.AURORA, false, "شفق", "page-personalize-aurora-fa")
}

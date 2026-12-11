package com.uacspoofer.mobile.shot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.profiles.CountryMetadata
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.Subscription
import com.uacspoofer.mobile.profiles.SubscriptionStore
import com.uacspoofer.mobile.profiles.SubscriptionUserInfo
import com.uacspoofer.mobile.simorgh.CurrentLocation
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.Selection
import com.uacspoofer.mobile.simorgh.servers.FastRow
import com.uacspoofer.mobile.simorgh.servers.FastestRepository
import com.uacspoofer.mobile.simorgh.servers.FastestState
import com.uacspoofer.mobile.simorgh.servers.RowSource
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
 * The servers screen in both designs, Persian and English, light and dark, with sample data: the
 * user's own configs, a subscription with traffic and expiry, a free feed, and Mozilla countries.
 * Output: `simorgh.shots.dir` (Gradle `-PshotsDir=`), default build/shots/servers.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w412dp-h1900dp-xhdpi")
class ServersShots {
    @get:Rule val rule = createComposeRule()

    private val dir = (System.getProperty("simorgh.shots.dir") ?: "build/shots") + "/servers"
    private val page = PaddingValues(16.dp, 30.dp, 16.dp, 40.dp)

    @After fun resetLanguage() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        LanguageStore.get(app).set(DrawerLanguage.PERSIAN)
    }

    private val links = listOf(
        "vless://5b1c9a5e-1f0e-4c2b-9d9e-2f3c4b5a6d7e@de1.example.net:443?type=ws&security=tls&sni=de1.example.net&path=%2Fws#Frankfurt%20WS",
        "trojan://secret-pass@nl.example.org:443?type=tcp&security=tls&sni=nl.example.org#Amsterdam%20Trojan",
        "vless://6b1c9a5e-1f0e-4c2b-9d9e-2f3c4b5a6d7e@us.example.net:443?type=grpc&serviceName=grpc&security=reality&sni=www.example.com&pbk=Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw&sid=ab12#US%20Reality%20gRPC",
        "trojan://p2@fr.example.org:443?type=ws&security=tls&sni=fr.example.org#Paris%20%7C%20%D8%B3%D8%B1%D9%88%D8%B1%20%D9%BE%D8%B1%D8%B3%D8%B1%D8%B9%D8%AA%20%D9%BE%D8%A7%D8%B1%DB%8C%D8%B3",
        "vless://7b1c9a5e-1f0e-4c2b-9d9e-2f3c4b5a6d7e@tr.example.net:2053?type=tcp&security=tls&sni=tr.example.net#Istanbul%20Free",
        "vless://8b1c9a5e-1f0e-4c2b-9d9e-2f3c4b5a6d7e@fi.example.net:8443?type=ws&security=tls&sni=fi.example.net#Helsinki%20Free",
        "socks://dXNlcjpwYXNz@203.0.113.9:1080#SOCKS%20Toronto",
        "vmess://eyJ2IjoiMiIsInBzIjoiU3ViIFRva3lvIiwiYWRkIjoianAuZXhhbXBsZS5jb20iLCJwb3J0IjoiNDQzIiwiaWQiOiIxMjM0NTY3OC0xMjM0LTEyMzQtMTIzNC0xMjM0NTY3ODkwYWIiLCJhaWQiOiIwIiwibmV0Ijoid3MiLCJ0eXBlIjoibm9uZSIsImhvc3QiOiJqcC5leGFtcGxlLmNvbSIsInBhdGgiOiIvIiwidGxzIjoidGxzIn0=",
    )

    private fun code(name: String) = when {
        name.contains("Frankfurt") -> "DE"; name.contains("Amsterdam") -> "NL"; name.contains("US") -> "US"
        name.contains("Paris") -> "FR"; name.contains("Istanbul") -> "TR"; name.contains("Helsinki") -> "FI"
        name.contains("Toronto") -> "CA"; else -> "JP"
    }

    private fun seed(connected: Boolean) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val store = ProfileStore(app)
        if (store.snapshot().customProfiles.isEmpty()) store.importText(links.joinToString("\n"))
        val lib = store.snapshot()
        lib.customProfiles.forEach { p -> runCatching { store.updateCountry(p.id, CountryMetadata(code(p.name), code(p.name))) } }
        val profiles = store.snapshot().customProfiles
        fun ids(vararg names: String) = profiles.filter { p -> names.any { p.name.contains(it) } }.map { it.id }
        val subs = SubscriptionStore(app)
        val now = System.currentTimeMillis()
        if (subs.all().isEmpty()) {
            subs.upsert(
                Subscription(
                    id = "sub1", url = "https://panel.example.com/sub/abc123", name = "اشتراک ماهانه",
                    profileIds = ids("Tokyo", "US Reality", "Paris"),
                    userInfo = SubscriptionUserInfo(upload = 1_200_000_000L, download = 38_300_000_000L, total = 50_000_000_000L, expire = now / 1000 + 5 * 86_400L),
                    updatedAt = now - 3 * 3_600_000L, updateIntervalHours = 12,
                ),
            )
            subs.upsert(Subscription(id = "free1", url = "https://raw.example.com/free.txt", name = "Mahsa · همراه اول", profileIds = ids("Istanbul", "Helsinki"), userInfo = null, updatedAt = now - 40 * 60_000L))
        }
        app.getSharedPreferences("v2free_v1", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("init", true).putBoolean("on_mahsa-mci", true).putString("sub_mahsa-mci", "free1").commit()
        val subOf = mapOf("sub1" to ids("Tokyo", "US Reality", "Paris"), "free1" to ids("Istanbul", "Helsinki"))
        val pings = mapOf("Frankfurt" to 96L, "Amsterdam" to null, "US" to 412L, "Paris" to 188L, "Tokyo" to 655L, "Istanbul" to 240L, "Helsinki" to null)
        val cfg = profiles.mapIndexed { i, p ->
            val sub = subOf.entries.firstOrNull { p.id in it.value }?.key.orEmpty()
            val key = pings.keys.firstOrNull { p.name.contains(it) }
            FastRow(
                "cfg:" + p.id, EngineMode.XRAY_CF, if (sub.isEmpty()) RowSource.CONFIG else RowSource.SUBSCRIPTION, code(p.name), p.name,
                if (sub.isEmpty()) "کانفیگ شخصی · Xray" else "اشتراک · Xray", profileId = p.id,
                pingMs = key?.let { pings[it] }, failed = key == "Amsterdam" || key == "Helsinki",
                tcpMs = if (p.name.contains("SOCKS")) 63L else null,
                protocol = p.protocol.wireName, host = FastestRepository.realEndpoint(p).first, port = FastestRepository.realEndpoint(p).second, order = i, subscriptionId = sub,
                dupKey = p.serverHost,
            )
        }
        val moz = listOf("CH" to 142L, "SE" to 171L, "US" to 236L, "GB" to 189L).map { (c, ms) ->
            FastRow("f:$c", EngineMode.FOXY_FIREFOX, RowSource.RUBAH, c, c, "Firefox VPN", pingMs = ms)
        }
        FastestRepository.setForPreview(FastestState(rows = cfg + moz, rubahSignedIn = true, lastRunMs = now - 120_000L))
        val first = profiles.first { it.name.contains("Frankfurt") }
        LocationState.setForPreview(
            CurrentLocation(
                connection = if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED,
                selection = Selection(EngineMode.XRAY_CF, "DE", first.id, first.name),
                runningEngine = if (connected) EngineMode.XRAY_CF else null,
            ),
        )
    }

    private fun shot(
        name: String,
        design: UiDesign,
        dark: Boolean,
        english: Boolean = false,
        connected: Boolean = false,
        screen: Boolean = false,
        after: (() -> Unit)? = null,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        ShellPrefsStore.get(app).update { it.copy(skin = if (dark) Skin.DARK else Skin.LIGHT, design = design) }
        LanguageStore.get(app).set(if (english) DrawerLanguage.ENGLISH else DrawerLanguage.PERSIAN)
        seed(connected)
        com.uacspoofer.mobile.ui.tour.TourPrefs.markDone(app)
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
        if (after != null) {
            after()
            repeat(3) { rule.mainClock.advanceTimeBy(600); Thread.sleep(300) }
        }
        rule.waitForIdle()
        if (screen) captureScreenRoboImage("$dir/$name.png") else rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun servers(tab: Int, state: ConnectionState = ConnectionState.DISCONNECTED) = @androidx.compose.runtime.Composable {
        ServersTab(state, {}, {}, {}, page, initialTab = tab, closeOnPick = false)
    }

    @Test fun mine1DarkFa() = shot("mine-d1-dark-fa", UiDesign.BLACKDEY, true) { servers(0)() }
    @Test fun mine1LightFa() = shot("mine-d1-light-fa", UiDesign.BLACKDEY, false) { servers(0)() }
    @Test fun mine1DarkEn() = shot("mine-d1-dark-en", UiDesign.BLACKDEY, true, english = true) { servers(0)() }
    @Test fun mine1LightEn() = shot("mine-d1-light-en", UiDesign.BLACKDEY, false, english = true) { servers(0)() }
    @Test fun mine2DarkFa() = shot("mine-d2-dark-fa", UiDesign.CLASSIC, true) { servers(0)() }
    @Test fun mine2LightFa() = shot("mine-d2-light-fa", UiDesign.CLASSIC, false, connected = true) { servers(0, ConnectionState.CONNECTED)() }
    @Test fun mine2DarkEn() = shot("mine-d2-dark-en", UiDesign.CLASSIC, true, english = true) { servers(0)() }
    @Test fun mine2LightEn() = shot("mine-d2-light-en", UiDesign.CLASSIC, false, english = true) { servers(0)() }
    @Test fun free1DarkFa() = shot("free-d1-dark-fa", UiDesign.BLACKDEY, true) { servers(1)() }
    @Test fun free2LightFa() = shot("free-d2-light-fa", UiDesign.CLASSIC, false) { servers(1)() }
    @Test fun free2DarkEn() = shot("free-d2-dark-en", UiDesign.CLASSIC, true, english = true) { servers(1)() }
    @Test fun countries1DarkFa() = shot("countries-d1-dark-fa", UiDesign.BLACKDEY, true) { servers(2)() }
    @Test fun countries2LightEn() = shot("countries-d2-light-en", UiDesign.CLASSIC, false, english = true) { servers(2)() }
    @Test fun select2LightFa() = shot("select-d2-light-fa", UiDesign.CLASSIC, false, after = {
        rule.onAllNodesWithText("Frankfurt WS").onFirst().performTouchInput { longClick() }
    }) { servers(0)() }
    @Test fun select1DarkEn() = shot("select-d1-dark-en", UiDesign.BLACKDEY, true, english = true, after = {
        rule.onAllNodesWithText("Frankfurt WS").onFirst().performTouchInput { longClick() }
    }) { servers(0)() }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun addSheet1DarkFa() = shot("add-sheet-d1-dark-fa", UiDesign.BLACKDEY, true, screen = true) { addSheet() }
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun addSheet2LightEn() = shot("add-sheet-d2-light-en", UiDesign.CLASSIC, false, english = true, screen = true) { addSheet() }
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun manual2DarkFa() = shot("manual-d2-dark-fa", UiDesign.CLASSIC, true, screen = true) { ManualConfigDialog({}, {}) }
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun manual1LightEn() = shot("manual-d1-light-en", UiDesign.BLACKDEY, false, english = true, screen = true) { ManualConfigDialog({}, {}) }
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun actions1LightFa() = shot("actions-sheet-d1-light-fa", UiDesign.BLACKDEY, false, screen = true) { actionsSheet() }
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun actions2DarkEn() = shot("actions-sheet-d2-dark-en", UiDesign.CLASSIC, true, english = true, screen = true) { actionsSheet() }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi")
    @Test fun homeCard1Fa() = shot("home-chosen-config-d1-dark-fa", UiDesign.BLACKDEY, true) { HomeTab(ConnectionState.DISCONNECTED, {}, {}, {}, {}, PaddingValues(bottom = 24.dp), 24.dp) }
    @Config(qualifiers = "w412dp-h1500dp-xhdpi")
    @Test fun homeCard2En() = shot("home-chosen-config-d2-light-en", UiDesign.CLASSIC, false, english = true) {
        ClassicHomeTab(ConnectionState.DISCONNECTED, {}, {}, {}, {}, {}, {}, PaddingValues(bottom = 110.dp), 24.dp)
    }

    @androidx.compose.runtime.Composable
    private fun addSheet() = AddConfigSheet({}, AddActions({}, {}, {}, {}, {}, {}, {}, {}), onArgoRefresh = {})

    @androidx.compose.runtime.Composable
    private fun actionsSheet() {
        val row = FastestRepository.state.value.rows.first { it.title.contains("US Reality") }
        ConfigActionsSheet(row, ConfigActions({}, {}, {}, {}, {}, {}, {}, {})) {}
    }
}

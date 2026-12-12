package com.uacspoofer.mobile.ui.shell

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.core.VpnController
import com.uacspoofer.mobile.engine.gamedns.DnsRaceResult
import com.uacspoofer.mobile.engine.gamedns.GameDns
import com.uacspoofer.mobile.engine.gamedns.GameDnsRace
import com.uacspoofer.mobile.engine.gamedns.GameDnsStore
import com.uacspoofer.mobile.engine.gamedns.GameDnsVpnService
import kotlinx.coroutines.launch

/** A game whose servers the DNS race asks about. */
internal data class GamePreset(val id: String, val title: String, val domains: List<String>)

internal object GamePresets {
    val all = listOf(
        GamePreset("pubg", "PUBG Mobile", listOf("pubgmobile.com", "igamecj.com")),
        GamePreset("codm", "Call of Duty", listOf("callofduty.com", "activision.com")),
        GamePreset("freefire", "Free Fire", listOf("ff.garena.com", "garena.com")),
        GamePreset("supercell", "Clash · Supercell", listOf("supercell.com", "clashofclans.com")),
        GamePreset("epic", "Fortnite · Epic", listOf("epicgames.com", "fortnite.com")),
        GamePreset("steam", "Steam", listOf("api.steampowered.com", "steamcommunity.com")),
        GamePreset("riot", "Valorant · Riot", listOf("riotgames.com", "leagueoflegends.com")),
        GamePreset("mlbb", "Mobile Legends", listOf("mobilelegends.com", "moonton.com")),
    )

    /** Games whose domains are all in [domains]. */
    fun selected(domains: List<String>): Set<String> = all.filter { p -> p.domains.all { it in domains } }.map { it.id }.toSet()

    /** The race's domain list for [ids] (at most six, two per game, round-robin so every game counts). */
    fun domainsFor(ids: Set<String>): List<String> {
        val picked = all.filter { it.id in ids }
        if (picked.isEmpty()) return GameDns.DEFAULT_DOMAINS
        val out = LinkedHashSet<String>()
        for (round in 0 until 2) picked.forEach { p -> p.domains.getOrNull(round)?.let { if (out.size < MAX) out += it } }
        return out.toList()
    }

    const val MAX = 6
}

/**
 * «بخش بازی»: one switch for game mode (a DNS-only VPN, so game traffic itself stays direct and
 * ping stays low), the games to optimise for, and a live race that picks the fastest DNS.
 * Built from the shell kit, so it follows both designs and every theme.
 */
@Composable
internal fun GameScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val store = remember(context) { GameDnsStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val running by GameDnsVpnService.running.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var racing by remember { mutableStateOf(false) }
    var raceDone by remember { mutableStateOf(0) }
    var results by remember { mutableStateOf<List<DnsRaceResult>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var userList by remember { mutableStateOf(settings.userList) }
    var domainsText by remember { mutableStateOf(settings.domains) }
    val selectedGames = remember(settings.domains) { GamePresets.selected(settings.domainList()) }
    val serverCount = remember(settings) { settings.servers().size }
    val primaryName = remember(settings.primary, settings.userList) {
        settings.servers().firstOrNull { it.ip == settings.primary }?.name ?: settings.primary
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) GameDnsVpnService.start(context) else message = "اجازهٔ VPN داده نشد"
    }

    fun turnOn() {
        if (settings.primary == null) { message = "اول «پیدا کردن سریع‌ترین DNS» را بزنید یا یک DNS انتخاب کنید"; return }
        // Auto would otherwise start its next engine and replace the DNS-only VPN.
        com.uacspoofer.mobile.simorgh.auto.AutoConnector.cancel()
        if (ConnectionStateStore.state.value != ConnectionState.DISCONNECTED) {
            ConnectionStateStore.tryBeginDisconnect()
            VpnController.stop(context)
        }
        val ask = VpnService.prepare(context)
        if (ask != null) permission.launch(ask) else GameDnsVpnService.start(context)
    }

    fun race() {
        if (racing) return
        racing = true
        raceDone = 0
        results = emptyList()
        message = null
        scope.launch {
            try {
                val s = store.snapshot()
                val all = GameDnsRace.race(s.servers(), s.domainList()) { r ->
                    // Called on IO threads: hand each result to the main thread.
                    scope.launch { raceDone += 1; results = GameDns.rank(results + r) }
                }
                results = GameDns.rank(all)
                val best = results.firstOrNull { it.medianMs != null }
                if (best != null) {
                    store.update { it.copy(primary = best.server.ip, secondary = results.getOrNull(1)?.server?.ip) }
                    message = "سریع‌ترین: ${best.server.name} · ${best.medianMs} ms"
                } else {
                    message = "هیچ DNS ای جواب نداد"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = "پیدا کردن DNS انجام نشد"
            } finally {
                racing = false
            }
        }
    }

    SubPage(title = "بخش بازی", subtitle = "پینگ پایین با سریع‌ترین DNS", onBack = onBack) {
        item(key = "hero") {
            GameHero(
                on = running != null,
                dnsName = primaryName,
                dnsMs = results.firstOrNull { it.server.ip == settings.primary }?.medianMs,
                onToggle = { if (running != null) GameDnsVpnService.stop(context) else turnOn() },
            )
        }
        message?.let { m -> item(key = "msg") { SNote(m, tone = if (m.startsWith("سریع")) sx.good else sx.warn) } }

        item(key = "games-t") { SectionTitle("بازی‌های شما") }
        item(key = "games") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GamePresets.all.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { g ->
                            GameTile(g, g.id in selectedGames, Modifier.weight(1f)) {
                                val next = if (g.id in selectedGames) selectedGames - g.id else selectedGames + g.id
                                val text = GamePresets.domainsFor(next).joinToString("\n")
                                domainsText = text
                                store.update { it.copy(domains = text) }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                SText(
                    "برای همین بازی‌ها سریع‌ترین DNS سنجیده می‌شود (حداکثر ${GamePresets.MAX} دامنه).",
                    size = 12.sp, color = sx.textFaint, maxLines = 2, modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
        }

        item(key = "race-t") { SectionTitle("سریع‌ترین DNS") }
        item(key = "race") {
            Column(Modifier.fillMaxWidth().sxCard(sx).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SText(
                    "به همهٔ $serverCount DNS هم‌زمان پرسش واقعی برای بازی‌های انتخابی فرستاده می‌شود و سریع‌ترینی که درست جواب دهد انتخاب می‌شود.",
                    size = 13.sp, color = sx.textDim, maxLines = 4,
                )
                if (racing) RaceProgress(raceDone, serverCount)
                SButton(
                    if (racing) "در حال سنجش… $raceDone از $serverCount" else "پیدا کردن سریع‌ترین DNS",
                    onClick = { race() }, enabled = !racing, icon = Icons.Outlined.Speed, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (results.isNotEmpty()) item(key = "results") {
            Column(Modifier.fillMaxWidth().sxCard(sx)) {
                results.forEachIndexed { i, r ->
                    if (i > 0) RowDivider(inset = 50.dp)
                    DnsResultRow(r, selected = settings.primary == r.server.ip) {
                        store.update { it.copy(primary = r.server.ip) }
                    }
                }
            }
        }

        item(key = "adv") {
            Column(Modifier.fillMaxWidth().sxCard(sx)) {
                Row(
                    Modifier.fillMaxWidth().sxClick { advanced = !advanced }.padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        SText("پیشرفته", size = 15.sp, weight = FontWeight.SemiBold)
                        SText("سرورهای DNS خودتان و دامنه‌های دلخواه", size = 12.5.sp, color = sx.textDim)
                    }
                    Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = sx.textDim)
                }
                SxReveal(advanced) {
                    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SText("DNSهای خودتان: «آی‌پی نام»، هر خط یکی", size = 12.5.sp, color = sx.textDim)
                        SField(userList, { userList = it.take(8_000) }, "1.2.3.4 My DNS", singleLine = false, ltr = true, minHeight = 72.dp)
                        SText("دامنه‌های بازی (هر خط یکی)", size = 12.5.sp, color = sx.textDim)
                        SField(domainsText, { domainsText = it.take(2_000) }, "pubgmobile.com", singleLine = false, ltr = true, minHeight = 72.dp)
                        SButton("ذخیره", onClick = {
                            store.update { it.copy(userList = userList, domains = domainsText) }
                            message = "ذخیره شد؛ برای اثر، دوباره سریع‌ترین DNS را پیدا کنید"
                        }, primary = false, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item(key = "how") {
            SNote(
                "در حالت بازی فقط درخواست‌های DNS از بلک دی رد می‌شوند و ترافیک خود بازی مستقیم می‌رود؛ برای همین پینگ بالا نمی‌رود. با روشن شدن، تونل اصلی بلک دی قطع می‌شود (اندروید فقط یک VPN هم‌زمان دارد).",
            )
        }
    }
}

@Composable
private fun GameHero(on: Boolean, dnsName: String?, dnsMs: Long?, onToggle: () -> Unit) {
    val sx = LocalSx.current
    val ring by animateColorAsState(if (on) sx.good else sx.accent, tween(400), label = "game-ring")
    // Slow pulse while game mode is on: FULL only, app in front, read on the layer (no recomposition).
    val pulse = rememberMotionLoop(enabled = on, periodMs = 1_400, easing = Motion.Breath, reverse = true, label = "game-pulse")
    Column(
        Modifier.fillMaxWidth().sxCard(sx, highlight = on).padding(vertical = 22.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(116.dp).graphicsLayer { val k = 1f + 0.06f * pulse.value; scaleX = k; scaleY = k }.feedback(on, success = true).clip(CircleShape)
                .background(ring.copy(alpha = if (sx.light) 0.10f else 0.16f))
                .border(3.dp, ring, CircleShape)
                .sxClick(onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (on) Icons.Outlined.SportsEsports else Icons.Outlined.PowerSettingsNew, if (on) "خاموش کردن حالت بازی" else "روشن کردن حالت بازی", tint = ring, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(4.dp))
                SText(if (on) "روشن" else "خاموش", size = 13.sp, weight = FontWeight.Bold, color = ring)
            }
        }
        Spacer(Modifier.height(14.dp))
        SText(if (on) "حالت بازی روشن است" else "حالت بازی", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText(if (dnsName != null) "DNS: $dnsName" else "هنوز DNS ای انتخاب نشده", size = 13.sp, color = sx.textDim, maxLines = 1)
            if (dnsMs != null) { Spacer(Modifier.width(8.dp)); PingPill(dnsMs) }
        }
    }
}

@Composable
private fun GameTile(game: GamePreset, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val sx = LocalSx.current
    val shape = RoundedCornerShape(sx.radius.coerceIn(12.dp, 18.dp))
    Row(
        modifier.clip(shape).background(if (selected) sx.accent.copy(alpha = 0.14f) else sx.surface)
            .border(1.dp, if (selected) sx.accent else sx.stroke, shape)
            .sxClick(onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.SportsEsports, null, tint = if (selected) sx.accent else sx.textDim, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        SText(game.title, size = 13.5.sp, weight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) sx.accent else sx.text, maxLines = 1, ltr = true)
    }
}

@Composable
private fun RaceProgress(done: Int, total: Int) {
    val sx = LocalSx.current
    val f = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(sx.surfaceHigh)) {
        Box(Modifier.fillMaxWidth(f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(sx.accent))
    }
}

@Composable
private fun DnsResultRow(r: DnsRaceResult, selected: Boolean, onPick: () -> Unit) {
    val sx = LocalSx.current
    Row(
        Modifier.fillMaxWidth().background(if (selected) sx.accent.copy(alpha = 0.06f) else Color.Transparent)
            .sxClick(onPick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) sx.accent else sx.textFaint, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(11.dp).clip(CircleShape).background(sx.accent)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            SText(r.server.name, size = 14.5.sp, weight = FontWeight.SemiBold, maxLines = 1, ltr = true)
            SText("${r.server.category.fa} · ${(r.successRate * 100).toInt()}٪ پاسخ", size = 12.sp, color = sx.textDim, maxLines = 1)
        }
        PingPill(r.medianMs, failed = r.medianMs == null)
    }
}

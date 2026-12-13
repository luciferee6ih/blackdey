package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.v2.V2Core
import com.uacspoofer.mobile.engine.v2.V2Cores
import com.uacspoofer.mobile.engine.v2.V2Engine
import com.uacspoofer.mobile.engine.v2.V2Profiles
import com.uacspoofer.mobile.engine.v2.V2Settings
import com.uacspoofer.mobile.engine.v2.V2Tester
import kotlinx.coroutines.launch

/**
 * The V2 engine's part of its page (on [ChainPage], like Lantern's): import, subscriptions, the
 * config list with latency tests and selection, and the engine's options.
 */
internal fun LazyListScope.v2EngineInputs() {
    item(key = "v2-note") { V2Intro() }
    item(key = "v2-import") {
        CoreItemsEditor(
            EngineMode.V2,
            title = "افزودن کانفیگ",
            footer = "لینک‌ها (یکی یا چندتا)، متن اشتراک base64، فایل YAML کلش / mihomo، JSON هستهٔ sing-box یا فایل .conf وایرگارد. هر کانفیگ جدا ذخیره می‌شود و رمزگذاری‌شده روی گوشی می‌ماند.",
            pasteHint = "vless://… hysteria2://… tuic://… یا YAML / JSON",
            showItems = false,
        ) { text, file -> V2Engine.parse(text, file).let { CoreParse(it.entries, it.note) } }
    }
    item(key = "v2-subs") {
        CoreFieldEditor(
            EngineMode.V2, V2Settings.F_SUBS,
            title = "نشانی اشتراک‌ها",
            hint = "https://… (هر خط یک نشانی)",
            footer = "با دکمهٔ «به‌روزرسانی اشتراک‌ها» پایین فهرست، کانفیگ‌های تازه اضافه می‌شوند.",
            multiline = true,
            validate = { t -> if (t.lines().any { it.isNotBlank() && !it.trim().startsWith("http") }) "هر خط باید با http:// یا https:// شروع شود" else null },
        )
    }
    item(key = "v2-list") { V2ConfigList() }
    item(key = "v2-settings") { V2SettingsGroups() }
}

@Composable
private fun V2Intro() {
    val context = LocalContext.current
    val store = remember(context) { CoreInputStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val items = all[EngineMode.V2.id]?.items.orEmpty()
    val caps = remember(items.size) { V2Engine.caps(context) }
    val needs = remember(items) {
        V2Profiles.nodes(items).mapNotNull { V2Cores.anyCore(it) }.toSet()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SNote(
            "کانفیگ و اشتراک خودتان را با هر پروتکلی اجرا می‌کند: VLESS (Reality، XHTTP، gRPC، WS، HTTPUpgrade)، VMess، Trojan، Shadowsocks (و ۲۰۲۲)، ShadowsocksR، Hysteria و Hysteria2، TUIC، WireGuard، AnyTLS، ShadowTLS، NaiveProxy، Mieru، Snell، SSH، SOCKS، HTTP و Juicity. " +
                "هستهٔ اصلی sing-box است؛ چند پروتکل که sing-box ندارد روی mihomo یا juicity اجرا می‌شوند.",
        )
        val optional = listOf(V2Core.META, V2Core.JUICITY).filter { it in needs && !caps.has(it) }
        if (caps.box && optional.isNotEmpty()) {
            SNote(
                "برای بعضی کانفیگ‌ها افزونهٔ اختیاری «${optional.joinToString("، ") { it.label }}» لازم است؛ تا نصب نشود آن کانفیگ‌ها کنار گذاشته می‌شوند.",
                tone = LocalSx.current.warn, icon = Icons.Outlined.Extension,
            )
            SButton(ENGINES_PAGE_TITLE, { AddonNav.openManager() }, primary = false, icon = Icons.Outlined.Extension)
        }
    }
}

@Composable
private fun V2ConfigList() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CoreInputStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val inputs = all[EngineMode.V2.id]
    val items = inputs?.items.orEmpty()
    val settings = V2Settings.from(inputs?.fields.orEmpty())
    val nodes = remember(items) { V2Profiles.nodes(items) }
    val results by V2Tester.results.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val caps = remember(items.size) { V2Engine.caps(context) }

    SGroup("کانفیگ‌ها (${nodes.size})", footer = if (nodes.isEmpty()) null else "روی هر کانفیگ بزنید تا اول همان امتحان شود (انتخاب خودکار خاموش می‌شود).") {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SButton(
                if (busy == "tcp") "در حال تست…" else "تست TCP",
                onClick = {
                    busy = "tcp"
                    scope.launch {
                        val r = V2Tester.tcp(nodes)
                        message = "تست TCP: ${r.values.count { it != null }} از ${r.size} پاسخ داد"
                        busy = null
                    }
                },
                primary = false, enabled = busy == null && nodes.isNotEmpty(), modifier = Modifier.weight(1f),
            )
            SButton(
                if (busy == "url") "در حال تست…" else "تست واقعی",
                onClick = {
                    busy = "url"
                    scope.launch {
                        val r = V2Tester.url(context, nodes)
                        message = "تست واقعی: ${r.values.count { it != null }} از ${r.size} وصل شد"
                        busy = null
                    }
                },
                enabled = busy == null && nodes.isNotEmpty() && caps.box, modifier = Modifier.weight(1f),
            )
        }
        if (settings.subscriptions.isNotEmpty()) {
            RowDivider(16.dp)
            SRow(Icons.Outlined.Refresh, "به‌روزرسانی اشتراک‌ها", "${settings.subscriptions.size} نشانی") {
                if (busy != null) return@SRow
                busy = "sub"
                scope.launch {
                    message = runCatching { V2Engine.updateSubscriptions(context) }.getOrElse { it.message ?: "دریافت نشد" }
                    busy = null
                }
            }
        }
        nodes.take(MAX_SHOWN).forEach { node ->
            RowDivider(16.dp)
            val core = V2Cores.route(node, settings, caps)
            val r = results[node.id]
            val selected = !settings.autoSelect && settings.selectedId == node.id
            Row(
                Modifier.fillMaxWidth().sxClick { runCatching { V2Engine.select(context, node.id) } }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    SText(node.name, size = 14.sp, maxLines = 1, ltr = true)
                    SText(
                        node.label + " · " + (core?.label ?: "هستهٔ لازم نصب نیست"),
                        size = 12.sp, color = if (core == null) LocalSx.current.warn else LocalSx.current.textDim, maxLines = 1,
                    )
                }
                if (selected) STag("اول")
                Spacer(Modifier.width(6.dp))
                if (r != null) PingPill(r.ms, failed = r.ms == null)
                Icon(
                    Icons.Outlined.Delete, "حذف", tint = LocalSx.current.textFaint,
                    modifier = Modifier.sxClick { runCatching { store.remove(EngineMode.V2, setOf(node.id)) } }.padding(6.dp),
                )
            }
        }
        if (nodes.size > MAX_SHOWN) SText("و ${nodes.size - MAX_SHOWN} مورد دیگر", size = 12.sp, color = LocalSx.current.textDim, modifier = Modifier.padding(14.dp))
        if (items.isNotEmpty()) {
            RowDivider(16.dp)
            SRow(Icons.Outlined.Delete, "حذف همه", null, tint = LocalSx.current.bad) {
                runCatching { store.clearItems(EngineMode.V2) }
            }
        }
    }
    message?.let { Spacer(Modifier.height(8.dp)); SNote(it) }
}

@Composable
private fun V2SettingsGroups() {
    val context = LocalContext.current
    val store = remember(context) { CoreInputStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val s = V2Settings.from(all[EngineMode.V2.id]?.fields.orEmpty())
    fun save(next: V2Settings) { runCatching { V2Engine.saveSettings(context, next) } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SGroup("اتصال", footer = "از اتصال بعدی اعمال می‌شود.") {
            SToggleRow(
                Icons.Outlined.AutoAwesome, "انتخاب خودکار بهترین",
                "همهٔ کانفیگ‌ها در یک گروه؛ هسته هر چند دقیقه تست می‌کند و سریع‌ترین را نگه می‌دارد",
                s.autoSelect,
            ) { save(s.copy(autoSelect = it)) }
            RowDivider()
            SToggleRow(Icons.Outlined.Home, "سایت‌های ایرانی مستقیم (داخل هسته)", "دامنه‌های .ir و IPهای ایران بدون تونل", s.iranDirect) { save(s.copy(iranDirect = it)) }
            RowDivider()
            SToggleRow(
                Icons.Outlined.GraphicEq, "نویز (WireGuard)",
                "بسته‌های بی‌معنی پیش از دست‌دادن WireGuard؛ کانفیگ‌های WireGuard روی mihomo اجرا می‌شوند",
                s.noise,
            ) { save(s.copy(noise = it)) }
        }
        SGroup("فرگمنت TLS", footer = "تکه‌تکه کردن ClientHello برای عبور از فیلتر SNI؛ روی کانفیگ‌های TLS روی TCP (نه Reality و نه QUIC).") {
            Column(Modifier.padding(12.dp)) {
                SSegmented(
                    listOf(V2Settings.FRAGMENT_OFF, V2Settings.FRAGMENT_TLS, V2Settings.FRAGMENT_RECORD, V2Settings.FRAGMENT_BOTH),
                    s.fragment,
                    label = { when (it) { V2Settings.FRAGMENT_TLS -> "TCP"; V2Settings.FRAGMENT_RECORD -> "Record"; V2Settings.FRAGMENT_BOTH -> "هر دو"; else -> "خاموش" } },
                ) { save(s.copy(fragment = it)) }
            }
        }
        SGroup("Mux", footer = "چند اتصال روی یک اتصال (sing-mux) برای VLESS، VMess، Trojan و Shadowsocks؛ سرور هم باید پشتیبانی کند.") {
            Column(Modifier.padding(12.dp)) {
                SSegmented(listOf(V2Settings.MUX_OFF) + V2Settings.MUX_PROTOCOLS, s.mux, label = { if (it == V2Settings.MUX_OFF) "خاموش" else it }) { save(s.copy(mux = it)) }
            }
            if (s.mux != V2Settings.MUX_OFF) {
                RowDivider(16.dp)
                SToggleRow(null, "Padding", "پر کردن بسته‌ها", s.muxPadding) { save(s.copy(muxPadding = it)) }
            }
        }
        CoreFieldEditor(
            EngineMode.V2, V2Settings.F_DNS,
            title = "DNS سفارشی",
            hint = "https://1.1.1.1/dns-query · tls://… · 8.8.8.8",
            footer = "برای پیدا کردن نشانی سرورها و ترافیک مستقیم. خالی: DNS خود گوشی.",
            validate = { if (V2Engine.dnsProblem(it)) "نشانی DNS معتبر نیست" else null },
        )
        CoreFieldEditor(
            EngineMode.V2, V2Settings.F_TEST_URL,
            title = "نشانی تست",
            hint = V2Settings.DEFAULT_TEST_URL,
            footer = "برای تست واقعی و انتخاب خودکار. خالی: پیش‌فرض.",
            validate = { if (!it.startsWith("http://") && !it.startsWith("https://")) "باید با http:// یا https:// شروع شود" else null },
        )
    }
}

private const val MAX_SHOWN = 150

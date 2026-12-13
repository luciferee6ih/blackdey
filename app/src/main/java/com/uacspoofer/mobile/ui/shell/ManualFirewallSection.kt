package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.firewall.EngineFirewallStore
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.FirewallOverrides
import com.uacspoofer.mobile.engine.pow.MasqueInputError
import com.uacspoofer.mobile.engine.pow.MasqueInputs
import com.uacspoofer.mobile.engine.pow.MasqueOperator
import com.uacspoofer.mobile.engine.pow.MasqueOverrideRuntime
import com.uacspoofer.mobile.engine.pow.MasqueOverrides
import com.uacspoofer.mobile.engine.pow.PowEngineStore

/**
 * «فایروال دستی» of one engine: a firewall domain (SNI) per operator and, where the engine can
 * take it, a fixed server address and port. Every empty box keeps the engine's own value; saved
 * values apply from the next connection. [FirewallEngine.MASQUE] reads and writes the WARP
 * settings, so WARP UAC and WARP → Psiphon share one setting as before.
 */
@Composable
internal fun ManualFirewallSection(engine: FirewallEngine) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val store = remember(context) { EngineFirewallStore.get(context) }
    val pow = remember(context) { PowEngineStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val powSettings by pow.settings.collectAsStateWithLifecycle()
    val saved: FirewallOverrides =
        if (engine == FirewallEngine.MASQUE) powSettings.validated().masqueOverrides else all[engine] ?: MasqueOverrides.DEFAULT

    var openSni by remember { mutableStateOf(false) }
    var openEndpoint by remember { mutableStateOf(false) }
    val detected = remember(openSni) { if (openSni) MasqueOverrideRuntime.detectOperator(context) else MasqueOperator.OTHER }
    val active = if (engine == FirewallEngine.MASQUE) MasqueOverrides.resolveOperator(saved.operator, powSettings.firewallProfile, detected)
        else MasqueOperator.fromId(saved.operator) ?: detected
    val drafts = remember(saved) { MasqueOperator.entries.associateWith { mutableStateOf(saved.sniFor(it)) } }
    var sniErrors by remember(saved) { mutableStateOf(emptySet<MasqueOperator>()) }
    var host by remember(saved) { mutableStateOf(saved.endpointHost) }
    var port by remember(saved) { mutableStateOf(if (saved.endpointPort > 0) saved.endpointPort.toString() else "") }
    var endpointError by remember(saved) { mutableStateOf<MasqueInputError?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    val anySni = MasqueOperator.entries.any { saved.sniFor(it).isNotEmpty() }
    val save: (FirewallOverrides) -> Unit = { next ->
        store.save(engine, next)
        note = "ذخیره شد. از اتصال بعدی اعمال می‌شود."
    }

    SGroup(title = "فایروال دستی", footer = "خانهٔ خالی یعنی پیش‌فرض موتور؛ چیزی از پیش پر نشده است.") {
        if (engine.sni) {
            SRow(
                icon = Icons.Outlined.Language,
                title = "دامنهٔ فایروال (SNI)",
                subtitle = if (anySni) "تنظیم دستی برای هر اپراتور" else "پیش‌فرض موتور",
                onClick = { openSni = !openSni },
            )
            if (openSni) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SText(sniHint(engine), size = 12.5.sp, color = sx.textDim, maxLines = 6)
                    SText("«سایر / پیش‌فرض» برای وای‌فای و اپراتورهای خالی هم استفاده می‌شود.", size = 12.5.sp, color = sx.textDim, maxLines = 4)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBox(Icons.Outlined.CellTower, size = 28.dp)
                        Spacer(Modifier.width(8.dp))
                        SText("اپراتور الان:", size = 13.sp, color = sx.textDim)
                        Spacer(Modifier.width(6.dp))
                        SText(operatorName(active), size = 13.sp, color = sx.accent)
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SChip("خودکار", selected = MasqueOperator.fromId(saved.operator) == null, onClick = { save(saved.copy(operator = MasqueOverrides.OPERATOR_AUTO)) })
                        MasqueOperator.entries.forEach { op ->
                            SChip(operatorName(op), selected = saved.operator == op.id, onClick = { save(saved.copy(operator = op.id)) })
                        }
                    }
                    MasqueOperator.entries.forEach { op ->
                        val draft = drafts.getValue(op)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SText(operatorName(op), size = 12.5.sp, color = if (op == active) sx.accent else sx.textDim)
                            if (op == active) STag("الان فعال")
                        }
                        SField(draft.value, { draft.value = it.take(253); sniErrors = sniErrors - op; note = null }, "پیش‌فرض موتور", ltr = true)
                        if (op in sniErrors) SText("یک دامنه مثل example.com بنویس (بدون http:// و بدون مسیر).", size = 12.sp, color = sx.bad, maxLines = 2)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SButton("ذخیره", onClick = {
                            val bad = MasqueOperator.entries.filter { MasqueInputs.sniError(drafts.getValue(it).value) != null }.toSet()
                            sniErrors = bad
                            if (bad.isEmpty()) {
                                var next = saved
                                MasqueOperator.entries.forEach { op -> next = next.withSni(op, MasqueInputs.normalizeSni(drafts.getValue(op).value).orEmpty()) }
                                save(next)
                            }
                        }, modifier = Modifier.weight(1f))
                        SButton("بازگشت به پیش‌فرض", onClick = {
                            MasqueOperator.entries.forEach { drafts.getValue(it).value = "" }
                            sniErrors = emptySet()
                            save(saved.withoutSnis())
                        }, primary = false, enabled = anySni || saved.operator != MasqueOverrides.OPERATOR_AUTO, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (engine.sni && engine.endpoint) RowDivider()
        if (engine.endpoint) {
            SRow(
                icon = Icons.Outlined.Dns,
                title = if (engine == FirewallEngine.DNSTT) "آدرس Resolver" else "آدرس و پورت سرور",
                subtitle = if (saved.hasEndpoint) "آدرس دستی تنظیم شده" else "پیش‌فرض موتور",
                onClick = { openEndpoint = !openEndpoint },
            )
            if (openEndpoint) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SText(endpointHint(engine), size = 12.5.sp, color = sx.textDim, maxLines = 6)
                    SText("آدرس (آی‌پی یا دامنه)", size = 12.5.sp, color = sx.textDim)
                    SField(host, { host = it.take(253); endpointError = null; note = null }, "پیش‌فرض موتور", ltr = true)
                    SText("پورت", size = 12.5.sp, color = sx.textDim)
                    SField(port, { port = it.filter { c -> c in '0'..'9' }.take(5); endpointError = null; note = null }, portPlaceholder(engine), ltr = true, number = true)
                    endpointError?.let { SText(endpointErrorText(it), size = 12.sp, color = sx.bad, maxLines = 2) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SButton("ذخیره", onClick = {
                            val problem = MasqueInputs.endpointError(host, port)
                            endpointError = problem
                            if (problem == null) {
                                save(saved.copy(endpointHost = MasqueInputs.normalizeHost(host).orEmpty(), endpointPort = MasqueInputs.parsePort(port) ?: 0))
                            }
                        }, modifier = Modifier.weight(1f))
                        SButton("بازگشت به پیش‌فرض", onClick = {
                            host = ""
                            port = ""
                            endpointError = null
                            save(saved.withoutEndpoint())
                        }, primary = false, enabled = saved.hasEndpoint || host.isNotEmpty() || port.isNotEmpty(), modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        note?.let {
            Column(Modifier.padding(horizontal = 14.dp)) {
                SText(it, size = 12.sp, color = sx.accent)
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

private fun operatorName(op: MasqueOperator): String = when (op) {
    MasqueOperator.IRANCELL -> "ایرانسل"
    MasqueOperator.MCI -> "همراه اول"
    MasqueOperator.RIGHTEL -> "رایتل"
    MasqueOperator.OTHER -> "سایر / پیش‌فرض"
}

private fun sniHint(engine: FirewallEngine): String = when (engine) {
    FirewallEngine.MASQUE -> "دامنه‌ای که WARP (MASQUE) به فایروال اپراتور نشان می‌دهد."
    FirewallEngine.DIRECT -> "دامنه‌ای که DIRECT در دست‌دادن TLS به فایروال اپراتور نشان می‌دهد."
    FirewallEngine.V2 -> "جای SNI همهٔ کانفیگ‌های TLS می‌نشیند. کانفیگ‌های REALITY دست نمی‌خورند."
    FirewallEngine.QUIC -> "جای SNI لینک‌های Hysteria2 و TUIC می‌نشیند."
    FirewallEngine.LANTERN -> "جای SNI خروجی‌های TLS کانفیگ lantern-box می‌نشیند. REALITY دست نمی‌خورد."
    FirewallEngine.SSTP -> "SNI اتصال SSTP؛ جای SNI صفحهٔ SSTP می‌نشیند."
    FirewallEngine.OPERA -> "SNI جعلی برای سرورهای Opera؛ جای SNI صفحهٔ Opera می‌نشیند."
    FirewallEngine.CLOUDFLARE -> "SNI اتصال VLESS به Worker؛ جای SNI صفحهٔ Cloudflare می‌نشیند."
    FirewallEngine.TOR -> "SNI پل‌های WebTunnel (servername). سرور پل باید این دامنه را بپذیرد."
    FirewallEngine.SNOWFLAKE -> "دامنهٔ پوششی (front) برای رسیدن به هماهنگ‌کنندهٔ Snowflake."
    FirewallEngine.DNSTT -> ""
}

private fun endpointHint(engine: FirewallEngine): String = when (engine) {
    FirewallEngine.MASQUE -> "یک آدرس ثابت برای MASQUE که هر بار اول امتحان می‌شود. اگر جواب ندهد، جستجوی عادی انجام می‌شود."
    FirewallEngine.V2 -> "همهٔ کانفیگ‌ها به این آدرس وصل می‌شوند (مثلاً آی‌پی تمیز CDN). پورت خالی یعنی پورت خود هر کانفیگ."
    FirewallEngine.QUIC -> "همهٔ لینک‌ها به این آدرس وصل می‌شوند. پورت خالی یعنی پورت خود لینک."
    FirewallEngine.LANTERN -> "همهٔ خروجی‌ها به این آدرس وصل می‌شوند. پورت خالی یعنی پورت خود کانفیگ."
    FirewallEngine.SSTP -> "به جای آدرس سرور انتخاب‌شده وصل می‌شود؛ نام کاربری و رمز همان می‌ماند."
    FirewallEngine.OPERA -> "به جای سروری که Opera می‌دهد، به این آدرس وصل می‌شود."
    FirewallEngine.CLOUDFLARE -> "تنها آی‌پی تمیز این اتصال می‌شود. پورت فقط اگر یکی از پورت‌های HTTPS کلودفلر باشد اعمال می‌شود."
    FirewallEngine.DNSTT -> "آدرس resolver؛ نوع آن (UDP، DoT یا DoH) همان تنظیم بالا می‌ماند."
    else -> ""
}

private fun portPlaceholder(engine: FirewallEngine): String = when (engine) {
    FirewallEngine.MASQUE, FirewallEngine.OPERA -> "پیش‌فرض: 443"
    FirewallEngine.DNSTT -> "پیش‌فرض: پورت معمول resolver"
    else -> "پیش‌فرض: پورت خود کانفیگ"
}

private fun endpointErrorText(error: MasqueInputError): String = when (error) {
    MasqueInputError.SNI_INVALID -> "یک دامنه مثل example.com بنویس (بدون http:// و بدون مسیر)."
    MasqueInputError.HOST_INVALID -> "یک آی‌پی یا یک دامنه بنویس."
    MasqueInputError.HOST_HAS_PORT -> "پورت را در خانه «پورت» بنویس، نه بعد از آدرس."
    MasqueInputError.PORT_INVALID -> "پورت باید عددی بین 1 تا 65535 باشد."
    MasqueInputError.PORT_WITHOUT_HOST -> "برای پورت دلخواه، آدرس را هم بنویس."
}

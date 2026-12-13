package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VpnKey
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
import com.uacspoofer.mobile.engine.cloudflare.CfAccountInfo
import com.uacspoofer.mobile.engine.cloudflare.CfConnectionType
import com.uacspoofer.mobile.engine.cloudflare.CfEngineSettings
import com.uacspoofer.mobile.engine.cloudflare.CfExitMode
import com.uacspoofer.mobile.engine.cloudflare.CfPhase
import com.uacspoofer.mobile.engine.cloudflare.CfStatusStore
import com.uacspoofer.mobile.engine.cloudflare.CfVlessVariant
import com.uacspoofer.mobile.engine.cloudflare.CfWarpRegistrar
import com.uacspoofer.mobile.engine.cloudflare.CfWarpVariant
import com.uacspoofer.mobile.engine.cloudflare.CfWorkerApi
import com.uacspoofer.mobile.engine.pow.PowRegions
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun CloudflarePage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val status by CfStatusStore.status.collectAsStateWithLifecycle()

    var saved by remember(context) { mutableStateOf(CfEngineSettings.load(context)) }
    var workerHost by remember { mutableStateOf(saved.workerHost) }
    var uuid by remember { mutableStateOf(saved.uuid) }
    var wsPath by remember { mutableStateOf(saved.wsPath) }
    var chainLink by remember { mutableStateOf(saved.chainProxyLink) }
    var message by remember { mutableStateOf<String?>(null) }

    // Optional worker deploy wizard state
    var showDeployWizard by remember { mutableStateOf(false) }
    var apiToken by remember(context) { mutableStateOf(CfEngineSettings.loadApiToken(context)) }
    var accounts by remember { mutableStateOf<List<CfAccountInfo>>(emptyList()) }
    var selectedAccount by remember { mutableStateOf<CfAccountInfo?>(null) }
    var busyDeploy by remember { mutableStateOf(false) }
    var busyWarp by remember { mutableStateOf(false) }

    fun persist(next: CfEngineSettings): Boolean {
        return runCatching {
            CfEngineSettings.save(context, next)
            saved = next
            true
        }.getOrElse {
            message = it.message ?: "ذخیره تنظیمات ناموفق بود"
            false
        }
    }

    fun pasteClipboard(): String {
        val cm = context.getSystemService(ClipboardManager::class.java)
        return runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty().trim()
    }

    fun importVlessLink(raw: String) {
        runCatching { CfEngineSettings.parseVlessLink(raw) }
            .onSuccess { parsed ->
                workerHost = parsed.host
                uuid = parsed.uuid
                wsPath = parsed.path
                val ports = if (parsed.port in CfEngineSettings.HTTPS_PORTS) listOf(parsed.port) else saved.ports
                persist(saved.copy(workerHost = parsed.host, uuid = parsed.uuid, wsPath = parsed.path, ports = ports, sni = parsed.sni?.takeIf { it != parsed.host }.orEmpty()))
                message = "لینک VLESS خوانده و ذخیره شد"
            }
            .onFailure { message = it.message ?: "لینک VLESS نامعتبر است" }
    }

    SubPage(title = "Cloudflare", onBack = onBack, subtitle = "VLESS روی HTTPS و WARP همراه با حالت خروج") {
        if (com.uacspoofer.mobile.engine.cloudflare.CfWarpOverVless.isOn(saved)) item(key = "via-warp") {
            SNote("این موتور الان برای گزینهٔ «WARP از روی VLESS ورکر خودتان» (تنظیمات WARP) به کار می‌رود. با انتخاب ردیف Cloudflare، تنظیمات قبلی خودش برمی‌گردد.")
        }
        // 1. Connection type
        item(key = "type") {
            SGroup("نوع اتصال") {
                Column(Modifier.padding(14.dp)) {
                    SSegmented(
                        options = CfConnectionType.entries,
                        selected = saved.connectionType,
                        label = { it.labelFa },
                    ) { nextType ->
                        persist(saved.copy(connectionType = nextType))
                    }
                }
            }
        }

        // 2. Type-specific settings
        if (saved.connectionType == CfConnectionType.VLESS) {
            item(key = "vless-variant") {
                SGroup("حالت VLESS") {
                    Column(Modifier.padding(14.dp)) {
                        SSegmented(
                            options = CfVlessVariant.entries,
                            selected = saved.vlessVariant,
                            label = { it.labelFa },
                        ) { v ->
                            persist(saved.copy(vlessVariant = v))
                        }
                    }
                }
            }

            item(key = "vless-config") {
                SGroup(
                    "مشخصات Worker",
                    footer = "آدرس Worker و UUID را وارد کنید، لینک vless:// بچسبانید، یا با ویزارد زیر روی حساب کلودفلر خود بسازید.",
                ) {
                    SRow(Icons.Outlined.ContentPaste, "چسباندن لینک vless://", "پر کردن خودکار آدرس، UUID و مسیر") {
                        val clip = pasteClipboard()
                        if (clip.isEmpty()) message = "کلیپ‌بورد خالی است" else importVlessLink(clip)
                    }
                    RowDivider()
                    Column(Modifier.padding(14.dp)) {
                        SText("آدرس Worker یا دامنه", size = 13.sp, color = sx.textDim)
                        Spacer(Modifier.height(6.dp))
                        SField(workerHost, { workerHost = it.take(160) }, "مثلاً my-worker.user.workers.dev", ltr = true)
                        Spacer(Modifier.height(10.dp))
                        SText("UUID", size = 13.sp, color = sx.textDim)
                        Spacer(Modifier.height(6.dp))
                        SField(uuid, { uuid = it.take(64) }, "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx", ltr = true, password = true)
                        Spacer(Modifier.height(10.dp))
                        SText("مسیر WebSocket (اختیاری)", size = 13.sp, color = sx.textDim)
                        Spacer(Modifier.height(6.dp))
                        SField(wsPath, { wsPath = it.take(80) }, "خالی یا مثلاً /ws", ltr = true)
                        Spacer(Modifier.height(12.dp))
                        SButton(
                            text = "ذخیره مشخصات",
                            onClick = {
                                if (persist(saved.copy(workerHost = workerHost.trim(), uuid = uuid.trim(), wsPath = wsPath.trim()))) {
                                    message = "مشخصات VLESS ذخیره شد"
                                }
                            },
                            primary = false,
                            icon = Icons.Outlined.Save,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item(key = "clean-ip-sni") {
                CfCleanIpSniSection(saved, ::persist) { message = it }
            }

            item(key = "deploy-wizard") {
                SGroup(
                    "ساخت خودکار Worker روی کلودفلر (اختیاری)",
                    footer = "توکن API فقط به‌صورت رمزنگاری‌شده روی همین گوشی ذخیره می‌شود و هرگز در لاگ ثبت نمی‌شود.",
                ) {
                    SRow(
                        icon = Icons.Outlined.CloudUpload,
                        title = if (showDeployWizard) "بستن ویزارد ساخت Worker" else "ساخت Worker با توکن کلودفلر",
                        subtitle = "استقرار خودکار اسکریپت VLESS روی حساب رایگان Cloudflare",
                    ) { showDeployWizard = !showDeployWizard }

                    if (showDeployWizard) {
                        RowDivider()
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SButton(
                                text = "۱) ساخت توکن در Cloudflare",
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(CfWorkerApi.tokenCreationUrl()))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                },
                                primary = false,
                                icon = Icons.Outlined.Key,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SField(
                                value = apiToken,
                                onChange = { apiToken = it.trim() },
                                placeholder = "۲) توکن API کلودفلر را اینجا بچسبانید",
                                ltr = true,
                                password = true,
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SButton(
                                    text = "چسباندن",
                                    onClick = { apiToken = pasteClipboard() },
                                    primary = false,
                                    modifier = Modifier.weight(1f),
                                )
                                SButton(
                                    text = if (busyDeploy) "در حال بررسی…" else "بررسی توکن",
                                    onClick = {
                                        if (busyDeploy) return@SButton
                                        busyDeploy = true
                                        message = "در حال بررسی توکن…"
                                        scope.launch {
                                            runCatching {
                                                val api = CfWorkerApi(apiToken)
                                                val list = api.accounts()
                                                if (list.isEmpty()) error("حساب کلودفلری برای این توکن پیدا نشد")
                                                CfEngineSettings.saveApiToken(context, apiToken)
                                                accounts = list
                                                selectedAccount = list.first()
                                            }.onSuccess {
                                                message = "${accounts.size} حساب پیدا شد؛ روی «ساخت و استقرار» بزنید"
                                            }.onFailure {
                                                message = it.message ?: "بررسی توکن ناموفق بود"
                                            }
                                            busyDeploy = false
                                        }
                                    },
                                    primary = false,
                                    enabled = !busyDeploy && apiToken.isNotBlank(),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (accounts.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    accounts.forEach { acc ->
                                        SChip(
                                            text = acc.name,
                                            selected = selectedAccount?.id == acc.id,
                                            onClick = { selectedAccount = acc },
                                        )
                                    }
                                }
                                SButton(
                                    text = if (busyDeploy) "در حال استقرار…" else "۳) ساخت و استقرار Worker",
                                    onClick = {
                                        val acc = selectedAccount ?: return@SButton
                                        if (busyDeploy) return@SButton
                                        busyDeploy = true
                                        message = "در حال استقرار Worker…"
                                        scope.launch {
                                            runCatching {
                                                CfWorkerApi(apiToken).deployNewWorker(context, acc.id)
                                            }.onSuccess { deployed ->
                                                workerHost = deployed.host
                                                uuid = deployed.uuid
                                                persist(saved.copy(workerHost = deployed.host, uuid = deployed.uuid))
                                                showDeployWizard = false
                                                message = "Worker ساخته شد: ${deployed.host}"
                                            }.onFailure {
                                                message = it.message ?: "استقرار Worker ناموفق بود"
                                            }
                                            busyDeploy = false
                                        }
                                    },
                                    primary = true,
                                    enabled = !busyDeploy,
                                    icon = Icons.Outlined.CloudUpload,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // WARP mode
            item(key = "warp-variant") {
                SGroup("حالت WARP") {
                    Column(Modifier.padding(14.dp)) {
                        SSegmented(
                            options = CfWarpVariant.entries,
                            selected = saved.warpVariant,
                            label = { it.labelFa },
                        ) { v ->
                            persist(saved.copy(warpVariant = v))
                        }
                    }
                }
            }

            item(key = "warp-account") {
                SGroup("حساب رایگان WARP") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SText(
                            text = if (saved.warpAccount != null) {
                                "حساب WARP آماده است (${saved.warpEndpoints.size} نقطه اتصال)"
                            } else {
                                "هنوز حساب WARP ثبت نشده است"
                            },
                            size = 13.5.sp,
                            color = if (saved.warpAccount != null) sx.good else sx.textDim,
                        )
                        SButton(
                            text = if (busyWarp) "در حال ثبت‌نام…" else if (saved.warpAccount != null) "ساخت حساب جدید WARP" else "ثبت‌نام رایگان WARP",
                            onClick = {
                                if (busyWarp) return@SButton
                                busyWarp = true
                                message = "در حال ثبت حساب رایگان WARP…"
                                scope.launch {
                                    runCatching { CfWarpRegistrar.register() }
                                        .onSuccess { reg ->
                                            persist(saved.copy(warpAccount = reg.account, warpEndpoints = reg.endpoints))
                                            message = "حساب WARP با موفقیت ثبت شد"
                                        }
                                        .onFailure { message = it.message ?: "ثبت‌نام WARP ناموفق بود" }
                                    busyWarp = false
                                }
                            },
                            primary = saved.warpAccount == null,
                            enabled = !busyWarp,
                            icon = Icons.Outlined.VpnKey,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item(key = "warp-endpoints") {
                CfWarpEndpointSection(saved, ::persist) { message = it }
            }
        }

        // 3. Exit mode (حالت خروج) — for both types
        item(key = "exit-mode") {
            SGroup("حالت خروج") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CfExitMode.entries.forEach { mode ->
                            SChip(
                                text = mode.labelFa,
                                selected = saved.exitMode == mode,
                                icon = Icons.Outlined.Shield,
                                onClick = { persist(saved.copy(exitMode = mode)) },
                            )
                        }
                    }

                    if (saved.exitMode == CfExitMode.PSIPHON || saved.exitMode == CfExitMode.TOR) {
                        SText("منطقه خروج", size = 13.sp, color = sx.textDim)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SChip(
                                text = "هر منطقه",
                                selected = saved.exitRegion.isEmpty(),
                                onClick = { persist(saved.copy(exitRegion = "")) },
                            )
                            CfEngineSettings.EXIT_REGIONS.forEach { code ->
                                val faName = PowRegions.name(code, Locale("fa")).ifBlank { code }
                                SChip(
                                    text = "$faName ($code)",
                                    selected = saved.exitRegion == code,
                                    onClick = { persist(saved.copy(exitRegion = code)) },
                                )
                            }
                        }
                    }

                    if (saved.exitMode == CfExitMode.CHAIN) {
                        SText("لینک پروکسی زنجیره‌ای (vless / vmess / trojan / ss / socks)", size = 13.sp, color = sx.textDim)
                        SField(
                            value = chainLink,
                            onChange = { chainLink = it },
                            placeholder = "vless://... یا socks://...",
                            ltr = true,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SButton(
                                text = "چسباندن",
                                onClick = { chainLink = pasteClipboard() },
                                primary = false,
                                icon = Icons.Outlined.ContentPaste,
                                modifier = Modifier.weight(1f),
                            )
                            SButton(
                                text = "ذخیره لینک",
                                onClick = {
                                    runCatching {
                                        val parsed = CfEngineSettings.parseChainLink(chainLink)
                                        require(parsed.canChainOver(saved.connectionType)) {
                                            "WireGuard روی VLESS Worker پشتیبانی نمی‌شود"
                                        }
                                    }.onSuccess {
                                        if (persist(saved.copy(chainProxyLink = chainLink.trim()))) {
                                            message = "پروکسی زنجیره‌ای ذخیره شد"
                                        }
                                    }.onFailure {
                                        message = it.message ?: "لینک زنجیره‌ای نامعتبر است"
                                    }
                                },
                                primary = false,
                                icon = Icons.Outlined.Link,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // 4. Connect
        item(key = "connect") {
            SGroup("اتصال") {
                Column(Modifier.padding(14.dp)) {
                    val ready = when (saved.connectionType) {
                        CfConnectionType.VLESS -> workerHost.isNotBlank() && CfEngineSettings.isValidUuid(uuid)
                        CfConnectionType.WARP -> saved.warpAccount != null
                    }
                    SButton(
                        text = "اتصال با Cloudflare",
                        onClick = {
                            val next = saved.copy(
                                workerHost = workerHost.trim(),
                                uuid = uuid.trim(),
                                wsPath = wsPath.trim(),
                                chainProxyLink = chainLink.trim(),
                            )
                            if (persist(next)) {
                                SelectionActions.apply(context, Target(EngineMode.CLOUDFLARE, next.exitRegion), onConnect)
                            }
                        },
                        primary = true,
                        enabled = ready,
                        icon = Icons.Outlined.Public,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "manual-fw") { ManualFirewallSection(com.uacspoofer.mobile.engine.firewall.FirewallEngine.CLOUDFLARE) }

        if (status.phase != CfPhase.IDLE && status.detail.isNotBlank()) {
            item(key = "status") {
                SNote(status.detail, tone = if (status.phase == CfPhase.FAILED) sx.bad else sx.accent)
            }
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
    }
}


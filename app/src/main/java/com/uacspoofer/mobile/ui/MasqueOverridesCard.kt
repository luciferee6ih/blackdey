package com.uacspoofer.mobile.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.engine.pow.MasqueInputError
import com.uacspoofer.mobile.engine.pow.MasqueInputs
import com.uacspoofer.mobile.engine.pow.MasqueOperator
import com.uacspoofer.mobile.engine.pow.MasqueOverrideRuntime
import com.uacspoofer.mobile.engine.pow.MasqueOverrides
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.engine.pow.sni.AetherCapabilities
import com.uacspoofer.mobile.ui.i18n.Text
import com.uacspoofer.mobile.ui.theme.UacColors

/**
 * MASQUE overrides on the WARP UAC settings page: a firewall domain (SNI) per operator and a
 * custom gateway address/port. Empty fields keep the built-in behaviour. Saved values apply
 * from the next connection.
 */
@Composable
internal fun MasqueOverridesCards(store: PowEngineStore, settings: PowEngineSettings, accent: Color) {
    MasqueFirewallCard(store, settings, accent)
    MasqueEndpointCard(store, settings, accent)
}

@Composable
private fun operatorName(op: MasqueOperator): String = when (op) {
    MasqueOperator.IRANCELL -> homeText("Irancell", "ایرانسل")
    MasqueOperator.MCI -> homeText("Hamrah Aval", "همراه اول")
    MasqueOperator.RIGHTEL -> homeText("Rightel", "رایتل")
    MasqueOperator.OTHER -> homeText("Other / default", "سایر / پیش‌فرض")
}

@Composable
private fun masqueErrorText(error: MasqueInputError): String = when (error) {
    MasqueInputError.SNI_INVALID -> homeText(
        "Enter a domain such as chatgpt.com (no http:// and no path).",
        "یک دامنه مثل chatgpt.com بنویس (بدون http:// و بدون مسیر).",
    )
    MasqueInputError.HOST_INVALID -> homeText(
        "Enter an IP address (such as 1.2.3.4) or a domain.",
        "یک آی‌پی (مثل 1.2.3.4) یا یک دامنه بنویس.",
    )
    MasqueInputError.HOST_HAS_PORT -> homeText(
        "Write the port in the Port box, not after the address.",
        "پورت را در خانه «پورت» بنویس، نه بعد از آدرس.",
    )
    MasqueInputError.PORT_INVALID -> homeText(
        "Port must be a number from 1 to 65535.",
        "پورت باید عددی بین 1 تا 65535 باشد.",
    )
    MasqueInputError.PORT_WITHOUT_HOST -> homeText(
        "A custom port needs an address too.",
        "برای پورت دلخواه، آدرس را هم بنویس.",
    )
}

@Composable
private fun MasqueFirewallCard(store: PowEngineStore, settings: PowEngineSettings, accent: Color) {
    val context = LocalContext.current
    val saved = settings.masqueOverrides
    var expanded by remember { mutableStateOf(false) }
    val detected = remember(expanded) { MasqueOverrideRuntime.detectOperator(context) }
    val active = MasqueOverrides.resolveOperator(saved.operator, settings.firewallProfile, detected)
    val coreReady = remember { AetherCapabilities.supportsConnectSni(context) }
    val drafts = remember(saved) {
        MasqueOperator.entries.associateWith { op -> mutableStateOf(saved.sniFor(op)) }
    }
    var errors by remember(saved) { mutableStateOf(emptyMap<MasqueOperator, MasqueInputError>()) }
    var savedNote by remember { mutableStateOf(false) }

    val activeSni = saved.firewallSniFor(active)
    val summary = if (activeSni == null) {
        homeText("Built-in default", "پیش‌فرض برنامه")
    } else {
        operatorName(active) + ": " + homeLtr(activeSni)
    }
    val operatorChoices = listOf(
        PowMenuChoice(
            MasqueOverrides.OPERATOR_AUTO,
            homeText("Automatic", "خودکار"),
            homeText("From the SIM and network. Found: ", "از روی سیم‌کارت و شبکه. تشخیص: ") + operatorName(detected),
        ),
    ) + MasqueOperator.entries.map { op ->
        PowMenuChoice(op.id, operatorName(op), homeText("Always use this operator's domain.", "همیشه دامنه همین اپراتور."))
    }

    MasqueSection(
        icon = Icons.Outlined.Language,
        title = homeText("Firewall domain (SNI)", "دامنه فایروال (SNI)"),
        subtitle = summary,
        expanded = expanded,
        accent = accent,
        onToggle = { expanded = !expanded },
    ) {
        PowPickerRow(
            icon = Icons.Outlined.CellTower,
            label = homeText("Operator", "اپراتور"),
            subtitle = homeText("Now: ", "الان: ") + operatorName(active),
            sheetTitle = homeText("Which operator's domain", "دامنه کدام اپراتور"),
            choices = operatorChoices,
            selectedId = saved.operator,
            accent = accent,
            onSelect = { store.save(settings.copy(masqueOverrides = saved.copy(operator = it))) },
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PowHint(
                homeText(
                    "The domain MASQUE shows to your operator's firewall. For example chatgpt.com on Irancell and grok.com on Hamrah Aval. Leave a box empty to use the built-in default; \"Other / default\" also covers any empty operator.",
                    "دامنه‌ای که MASQUE به فایروال اپراتور نشان می‌دهد. مثلاً ایرانسل chatgpt.com و همراه اول grok.com. خانه خالی یعنی پیش‌فرض برنامه؛ «سایر / پیش‌فرض» برای اپراتورهای خالی هم استفاده می‌شود.",
                ),
            )
            if (!coreReady) {
                PowHint(
                    homeText(
                        "This engine build does not accept a custom domain yet; the built-in domain is used until the engine is updated. The address and port below still work.",
                        "نسخه فعلی موتور هنوز دامنه دلخواه را نمی‌پذیرد و تا به‌روزرسانی موتور، دامنه پیش‌فرض استفاده می‌شود. آدرس و پورت پایین کار می‌کند.",
                    ),
                    color = UacColors.ErrorRed,
                )
            }
            MasqueOperator.entries.forEach { op ->
                val draft = drafts.getValue(op)
                val isActive = op == active
                MasqueField(
                    value = draft.value,
                    onValueChange = {
                        draft.value = it.take(253)
                        errors = errors - op
                        savedNote = false
                    },
                    label = operatorName(op) + if (isActive) homeText(" · in use now", " · الان فعال") else "",
                    placeholder = homeText("Built-in default", "پیش‌فرض برنامه"),
                    keyboardType = KeyboardType.Uri,
                    error = errors[op]?.let { masqueErrorText(it) },
                    accent = accent,
                )
            }
            if (savedNote) PowHint(homeText("Saved. Applies from the next connection.", "ذخیره شد. از اتصال بعدی اعمال می‌شود."), color = UacColors.ConnectedGreen)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PowButton(
                    text = homeText("Save", "ذخیره"),
                    enabled = true,
                    accent = accent,
                    filled = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val found = MasqueOperator.entries.mapNotNull { op ->
                            MasqueInputs.sniError(drafts.getValue(op).value)?.let { op to it }
                        }.toMap()
                        errors = found
                        if (found.isEmpty()) {
                            var next = saved
                            MasqueOperator.entries.forEach { op ->
                                next = next.withSni(op, MasqueInputs.normalizeSni(drafts.getValue(op).value).orEmpty())
                            }
                            store.save(settings.copy(masqueOverrides = next))
                            savedNote = true
                        }
                    },
                )
                PowButton(
                    text = homeText("Reset to default", "بازگشت به پیش‌فرض"),
                    enabled = saved.operator != MasqueOverrides.OPERATOR_AUTO ||
                        MasqueOperator.entries.any { saved.sniFor(it).isNotEmpty() || drafts.getValue(it).value.isNotEmpty() },
                    accent = accent,
                    filled = false,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        MasqueOperator.entries.forEach { drafts.getValue(it).value = "" }
                        errors = emptyMap()
                        savedNote = false
                        store.save(settings.copy(masqueOverrides = saved.withoutSnis()))
                    },
                )
            }
        }
    }
}

@Composable
private fun MasqueEndpointCard(store: PowEngineStore, settings: PowEngineSettings, accent: Color) {
    val saved = settings.masqueOverrides
    var expanded by remember { mutableStateOf(false) }
    var host by remember(saved) { mutableStateOf(saved.endpointHost) }
    var port by remember(saved) { mutableStateOf(if (saved.endpointPort > 0) saved.endpointPort.toString() else "") }
    var error by remember(saved) { mutableStateOf<MasqueInputError?>(null) }
    var savedNote by remember { mutableStateOf(false) }
    val summary = if (saved.hasEndpoint) {
        homeLtr(MasqueOverrides.peerLiteral(saved.endpointHost, saved.effectivePort))
    } else {
        homeText("Built-in default (automatic search)", "پیش‌فرض برنامه (جستجوی خودکار)")
    }

    MasqueSection(
        icon = Icons.Outlined.Dns,
        title = homeText("Server address and port", "آدرس و پورت سرور"),
        subtitle = summary,
        expanded = expanded,
        accent = accent,
        onToggle = { expanded = !expanded },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PowHint(
                homeText(
                    "A fixed MASQUE address, tried first on every connection. Empty uses the built-in search. If the address does not answer, the normal search runs on its own.",
                    "یک آدرس ثابت برای MASQUE که هر بار اول امتحان می‌شود. خالی یعنی جستجوی خودکار برنامه. اگر آدرس جواب ندهد، جستجوی عادی خودش انجام می‌شود.",
                ),
            )
            MasqueField(
                value = host,
                onValueChange = {
                    host = it.take(253)
                    error = null
                    savedNote = false
                },
                label = homeText("Address (IP or domain)", "آدرس (آی‌پی یا دامنه)"),
                placeholder = homeText("Built-in default", "پیش‌فرض برنامه"),
                keyboardType = KeyboardType.Uri,
                error = error?.takeIf { it != MasqueInputError.PORT_INVALID && it != MasqueInputError.PORT_WITHOUT_HOST }
                    ?.let { masqueErrorText(it) },
                accent = accent,
            )
            MasqueField(
                value = port,
                onValueChange = {
                    port = it.filter { ch -> ch in '0'..'9' }.take(5)
                    error = null
                    savedNote = false
                },
                label = homeText("Port", "پورت"),
                placeholder = homeText("Default: 443", "پیش‌فرض: 443"),
                keyboardType = KeyboardType.Number,
                error = error?.takeIf { it == MasqueInputError.PORT_INVALID || it == MasqueInputError.PORT_WITHOUT_HOST }
                    ?.let { masqueErrorText(it) },
                accent = accent,
            )
            if (savedNote) PowHint(homeText("Saved. Applies from the next connection.", "ذخیره شد. از اتصال بعدی اعمال می‌شود."), color = UacColors.ConnectedGreen)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PowButton(
                    text = homeText("Save", "ذخیره"),
                    enabled = true,
                    accent = accent,
                    filled = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val problem = MasqueInputs.endpointError(host, port)
                        error = problem
                        if (problem == null) {
                            val next = saved.copy(
                                endpointHost = MasqueInputs.normalizeHost(host).orEmpty(),
                                endpointPort = MasqueInputs.parsePort(port) ?: 0,
                            )
                            store.save(settings.copy(masqueOverrides = next))
                            savedNote = true
                        }
                    },
                )
                PowButton(
                    text = homeText("Reset to default", "بازگشت به پیش‌فرض"),
                    enabled = saved.hasEndpoint || host.isNotEmpty() || port.isNotEmpty(),
                    accent = accent,
                    filled = false,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        host = ""
                        port = ""
                        error = null
                        savedNote = false
                        store.save(settings.copy(masqueOverrides = saved.withoutEndpoint()))
                    },
                )
            }
        }
    }
}

/** Collapsible card in the same look as the advanced-settings card. */
@Composable
private fun MasqueSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    accent: Color,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(260),
        label = "masqueSectionChevron",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PowShape)
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, if (expanded) accent.copy(alpha = 0.35f) else UacColors.Divider.copy(alpha = 0.45f), PowShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onToggle)
                .padding(horizontal = PowPad, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PowGap),
        ) {
            PowIconTile(icon, accent)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = UacColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    homeLatinDigits(subtitle),
                    color = UacColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = if (expanded) accent else UacColors.TextSecondary,
                modifier = Modifier
                    .size(22.dp)
                    .rotate(chevron),
            )
        }
        PowExpandBody(visible = expanded) { content() }
    }
}

/** One-line text box; values are technical, so typing stays left to right. */
@Composable
private fun MasqueField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType,
    error: String?,
    accent: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = error != null,
            label = { Text(label) },
            placeholder = { Text(placeholder) },
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                cursorColor = accent,
                focusedLabelColor = accent,
            ),
        )
        if (error != null) {
            Text(
                error,
                color = UacColors.ErrorRed,
                fontSize = PowHintSize,
                lineHeight = PowHintLine,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

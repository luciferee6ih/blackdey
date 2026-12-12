package com.uacspoofer.mobile.ui.shell

import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourTarget
import kotlinx.coroutines.launch

import androidx.compose.material.icons.outlined.Delete

import androidx.compose.material.icons.outlined.Image

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.outlined.CheckCircle
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * «شخصی‌سازی»: everything about the look in one place, applied live (each change goes to
 * ShellPrefsStore and the whole UI recomposes from it). Rewritten from the old app's screen:
 * design, language, appearance, main colour (swatches + a custom colour), corner radius,
 * corners, text size, compact mode, the connect button, the top of home, home cards (show, hide,
 * reorder), the app icon, the splash logo, the bottom bar, animations, and reset.
 */
@Composable
fun PersonalizeScreen(onBack: () -> Unit, contentPadding: PaddingValues) {
    // Owner 2026-12-11: this page wears design 2's look (palette, frosted cards, pill controls)
    // in both designs, light and dark; the accent stays the one the user really has.
    val context = LocalContext.current
    val store = remember(context) { ShellPrefsStore.get(context) }
    val prefs by store.prefsFlow.collectAsStateWithLifecycle()
    val outer = LocalSx.current
    val look = remember(outer, prefs) { outer.personalizeLook(prefs) }
    CompositionLocalProvider(LocalSx provides look) {
        Box(Modifier.fillMaxSize().background(look.bgTop)) {
            PersonalizeBody(onBack, contentPadding)
        }
    }
}

@Composable
private fun PersonalizeBody(onBack: () -> Unit, contentPadding: PaddingValues) {
    val heroContext = LocalContext.current
    val heroScope = androidx.compose.runtime.rememberCoroutineScope()
    val pickHero = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) heroScope.launch {
            if (HeroImageStore.setFromUri(heroContext, uri)) ShellPrefsStore.get(heroContext).update { it.copy(hero = HeroStyle.IMAGE) }
        }
    }
    val pickLogo = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) heroScope.launch {
            if (LogoStore.setFromUri(heroContext, uri)) ShellPrefsStore.get(heroContext).update { it.copy(logo = LogoChoice.CUSTOM) }
        }
    }
    val context = LocalContext.current
    val sx = LocalSx.current
    val store = remember(context) { ShellPrefsStore.get(context) }
    val p by store.prefsFlow.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    val enter = rememberEnterClock()
    val mono = p.skin == Skin.MONO

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIconButtonFlat(Icons.AutoMirrored.Outlined.ArrowBack, onBack, description = "بازگشت")
                Spacer(Modifier.width(8.dp))
                SText("شخصی‌سازی", size = 21.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
        }
        item(key = "preview") {
            Row(Modifier.fillMaxWidth().enterStagger(0, enter).d2Frost(sx, highlight = true).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniPower(p.button, true, 60.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    SText("پیش‌نمایش زنده", size = 16.sp, weight = FontWeight.Bold)
                    SText(p.design.fa, size = 12.5.sp, color = sx.textDim)
                    SText(
                        listOf(skinLabel(p.skin), accentName(p.accent, p.design), "دکمه", p.button.fa).map { com.uacspoofer.mobile.ui.i18n.I18n.tr(it) }
                            .let { (a, b, c, d) -> "$a · $b · $c $d" },
                        size = 12.5.sp, color = sx.textDim,
                    )
                }
            }
        }

        // ---- design
        item(key = "design-t") { SectionTitle("طراحی") }
        item(key = "design") {
            Row(Modifier.fillMaxWidth().tourTarget(TourIds.DESIGN_PICKER).enterStagger(1, enter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UiDesign.entries.forEach { d ->
                    DesignOption(d, d == p.design, Modifier.weight(1f)) { store.update { it.copy(design = d) } }
                }
            }
        }

        // ---- language
        item(key = "lang-t") { SectionTitle("زبان / Language") }
        item(key = "lang") {
            val langStore = remember(heroContext) { com.uacspoofer.mobile.ui.LanguageStore.get(heroContext) }
            val lang by langStore.language.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxWidth().d2Frost(sx).padding(12.dp)) {
                D2Segmented(
                    options = com.uacspoofer.mobile.ui.DrawerLanguage.entries.toList(),
                    selected = lang,
                    label = { if (it == com.uacspoofer.mobile.ui.DrawerLanguage.ENGLISH) "English" else "فارسی" },
                ) { langStore.set(it) }
            }
        }

        // ---- appearance
        item(key = "skin-t") { SectionTitle("حالت نمایش") }
        item(key = "skin") {
            Row(Modifier.fillMaxWidth().d2Frost(sx).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Skin.entries.forEach { s ->
                    val on = s == p.skin
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).sxClick { store.update { it.copy(skin = s) } }.padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.selectPop(on)) { SkinSwatch(s, on) }
                        Spacer(Modifier.height(6.dp))
                        SText(skinLabel(s), size = 11.5.sp, color = if (on) sx.accent else sx.textDim, weight = if (on) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }

        // ---- main colour
        item(key = "accent-t") {
            SectionTitle("رنگ اصلی") { SText(accentName(p.accent, p.design), size = 12.5.sp, color = sx.textDim) }
        }
        item(key = "accent") {
            Column(Modifier.fillMaxWidth().d2Frost(sx).graphicsLayer { alpha = if (mono) 0.4f else 1f }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    ShellPrefs.ACCENTS.forEach { a ->
                        val on = a == p.accent
                        // Design 2 replaces the default accent with its violet; show the colour the user really gets.
                        val shown = if (a == ShellPrefs.DEFAULT_ACCENT && p.design == UiDesign.CLASSIC) CLASSIC_VIOLET else Color(a)
                        Box(
                            Modifier.size(34.dp).selectPop(on)
                                .border(2.dp, if (on) shown else Color.Transparent, CircleShape)
                                .padding(4.dp).clip(CircleShape).background(shown)
                                .then(if (mono) Modifier else Modifier.sxClick { store.update { it.copy(accent = a) } }),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(Icons.Outlined.Check, null, tint = Color.White, modifier = Modifier.size(15.dp).popIn()) }
                    }
                }
                DividerLine(Modifier.padding(horizontal = 14.dp))
                CustomColorPicker(
                    current = Color(p.accent).takeIf { p.accent !in ShellPrefs.ACCENTS },
                    enabled = !mono,
                ) { c -> store.update { it.copy(accent = c.toArgb().toLong() and 0xFFFFFFFFL) } }
            }
        }
        if (mono) item(key = "accent-note") {
            SText("در حالت سیاه‌وسفید رنگ اصلی استفاده نمی‌شود.", size = 12.sp, color = sx.textFaint, modifier = Modifier.padding(horizontal = 8.dp))
        }

        // ---- surfaces and text
        item(key = "surf-t") { SectionTitle("سطح‌ها و متن") }
        item(key = "surf") {
            Column(Modifier.fillMaxWidth().d2Frost(sx).padding(14.dp)) {
                SliderRow("گردی گوشه‌ها", "${p.radius} dp", p.radius.toFloat(), 0f..28f, "0", "28") { v -> store.update { it.copy(radius = v.roundToInt()) } }
                DividerLine(Modifier.padding(vertical = 12.dp))
                SText("اندازه‌ی متن", size = 15.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(sx.surfaceHigh.copy(alpha = if (sx.light) 0.9f else 0.75f)).padding(4.dp)) {
                    listOf("کوچک", "عادی", "بزرگ", "خیلی بزرگ").forEachIndexed { i, label ->
                        val on = p.textStep == i
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                                .background(if (on) (if (sx.light) Color.White else sx.accent.copy(alpha = 0.16f)) else Color.Transparent)
                                .sxClick { store.update { it.copy(textStep = i) } }.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            SText(if (com.uacspoofer.mobile.ui.i18n.I18n.english) "A" else "آ", size = (13 + i * 3).sp, color = if (on) sx.accent else sx.textDim, weight = FontWeight.Bold)
                            SText(label, size = 11.sp, color = if (on) sx.accent else sx.textDim)
                        }
                    }
                }
                DividerLine(Modifier.padding(vertical = 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBox(Icons.Outlined.UnfoldLess, size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        SText("حالت فشرده", size = 15.sp, weight = FontWeight.SemiBold)
                        SText("فاصله‌های کمتر و کارت‌های کوچک‌تر", size = 12.sp, color = sx.textDim)
                    }
                    SToggle(p.compact, { v -> store.update { it.copy(compact = v) } })
                }
            }
        }

        // ---- connect button
        item(key = "btn-t") { SectionTitle("ظاهر دکمه اتصال") }
        item(key = "btn") {
            Row(Modifier.fillMaxWidth().d2Frost(sx).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ButtonStyle.entries.forEach { b ->
                    val on = b == p.button
                    OptionTile(on, Modifier.weight(1f), { store.update { it.copy(button = b) } }) {
                        MiniPower(b, b == ButtonStyle.FILLED || b == ButtonStyle.SOFT, 42.dp)
                        Spacer(Modifier.height(6.dp))
                        SText(b.fa, size = 12.5.sp, color = if (on) sx.accent else sx.textDim, weight = if (on) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }

        // ---- top of home
        item(key = "hero-t") { SectionTitle("ظاهر بالای صفحه") }
        item(key = "hero") {
            // Design 2 draws its own dome; only "dome" or a photo applies there.
            val classic = p.design == UiDesign.CLASSIC
            val heroOptions = if (classic) listOf(HeroStyle.ARCS, HeroStyle.IMAGE) else HeroStyle.entries
            Row(Modifier.fillMaxWidth().d2Frost(sx).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                heroOptions.forEach { h ->
                    val on = if (classic) (h == HeroStyle.IMAGE) == (p.hero == HeroStyle.IMAGE) else h == p.hero
                    OptionTile(on, Modifier.weight(1f), {
                        if (h == HeroStyle.IMAGE && !HeroImageStore.hasImage(context)) {
                            pickHero.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                        } else store.update { it.copy(hero = h) }
                    }) {
                        if (classic && h != HeroStyle.IMAGE) {
                            Canvas(Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(9.dp))) {
                                drawRect(sx.surfaceHigh)
                                val c = androidx.compose.ui.geometry.Offset(size.width / 2, size.height * 1.05f)
                                drawCircle(sx.accent.copy(alpha = 0.18f), size.width * 0.55f, c)
                                drawCircle(sx.accent.copy(alpha = 0.30f), size.width * 0.38f, c)
                                drawCircle(sx.accent, size.width * 0.16f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                            }
                        } else if (classic) {
                            // Photo slot in the design's own colours (the arcs art is design 1's).
                            Box(
                                Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(9.dp)).background(sx.surfaceHigh),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Image, null, tint = sx.textDim, modifier = Modifier.size(20.dp)) }
                        } else {
                            CompositionLocalProvider(LocalSx provides sx.copy(hero = h)) {
                                HeroArcs(com.uacspoofer.mobile.core.ConnectionState.CONNECTED, Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(9.dp)))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        SText(if (classic && h != HeroStyle.IMAGE) "گنبد" else h.fa, size = 12.sp, color = if (on) sx.accent else sx.textDim, weight = if (on) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        if (p.hero == HeroStyle.IMAGE) item(key = "hero-img") {
            SGroup(footer = "عکس کوچک و بهینه ذخیره می‌شود و روی باتری اثری ندارد. با لمس عکس بالای صفحه‌ی اصلی هم به این صفحه می‌آیید.") {
                SRow(Icons.Outlined.Image, "انتخاب عکس از گالری", "عکس بالای صفحه‌ی اصلی") {
                    pickHero.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                RowDivider()
                SRow(Icons.Outlined.Delete, "حذف عکس", if (p.design == UiDesign.CLASSIC) "برگشت به گنبد" else "برگشت به سه کمان") {
                    HeroImageStore.clear(context)
                    store.update { it.copy(hero = HeroStyle.ARCS) }
                }
            }
        }

        // ---- home cards
        item(key = "cards-t") {
            SectionTitle("کارت‌های صفحه خانه") {
                SText("${p.cards.size - p.hidden.size} از ${p.cards.size} فعال", size = 12.5.sp, color = sx.textDim)
            }
        }
        item(key = "cards") {
            Column(Modifier.fillMaxWidth().d2Frost(sx)) {
                p.cards.forEachIndexed { i, card ->
                    if (i > 0) DividerLine(Modifier.padding(start = 14.dp))
                    val visible = card !in p.hidden
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SText(card.fa, size = 14.5.sp, color = if (visible) sx.text else sx.textFaint, modifier = Modifier.weight(1f))
                        ArrowButton(Icons.Outlined.KeyboardArrowUp, "بالا", i > 0) { store.update { it.copy(cards = it.cards.move(i, i - 1)) } }
                        ArrowButton(Icons.Outlined.KeyboardArrowDown, "پایین", i < p.cards.lastIndex) { store.update { it.copy(cards = it.cards.move(i, i + 1)) } }
                        Spacer(Modifier.width(6.dp))
                        SToggle(visible, { on -> store.update { it.copy(hidden = if (on) it.hidden - card else it.hidden + card) } })
                    }
                }
            }
        }
        item(key = "cards-f") {
            SText("با کلید هر کارت را پنهان یا نمایان کنید و با فلش‌ها ترتیبشان را عوض کنید.", size = 12.sp, color = sx.textFaint, maxLines = 3, modifier = Modifier.padding(horizontal = 8.dp))
        }

        // ---- app icon
        item(key = "icon-t") { SectionTitle("آیکون برنامه") }
        item(key = "icon") {
            AppIconGrid(frosted = true)
        }
        item(key = "icon-f") {
            SText("آیکون تازه بعد از بستن برنامه روی صفحه‌ی گوشی نشان داده می‌شود.", size = 12.sp, color = sx.textFaint, maxLines = 2, modifier = Modifier.padding(horizontal = 8.dp))
        }

        // ---- splash logo
        item(key = "logo-t") { SectionTitle("لوگوی شروع برنامه") }
        item(key = "logo") {
            val customLogo by LogoStore.image.collectAsStateWithLifecycle()
            androidx.compose.runtime.LaunchedEffect(p.logo) {
                if (p.logo == LogoChoice.CUSTOM) LogoStore.ensureLoaded(context)
            }
            Column(Modifier.fillMaxWidth().d2Frost(sx).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LogoChoice.entries.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { choice ->
                            val on = choice == p.logo
                            OptionTile(on, Modifier.weight(1f), {
                                if (choice == LogoChoice.CUSTOM && !LogoStore.hasImage(context)) {
                                    pickLogo.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                                } else {
                                    store.update { it.copy(logo = choice) }
                                }
                            }) {
                                val art = rememberAppIconBitmap(choice.iconFor(p.appIcon), 120)
                                if (choice == LogoChoice.CUSTOM && customLogo == null) {
                                    // Nothing picked yet: an empty slot that says "add a picture".
                                    Box(
                                        Modifier.size(40.dp).clip(CircleShape).border(1.5.dp, sx.stroke, CircleShape)
                                            .background(sx.surfaceHigh.copy(alpha = 0.6f)),
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Outlined.Image, null, tint = sx.textDim, modifier = Modifier.size(20.dp)) }
                                } else {
                                    val image = if (choice == LogoChoice.CUSTOM) customLogo else art
                                    Canvas(Modifier.size(40.dp)) {
                                        drawChosenLogo(image, center, size.minDimension * 0.48f, sx.accent, sx.onAccent)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                SText(choice.fa, size = 11.5.sp, color = if (on) sx.accent else sx.textDim, weight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        item(key = "logo-f") {
            SText(
                if (p.logo == LogoChoice.FOLLOW_APP) "لوگوی شروع همان آیکونی است که برای برنامه انتخاب کرده‌اید." else "لوگوی شروع برنامه، جدا از آیکون روی صفحهٔ گوشی.",
                size = 12.sp, color = sx.textFaint, maxLines = 2, modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (p.logo == LogoChoice.CUSTOM) item(key = "logo-img") {
            SGroup {
                SRow(Icons.Outlined.Image, "انتخاب لوگو از گالری", "تصویر دایره‌ای در شروع برنامه") {
                    pickLogo.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                RowDivider()
                SRow(Icons.Outlined.Delete, "حذف لوگوی سفارشی", "برگشت به آیکون برنامه") {
                    LogoStore.clear(context)
                    store.update { it.copy(logo = LogoChoice.FOLLOW_APP) }
                }
            }
        }

        // ---- bottom bar (default design; design 2 always floats its glass pill)
        if (p.design == UiDesign.BLACKDEY) {
            item(key = "glass-t") { SectionTitle("نوار پایین") }
            item(key = "glass") {
                Column(Modifier.fillMaxWidth().d2Frost(sx).padding(12.dp)) {
                    D2Segmented(GlassStyle.entries, p.glassStyle, { it.fa }) { g ->
                        store.update { it.copy(glassStyle = g) }
                    }
                }
            }
        }

        // ---- animations
        item(key = "anim-t") { SectionTitle("انیمیشن‌ها") }
        item(key = "anim") {
            val systemOff = remember(context) { systemAnimationsOff(context) }
            Column(Modifier.fillMaxWidth().d2Frost(sx).padding(12.dp)) {
                D2Segmented(AnimLevel.entries, p.anim, { it.fa }) { a -> store.update { it.copy(anim = a) } }
                Spacer(Modifier.height(8.dp))
                SText(
                    if (systemOff) "انیمیشن‌های گوشی در تنظیمات اندروید خاموش است؛ بلک دی هم بدون انیمیشن نشان داده می‌شود."
                    else "در گوشی‌های ضعیف‌تر «کم» یا «خاموش» برنامه را روان‌تر می‌کند و باتری کمتری مصرف می‌شود. در حالت‌های کم‌مصرف باتری، انیمیشن‌ها خودکار کم یا خاموش می‌شوند.",
                    size = 12.sp, color = if (systemOff) sx.warn else sx.textDim, maxLines = 4,
                )
                DividerLine(Modifier.padding(vertical = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SText("انیمیشن نقشه", size = 15.sp, weight = FontWeight.SemiBold)
                        SText(
                            when (sx.anim) {
                                AnimLevel.FULL -> "حرکت نرم تا کشور خروجی و نقطه‌ی تپنده"
                                AnimLevel.REDUCED -> "حالت کم‌مصرف: فقط یک حرکت، بدون تپش"
                                AnimLevel.OFF -> "حالت فوق‌کم‌مصرف: نقشه ثابت است"
                            },
                            size = 12.sp, color = sx.textDim, maxLines = 2,
                        )
                    }
                    SToggle(p.mapAnim, { v -> store.update { it.copy(mapAnim = v) } }, enabled = sx.anim != AnimLevel.OFF)
                }
            }
        }

        // ---- reset
        item(key = "reset") {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(50)).sxClick { confirmReset = true }.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Restore, null, tint = sx.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    SText("بازگشت به پیش‌فرض", size = 15.sp, weight = FontWeight.SemiBold, color = sx.accent)
                }
            }
        }
    }
    if (confirmReset) {
        SConfirmDialog(
            title = "بازگشت به پیش‌فرض",
            text = "رنگ‌ها، حالت نمایش، اندازه‌ها، دکمه، کارت‌های خانه و انیمیشن‌ها به حالت اول برمی‌گردند. طرح، زبان و آیکون برنامه تغییر نمی‌کنند.",
            confirm = "بازگشت به پیش‌فرض",
            onConfirm = { confirmReset = false; store.reset() },
            onDismiss = { confirmReset = false },
        )
    }
}

/** A selectable tile inside an option row (button style, hero, logo). */
@Composable
private fun OptionTile(selected: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val sx = LocalSx.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        modifier.pressScale(press, 0.94f).clip(RoundedCornerShape(18.dp))
            .background(if (selected) sx.accent.copy(alpha = 0.14f) else sx.surfaceHigh.copy(alpha = if (sx.light) 0.7f else 0.5f))
            .border(1.5.dp, if (selected) sx.accent else Color.Transparent, RoundedCornerShape(18.dp))
            .sxClick(press, onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun ArrowButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val sx = LocalSx.current
    Box(
        Modifier.size(36.dp).clip(CircleShape).then(if (enabled) Modifier.sxClick(onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, com.uacspoofer.mobile.ui.i18n.I18n.tr(description), tint = if (enabled) sx.text else sx.textFaint.copy(alpha = 0.35f), modifier = Modifier.size(22.dp))
    }
}

/** One of the two designs, with a small drawing of its home screen. */
@Composable
private fun DesignOption(design: UiDesign, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val sx = LocalSx.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        modifier
            .pressScale(press)
            .d2Frost(sx, highlight = selected)
            .sxClick(press, onClick)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DesignThumb(design, Modifier.size(width = 72.dp, height = 118.dp))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Icon(Icons.Outlined.CheckCircle, null, tint = sx.accent, modifier = Modifier.size(16.dp).popIn())
                Spacer(Modifier.width(4.dp))
            }
            SText(design.fa, size = 13.sp, weight = FontWeight.Bold, color = if (selected) sx.accent else sx.text)
        }
        SText(
            if (design == UiDesign.BLACKDEY) "سه کمان و نوار صاف" else "گنبد، حلقه و نوار شناور",
            size = 11.5.sp, color = sx.textDim,
        )
    }
}

@Composable
private fun DesignThumb(design: UiDesign, modifier: Modifier) {
    val sx = LocalSx.current
    val page = if (sx.light) Color(0xFFF4F3EE) else Color(0xFF14232B)
    val card = if (sx.light) Color.White else Color(0xFF1C2F38)
    val line = if (sx.light) Color(0xFFDAD9D2) else Color(0xFF34505C)
    val accent = sx.accent
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, sx.stroke, RoundedCornerShape(12.dp))) {
        val w = size.width
        val h = size.height
        drawRect(page)
        val btnY = h * 0.30f
        if (design == UiDesign.BLACKDEY) {
            drawRect(if (sx.light) Color(0xFFD9E85A) else Color(0xFF23503F), size = androidx.compose.ui.geometry.Size(w, btnY))
            drawCircle(if (sx.light) Color(0xFFC7DC3E) else Color(0xFF2A6550), w * 0.62f, androidx.compose.ui.geometry.Offset(w / 2, btnY * 1.1f))
            drawCircle(if (sx.light) Color(0xFFB4D132) else Color(0xFF327B60), w * 0.4f, androidx.compose.ui.geometry.Offset(w / 2, btnY * 1.1f))
            drawRect(page, androidx.compose.ui.geometry.Offset(0f, btnY), androidx.compose.ui.geometry.Size(w, h - btnY))
            drawCircle(card, w * 0.15f, androidx.compose.ui.geometry.Offset(w / 2, btnY))
            drawCircle(accent, w * 0.06f, androidx.compose.ui.geometry.Offset(w / 2, btnY), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            // Cards and a flat full-width bar.
            drawRoundRect(card, androidx.compose.ui.geometry.Offset(w * 0.1f, h * 0.48f), androidx.compose.ui.geometry.Size(w * 0.8f, h * 0.1f), androidx.compose.ui.geometry.CornerRadius(4f, 4f))
            drawRoundRect(card, androidx.compose.ui.geometry.Offset(w * 0.1f, h * 0.62f), androidx.compose.ui.geometry.Size(w * 0.8f, h * 0.14f), androidx.compose.ui.geometry.CornerRadius(4f, 4f))
            drawRect(card, androidx.compose.ui.geometry.Offset(0f, h * 0.88f), androidx.compose.ui.geometry.Size(w, h * 0.12f))
            drawRect(line, androidx.compose.ui.geometry.Offset(0f, h * 0.88f), androidx.compose.ui.geometry.Size(w, 1f))
        } else {
            val dark = !sx.light
            val bg = if (dark) Color(0xFF0B1220) else Color(0xFFF5F5F2)
            val ccard = if (dark) Color(0xFF151E2C) else Color.White
            drawRect(bg)
            val c = androidx.compose.ui.geometry.Offset(w / 2, btnY * 1.25f)
            drawCircle(if (dark) Color(0xFF162133) else Color(0xFFE7E7E3), w * 0.75f, c)
            drawCircle(if (dark) Color(0xFF1C293D) else Color(0xFFDCDCD7), w * 0.55f, c)
            drawCircle(if (dark) Color(0xFF233249) else Color(0xFFD0D0CB), w * 0.36f, c)
            drawRect(bg, androidx.compose.ui.geometry.Offset(0f, btnY * 1.25f), androidx.compose.ui.geometry.Size(w, h))
            drawCircle(CLASSIC_VIOLET, w * 0.16f, androidx.compose.ui.geometry.Offset(w / 2, btnY), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            // Two stat cards side by side and a floating pill.
            drawRoundRect(ccard, androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.5f), androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.1f), androidx.compose.ui.geometry.CornerRadius(5f, 5f))
            drawRoundRect(ccard, androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.64f), androidx.compose.ui.geometry.Size(w * 0.4f, h * 0.12f), androidx.compose.ui.geometry.CornerRadius(5f, 5f))
            drawRoundRect(ccard, androidx.compose.ui.geometry.Offset(w * 0.52f, h * 0.64f), androidx.compose.ui.geometry.Size(w * 0.4f, h * 0.12f), androidx.compose.ui.geometry.CornerRadius(5f, 5f))
            drawRoundRect(if (dark) Color(0xFF1C2738) else Color.White, androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.84f), androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.1f), androidx.compose.ui.geometry.CornerRadius(h * 0.05f, h * 0.05f))
            drawRoundRect(CLASSIC_VIOLET.copy(alpha = 0.35f), androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.855f), androidx.compose.ui.geometry.Size(w * 0.22f, h * 0.07f), androidx.compose.ui.geometry.CornerRadius(h * 0.035f, h * 0.035f))
        }
    }
}

/** The launcher icons, three to a row; shared by Personalize and the Settings page. */
@Composable
internal fun AppIconGrid(modifier: Modifier = Modifier, frosted: Boolean = false) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val store = remember(context) { ShellPrefsStore.get(context) }
    val p by store.prefsFlow.collectAsStateWithLifecycle()
    Column(modifier.fillMaxWidth().then(if (frosted) Modifier.d2Frost(sx) else Modifier.sxCard(sx)).padding(vertical = 12.dp, horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppIcon.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { icon ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        AppIconOption(icon, icon == p.appIcon) {
                            if (icon != p.appIcon) {
                                store.update { it.copy(appIcon = icon) }
                                AppIconSwitcher.request(context, icon)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One launcher icon to pick. */
@Composable
private fun AppIconOption(icon: AppIcon, selected: Boolean, onClick: () -> Unit) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val bitmap = rememberAppIconBitmap(icon)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.pressScale(press, 0.92f).clip(RoundedCornerShape(16.dp)).sxClick(press, onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(66.dp).border(2.5.dp, if (selected) sx.accent else Color.Transparent, RoundedCornerShape(19.dp)).padding(5.dp)
                .clip(RoundedCornerShape(14.dp)).background(Color.Black),
        ) {
            if (bitmap != null) androidx.compose.foundation.Image(bitmap, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Spacer(Modifier.height(6.dp))
        SText(icon.fa, size = 12.5.sp, color = if (selected) sx.accent else sx.textDim, weight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/**
 * Custom main colour: hue, saturation and brightness on gradient tracks with a live swatch;
 * applied with «استفاده». Ported from the old app's picker.
 */
@Composable
private fun CustomColorPicker(current: Color?, enabled: Boolean, onPick: (Color) -> Unit) {
    val sx = LocalSx.current
    val start = remember(current) { FloatArray(3).also { android.graphics.Color.colorToHSV((current ?: Color(0xFF4F7CFF)).toArgb(), it) } }
    var h by remember(current) { mutableFloatStateOf(start[0]) }
    var s by remember(current) { mutableFloatStateOf(start[1]) }
    var v by remember(current) { mutableFloatStateOf(start[2]) }
    var open by remember { mutableStateOf(false) }
    val color = Color.hsv(h, s, v)
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (enabled) Modifier.sxClick { open = !open } else Modifier).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Colorize, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            SText("رنگ دلخواه", size = 15.sp, modifier = Modifier.weight(1f))
            val swatch = if (current != null || open) Modifier.background(color)
            else Modifier.background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
            Box(
                Modifier.size(28.dp).clip(CircleShape).then(swatch)
                    .border(2.dp, if (current != null) sx.text.copy(alpha = 0.6f) else Color.Transparent, CircleShape),
            )
        }
        SxReveal(open && enabled) {
            Column {
                Spacer(Modifier.height(8.dp))
                GradientSlider(h / 360f, Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) })) { h = it * 360f }
                GradientSlider(s, Brush.horizontalGradient(listOf(Color.hsv(h, 0f, v), Color.hsv(h, 1f, v)))) { s = it }
                GradientSlider(v, Brush.horizontalGradient(listOf(Color.Black, Color.hsv(h, s, 1f)))) { v = it }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    SText(String.format(java.util.Locale.ROOT, "#%06X", color.toArgb() and 0xFFFFFF), size = 13.sp, color = sx.textDim, ltr = true, latin = true, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.clip(CircleShape).background(color).sxClick { onPick(color); open = false }.padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        SText("اعمال", size = 14.sp, weight = FontWeight.SemiBold, color = if (color.luminance() > 0.55f) Color(0xFF111111) else Color.White)
                    }
                }
            }
        }
    }
}

/** A slider drawn on a colour gradient track (for the custom colour). */
@Composable
private fun GradientSlider(value: Float, track: Brush, onChange: (Float) -> Unit) {
    Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(10.dp).padding(horizontal = 10.dp)) {
            drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2, size.height / 2))
        }
        // Colour tracks run left to right in both languages.
        CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Slider(
                value = value.coerceIn(0f, 1f),
                onValueChange = onChange,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
            )
        }
    }
}

/** Theme names; in English "روشن" would read as the switch word "On", so the skins have their own. */
private fun skinLabel(skin: Skin): String = if (!com.uacspoofer.mobile.ui.i18n.I18n.english) skin.fa else when (skin) {
    Skin.SYSTEM -> "System"
    Skin.LIGHT -> "Light"
    Skin.DARK -> "Dark"
    Skin.AMOLED -> "Black"
    Skin.MONO -> "B&W"
}

private fun accentName(accent: Long, design: UiDesign): String =
    if (accent == ShellPrefs.DEFAULT_ACCENT && design == UiDesign.CLASSIC) "پیش‌فرض"
    else ACCENT_NAMES[ShellPrefs.ACCENTS.indexOf(accent)] ?: "سفارشی"

private val ACCENT_NAMES: Map<Int, String> = mapOf(0 to "فیروزه‌ای", 1 to "آبی", 2 to "بنفش", 3 to "صورتی", 4 to "نارنجی", 5 to "زرد", 6 to "آسمانی", 7 to "سبز")

private fun <T> List<T>.move(from: Int, to: Int): List<T> = toMutableList().also { val x = it.removeAt(from); it.add(to, x) }

@Composable
private fun SliderRow(title: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, start: String, end: String, onChange: (Float) -> Unit) {
    val sx = LocalSx.current
    var local by remember(current) { mutableFloatStateOf(current) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SText(title, size = 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(sx.accent.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
            SText(value, size = 12.5.sp, color = sx.accent, weight = FontWeight.Bold)
        }
    }
    Slider(
        value = local, onValueChange = { local = it }, onValueChangeFinished = { onChange(local) }, valueRange = range,
        colors = SliderDefaults.colors(thumbColor = sx.accent, activeTrackColor = sx.accent, inactiveTrackColor = sx.surfaceHigh),
    )
    Row {
        SText(start, size = 11.sp, color = sx.textFaint, modifier = Modifier.weight(1f))
        SText(end, size = 11.sp, color = sx.textFaint)
    }
}

@Composable
private fun SkinSwatch(skin: Skin, selected: Boolean) {
    val sx = LocalSx.current
    val (bg, fg) = when (skin) {
        Skin.SYSTEM -> Color(0xFF2A3346) to Color(0xFFE9EEF5)
        Skin.LIGHT -> Color(0xFFF1F4F8) to Color(0xFFC9D3E0)
        Skin.DARK -> Color(0xFF172234) to Color(0xFF34445F)
        Skin.AMOLED -> Color.Black to Color(0xFF2A2A2A)
        Skin.MONO -> Color.White to Color(0xFF444444)
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(bg)
            .border(1.dp, sx.stroke, RoundedCornerShape(16.dp))
            .selectionRing(selected, sx.accent, RoundedCornerShape(16.dp))
            .padding(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.align(Alignment.Center)) {
            Box(Modifier.fillMaxWidth(0.55f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (skin == Skin.MONO) Color.Black else sx.accent))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(fg))
            Box(Modifier.fillMaxWidth(0.8f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(fg))
        }
    }
}

@Composable
private fun MiniPower(style: ButtonStyle, filled: Boolean, size: androidx.compose.ui.unit.Dp) {
    val sx = LocalSx.current
    val mod = when (style) {
        ButtonStyle.SOFT -> Modifier.background(Brush.radialGradient(listOf(sx.accent, androidx.compose.ui.graphics.lerp(sx.accent, Color.Black, 0.25f))), CircleShape)
            .border(6.dp, sx.accent.copy(alpha = 0.2f), CircleShape)
        ButtonStyle.RING -> Modifier.border(2.dp, sx.accent, CircleShape)
        ButtonStyle.FILLED -> Modifier.background(sx.accent, CircleShape)
        ButtonStyle.PLAIN -> Modifier
    }
    Box(Modifier.size(size).clip(CircleShape).then(mod), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Outlined.PowerSettingsNew, null,
            tint = if (style == ButtonStyle.SOFT || style == ButtonStyle.FILLED) sx.onAccent else sx.accent,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

/** «آیکون برنامه» from Settings: the same picker as in Personalize, on its own page. */
@Composable
internal fun AppIconPage(onBack: () -> Unit) {
    val sx = LocalSx.current
    SubPage(title = "آیکون برنامه", subtitle = "آیکون بلک‌دی روی صفحهٔ گوشی", onBack = onBack) {
        item(key = "grid") { AppIconGrid() }
        item(key = "note") {
            SText("آیکون تازه بعد از بستن برنامه روی صفحه‌ی گوشی نشان داده می‌شود. آیکون‌ها با شکل آیکون گوشی (گرد یا چهارگوش) و آیکون‌های تک‌رنگ اندروید ۱۳ جور می‌شوند.", size = 12.sp, color = sx.textFaint, maxLines = 4, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

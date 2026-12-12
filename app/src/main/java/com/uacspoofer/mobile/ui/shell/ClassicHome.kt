package com.uacspoofer.mobile.ui.shell

import androidx.lifecycle.repeatOnLifecycle
import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourScrollHost
import com.uacspoofer.mobile.ui.tour.tourTarget
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.ProtectedTimeStore
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Home in «رابط کاربری ۲», laid out like the old app: a dome of four soft bands behind a big power
 * ring (palette on the left, settings gear on the right), the status line, then the cards the user
 * chose: location with «تغییر», smart and recent places, the map with IP and ping, download and
 * upload, and the four stat cards (protection time and data usage with seven-day bars, auto-connect
 * and the engine in use). The dome colour follows the state and runs down behind the cards, so the
 * page has no seam. Only the connecting sweep animates continuously, and only while connecting.
 */
@Composable
internal fun ClassicHomeTab(
    state: ConnectionState,
    onPrimary: () -> Unit,
    onConnect: () -> Unit,
    onOpenLocations: () -> Unit,
    onOpenEngines: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPersonalize: () -> Unit,
    contentPadding: PaddingValues,
    topInset: Dp,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val prefs by remember(context) { ShellPrefsStore.get(context) }.prefsFlow.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val rows = remember(prefs.cards, prefs.hidden) { homeRows(prefs.cards.filterNot { it in prefs.hidden }) }
    val listState = rememberLazyListState()
    val gap = if (sx.compact) 8.dp else 12.dp
    val enter = rememberEnterClock()
    val bands = domeBands(state)
    val pageTop = bands[0]
    val pageBottom = sx.bgTop
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .tourScrollHost(TourIds.HOST_HOME, listState)
            .drawBehind {
                drawRect(Brush.verticalGradient(0f to pageTop, 0.35f to pageTop, 0.75f to pageBottom))
            },
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        item(key = "dome", contentType = "dome") {
            ClassicDome(state, bands, topInset, onPrimary, { ShellPrefsStore.get(context).toggleTheme() }, onOpenSettings, onOpenPersonalize)
        }
        item(key = "status", contentType = "status") { StatusLine(state, location) }
        rows.forEachIndexed { index, row ->
            val card = row.first()
            val next = row.getOrNull(1)
            item(key = "c2-" + row.joinToString("-") { it.name }, contentType = if (next != null) "pair" else card.name) {
                if (next != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).enterStagger(index, enter), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Box(Modifier.weight(1f).tourTarget(TourIds.homeCard(card.name))) { ClassicCard(card, state, onOpenEngines) }
                        Box(Modifier.weight(1f).tourTarget(TourIds.homeCard(next.name))) { ClassicCard(next, state, onOpenEngines) }
                    }
                } else {
                    Box(Modifier.padding(horizontal = 16.dp).tourTarget(TourIds.homeCard(card.name)).enterStagger(index, enter)) {
                        when (card) {
                            HomeCard.LOCATION -> LocationCard(state, location, onOpenLocations)
                            HomeCard.SHORTCUTS -> ShortcutTiles(onConnect)
                            HomeCard.MAP -> MapCard(location, listState)
                            HomeCard.SPEED -> SpeedCard()
                            else -> ClassicCard(card, state, onOpenEngines)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- dome + power ring

/** Four band colours, outermost first, for the state. Cross-fade once per change. */
@Composable
private fun domeBands(state: ConnectionState): List<Color> {
    val sx = LocalSx.current
    val tint = when (state) {
        ConnectionState.CONNECTED -> sx.good
        ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> sx.warn
        ConnectionState.ERROR -> sx.bad
        ConnectionState.DISCONNECTED -> if (sx.light) Color.Black else sx.text
    }
    val idle = state == ConnectionState.DISCONNECTED
    val steps = when {
        sx.light && idle -> floatArrayOf(0.0f, 0.035f, 0.075f, 0.12f)
        sx.light -> floatArrayOf(0.10f, 0.20f, 0.32f, 0.46f)
        idle -> floatArrayOf(0.035f, 0.07f, 0.11f, 0.155f)
        else -> floatArrayOf(0.07f, 0.13f, 0.20f, 0.28f)
    }
    val spec: AnimationSpec<Color> = if (sx.anim == AnimLevel.OFF) snap() else tween(450)
    val b0 by animateColorAsState(lerp(sx.bgTop, tint, steps[0]), spec, label = "dome0")
    val b1 by animateColorAsState(lerp(sx.bgTop, tint, steps[1]), spec, label = "dome1")
    val b2 by animateColorAsState(lerp(sx.bgTop, tint, steps[2]), spec, label = "dome2")
    val b3 by animateColorAsState(lerp(sx.bgTop, tint, steps[3]), spec, label = "dome3")
    return listOf(b0, b1, b2, b3)
}

@Composable
private fun ClassicDome(
    state: ConnectionState,
    bands: List<Color>,
    topInset: Dp,
    onPower: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPersonalize: () -> Unit,
) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val image = if (sx.hero == HeroStyle.IMAGE) {
        LaunchedEffect(Unit) { HeroImageStore.ensureLoaded(context) }
        HeroImageStore.image.collectAsState().value
    } else null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = sx.compact
        // The flat lower edge of the dome; the button sits on it, about two thirds inside.
        val edge = topInset + (maxWidth * (if (compact) 0.52f else 0.62f)).coerceIn(if (compact) 150.dp else 180.dp, 280.dp)
        val button = (maxWidth * (if (compact) 0.27f else 0.31f)).coerceIn(if (compact) 92.dp else 104.dp, 136.dp)
        val lift = button * 0.16f
        Box(Modifier.fillMaxWidth().height(edge - lift + button / 2 + 8.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(edge)
                    .clipToBounds()
                    .clickable(interactionSource = null, indication = null, onClickLabel = "شخصی‌سازی", onClick = onOpenPersonalize)
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val center = Offset(w / 2f, h)
                        val fade = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to bands[0], startY = 0f, endY = h)
                        onDrawBehind {
                            if (image != null) {
                                val scale = maxOf(w / image.width, h / image.height)
                                val sw = (w / scale).toInt().coerceAtLeast(1)
                                val sh = (h / scale).toInt().coerceAtLeast(1)
                                drawImage(
                                    image,
                                    srcOffset = androidx.compose.ui.unit.IntOffset((image.width - sw) / 2, (image.height - sh) / 2),
                                    srcSize = androidx.compose.ui.unit.IntSize(sw, sh),
                                    dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()),
                                )
                                // A wash of the state colour so the picture still says connected / not.
                                drawRect(bands[3].copy(alpha = 0.22f))
                            } else {
                                drawRect(bands[0])
                                drawCircle(bands[1], radius = w * 0.62f, center = center)
                                drawCircle(bands[2], radius = w * 0.47f, center = center)
                                drawCircle(bands[3], radius = w * 0.32f, center = center)
                            }
                            // The lower part melts into the page colour below: no seam behind the button.
                            drawRect(fade)
                        }
                    },
            )
            DomeIcon(Icons.Outlined.Palette, "تغییر پوسته", onToggleTheme, Modifier.align(AbsoluteAlignment.TopLeft).padding(top = topInset + 6.dp, start = 8.dp, end = 8.dp))
            DomeIcon(Icons.Filled.Settings, "تنظیمات", onOpenSettings, Modifier.align(AbsoluteAlignment.TopRight).padding(top = topInset + 6.dp, start = 8.dp, end = 8.dp).tourTarget(TourIds.SETTINGS_GEAR))
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = edge - lift - button / 2 - 8.dp).size(button + 16.dp).tourTarget(TourIds.CONNECT),
                contentAlignment = Alignment.Center,
            ) {
                ClassicPowerButton(state, button, onPower)
            }
        }
    }
}

@Composable
private fun DomeIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit, modifier: Modifier) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    Box(
        modifier.size(44.dp).pressScale(press, 0.88f).clip(CircleShape).sxClick(press, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, com.uacspoofer.mobile.ui.i18n.I18n.tr(description), tint = sx.text.copy(alpha = 0.8f), modifier = Modifier.size(24.dp))
    }
}

/**
 * The round power button of design 2 in the chosen style. SOFT: a raised face with a soft shadow;
 * RING: a hollow ring in the state colour (the old app's look); FILLED: a solid disc; PLAIN: a thin
 * ring. The state colour (accent idle, green connected, amber connecting, red failed) carries the
 * meaning; a sweep runs round the button only while connecting.
 */
@Composable
private fun ClassicPowerButton(state: ConnectionState, size: Dp, onClick: () -> Unit) {
    val sx = LocalSx.current
    val view = LocalView.current
    val connected = state == ConnectionState.CONNECTED
    val busy = state == ConnectionState.CONNECTING || state == ConnectionState.DISCONNECTING
    val stateTarget = when (state) {
        ConnectionState.CONNECTED -> sx.good
        ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> sx.warn
        ConnectionState.ERROR -> sx.bad
        ConnectionState.DISCONNECTED -> sx.accent
    }
    val spec: AnimationSpec<Color> = if (sx.anim == AnimLevel.OFF) snap() else tween(320)
    val stateColor by animateColorAsState(stateTarget, spec, label = "c2-state")
    val style = sx.button
    val softFace = if (sx.light) Color.White else lerp(sx.bgTop, Color.White, 0.07f)
    val faceTarget = when (style) {
        ButtonStyle.SOFT -> softFace
        ButtonStyle.FILLED -> stateTarget
        ButtonStyle.RING, ButtonStyle.PLAIN -> Color.Transparent
    }
    val face by animateColorAsState(faceTarget, spec, label = "c2-face")
    val glyph = if (style == ButtonStyle.FILLED) Color.White else stateColor
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(
        if (pressed && sx.anim != AnimLevel.OFF) 0.93f else 1f,
        spring(dampingRatio = 0.6f, stiffness = if (pressed) 1500f else 450f), label = "c2-press",
    )
    val motion = rememberPowerMotion(state)
    val last = remember { arrayOf(state) }
    LaunchedEffect(state) {
        val was = last[0]
        last[0] = state
        if (was != state && connected) runCatching {
            view.performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    }
    Box(
        Modifier.size(size + 16.dp).powerAura(motion, stateTarget, discRadiusFraction = size / (size + 16.dp) / 2f),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) ClassicSweep(Modifier.size(size + 14.dp), stateColor, sx.anim)
        val decorated = when (style) {
            ButtonStyle.SOFT -> Modifier.shadow(if (sx.light) 14.dp else 10.dp, CircleShape, ambientColor = Color(0x553A4A60), spotColor = Color(0x553A4A60)).clip(CircleShape).background(face)
            ButtonStyle.FILLED -> Modifier.shadow(10.dp, CircleShape).clip(CircleShape).background(face)
            ButtonStyle.RING -> Modifier.clip(CircleShape).border(3.dp, stateColor, CircleShape)
            ButtonStyle.PLAIN -> Modifier.clip(CircleShape).border(2.dp, stateColor.copy(alpha = 0.55f), CircleShape)
        }
        Box(
            Modifier
                .size(size)
                .graphicsLayer { val s = press * motion.scale(); scaleX = s; scaleY = s; translationX = motion.shakeX(density) }
                .then(decorated)
                .semantics {
                    role = Role.Button
                    contentDescription = com.uacspoofer.mobile.ui.i18n.I18n.tr(
                        when (state) {
                            ConnectionState.CONNECTED -> "قطع اتصال"
                            ConnectionState.CONNECTING -> "لغو اتصال"
                            ConnectionState.DISCONNECTING -> "در حال قطع"
                            else -> "اتصال"
                        },
                    )
                    stateDescription = com.uacspoofer.mobile.ui.i18n.I18n.tr(if (connected) "محافظت شده" else "محافظت نشده")
                }
                .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(bounded = true)) {
                    runCatching { view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (style == ButtonStyle.SOFT && connected) {
                Box(Modifier.size(size - 12.dp).border(2.dp, stateColor.copy(alpha = 0.6f), CircleShape))
            }
            Icon(Icons.Rounded.PowerSettingsNew, null, tint = glyph, modifier = Modifier.size(size * 0.42f))
        }
    }
}

/** The only running animation on this home: one arc with a fading tail round the button, while connecting. */
@Composable
private fun ClassicSweep(modifier: Modifier, color: Color, anim: AnimLevel) {
    val angle: State<Float> = if (anim == AnimLevel.OFF || !LocalMotionActive.current) {
        remember { mutableStateOf(0f) }
    } else {
        rememberInfiniteTransition(label = "c2-sweep").animateFloat(
            0f, 360f, infiniteRepeatable(tween(if (anim == AnimLevel.REDUCED) 2000 else 1100, easing = LinearEasing), RepeatMode.Restart), label = "a",
        )
    }
    Canvas(modifier.graphicsLayer { rotationZ = angle.value }) {
        val stroke = 3.5.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(color.copy(alpha = 0.18f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
        drawArc(
            Brush.sweepGradient(listOf(color.copy(alpha = 0f), color), center),
            0f, 300f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

// ---------------------------------------------------------------- stat cards

@Composable
private fun ClassicCard(card: HomeCard, state: ConnectionState, onOpenEngines: () -> Unit) {
    when (card) {
        HomeCard.TIME -> ProtectionStat()
        HomeCard.USAGE -> UsageStat()
        HomeCard.AUTOCONNECT -> AutoConnectStat()
        HomeCard.ENGINE -> EngineStat(state, onOpenEngines)
        else -> Unit
    }
}

/** Old-app stat card: title (and a chevron when it opens something), then its content at the bottom. */
@Composable
private fun ClassicStat(title: String, onClick: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .height(if (sx.compact) 116.dp else 128.dp)
            .then(if (onClick != null) Modifier.pressScale(press) else Modifier)
            .sxCard(sx)
            .then(if (onClick != null) Modifier.sxClick(press, onClick) else Modifier)
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
    ) {
        // Fixed height so titles line up whether or not the card has a chevron.
        Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            SText(title, size = 13.5.sp, color = sx.textDim, modifier = Modifier.weight(1f))
            if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = sx.textFaint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        content()
    }
}

@Composable
private fun ProtectionStat() {
    val context = LocalContext.current
    val data by remember(context) { ProtectedTimeStore.get(context) }.days.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val statLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(data.sessionStartMs, statLifecycle) {
        now = System.currentTimeMillis()
        if (data.sessionStartMs <= 0) return@LaunchedEffect
        // Minute tick only while the app is shown; it catches up as soon as the app opens again.
        statLifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000L)
            }
        }
    }
    val days = remember(data, now / 60_000L) { data.lastDays(now) }
    val max = remember(days) { days.maxOf { it.second }.coerceAtLeast(60L) }
    val week = remember(days) { days.sumOf { it.second } }
    ClassicStat("زمان محافظت", null) {
        StatValueRow(formatDurationShortFa(week), "۷ روز اخیر", remember(days, max) { Bars(days.map { it.second.toFloat() / max }) })
    }
}

@Composable
private fun UsageStat() {
    val context = LocalContext.current
    val usage by remember(context) { com.uacspoofer.mobile.vpn.DailyTrafficStore.get(context) }.usage.collectAsStateWithLifecycle()
    // Seven daily totals, oldest first; recomputed only when a day's total changes.
    val week = remember(usage) {
        val today = com.uacspoofer.mobile.vpn.DailyTrafficStore.today()
        val byDay = usage.associateBy { it.epochDay }
        (6 downTo 0).map { back -> byDay[today - back]?.totalBytes ?: 0L }
    }
    val max = remember(week) { week.max().coerceAtLeast(1L) }
    val shownBytes by rememberCountUp(week.sum().toDouble(), animateChanges = false)
    val (v, u) = formatBytesFa(shownBytes.toLong())
    ClassicStat("مصرف داده", null) {
        StatValueRow("$v $u", "۷ روز اخیر", remember(week, max) { Bars(week.map { it.toFloat() / max }) })
    }
}

@Composable
private fun StatValueRow(value: String, foot: String, bars: Bars) {
    val sx = LocalSx.current
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            SText(value, size = 19.sp, weight = FontWeight.Bold)
            SText(foot, size = 11.5.sp, color = sx.textDim)
        }
        Spacer(Modifier.width(6.dp))
        WeekBars(bars)
    }
}

@Composable
private fun AutoConnectStat() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val guard = remember(context) { com.uacspoofer.mobile.settings.NetworkGuardStore.get(context) }
    val g by guard.settings.collectAsStateWithLifecycle()
    ClassicStat("اتصال خودکار", null) {
        SText("هنگام روشن شدن گوشی", size = 11.5.sp, color = sx.textDim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText(if (g.autoConnect) "روشن" else "خاموش", size = 16.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            SToggle(g.autoConnect, { runCatching { guard.setAutoConnect(it) } })
        }
    }
}

@Composable
private fun EngineStat(state: ConnectionState, onOpenEngines: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val location by LocationState.current.collectAsStateWithLifecycle()
    val auto by remember(context) { AutoEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val live = state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING
    val engine = location.engine
    val base = if (auto.enabled && !live) "Auto" else engineName(engine)
    val protocol by produceState("", engine, location.selection.profileId, live) {
        value = if (!engine.isXray || location.selection.profileId.isEmpty()) "" else withContext(Dispatchers.IO) {
            runCatching {
                ProfileStore(context).snapshot().allProfiles.firstOrNull { it.id == location.selection.profileId }?.protocol?.wireName?.uppercase()
            }.getOrNull().orEmpty()
        }
    }
    ClassicStat("پروتکل", onOpenEngines) {
        SText(if (state == ConnectionState.CONNECTED) "متصل با:" else "اتصال با:", size = 11.5.sp, color = sx.textDim)
        SText(if (protocol.isNotEmpty()) "$base · $protocol" else base, size = 16.sp, weight = FontWeight.Bold, ltr = true)
    }
}

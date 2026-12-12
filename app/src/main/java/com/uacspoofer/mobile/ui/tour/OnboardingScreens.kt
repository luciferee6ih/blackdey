package com.uacspoofer.mobile.ui.tour

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.R
import com.uacspoofer.mobile.ui.DrawerLanguage
import com.uacspoofer.mobile.ui.LanguageStore
import com.uacspoofer.mobile.ui.shell.AnimLevel
import com.uacspoofer.mobile.ui.shell.LocalSx
import com.uacspoofer.mobile.ui.shell.SText
import com.uacspoofer.mobile.ui.shell.Vazir
import com.uacspoofer.mobile.ui.shell.sxClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Everything the tour sits behind: the onboarding host. Draw it last inside the shell's root box.
 * It shows the welcome + language screen and the short intro on first run, then the spotlight
 * tour; "Replay tour" (Guide, Settings) starts the tour alone. When nothing is showing it is a
 * single idle collector and draws nothing.
 */
@Composable
fun OnboardingHost(state: TourState, ready: Boolean, nav: TourNav, modifier: Modifier = Modifier) {
    LaunchedEffect(state) { TourBus.replays.collect { state.replay() } }
    if (!ready) return
    val sx = LocalSx.current
    val d = if (sx.anim == AnimLevel.OFF) 0 else 1
    Box(modifier.fillMaxSize()) {
        if (state.phase == OnboardingPhase.TOUR) TourOverlay(state, nav)
        AnimatedVisibility(
            visible = state.phase == OnboardingPhase.WELCOME || state.phase == OnboardingPhase.INTRO,
            enter = fadeIn(tween(if (sx.anim == AnimLevel.REDUCED) 160 else 300 * d)),
            exit = fadeOut(tween(if (sx.anim == AnimLevel.REDUCED) 160 else 360 * d)),
        ) {
            OnboardingScreens(state)
        }
    }
}

@Composable
private fun OnboardingScreens(state: TourState) {
    val sx = LocalSx.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Remember the last real phase so the fade-out keeps drawing it.
    var shown by remember { mutableStateOf(OnboardingPhase.WELCOME) }
    if (state.phase == OnboardingPhase.WELCOME || state.phase == OnboardingPhase.INTRO) shown = state.phase
    BackHandler(enabled = state.phase == OnboardingPhase.INTRO) {
        if (state.introPage > 0) state.introPage -= 1 else state.restartWelcome()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(sx.bgTop, sx.bgBottom)))
            .pointerInput(Unit) { detectHorizontalDragGestures { _, _ -> } } // swallow touches meant for the app below
            .padding(top = top + 12.dp, bottom = bottom + 16.dp, start = 22.dp, end = 22.dp),
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                val k = if (sx.anim == AnimLevel.OFF) 0 else 1
                (fadeIn(tween(320 * k, delayMillis = 80 * k)) + slideInVertically(tween(380 * k)) { it / 10 }) togetherWith fadeOut(tween(180 * k))
            },
            label = "onboarding",
        ) { phase ->
            when (phase) {
                OnboardingPhase.INTRO -> IntroSlides(state)
                else -> WelcomeLanguage(state)
            }
        }
    }
}

/** Animated welcome: logo pops in with a halo, the title rises, then the language choice. */
@Composable
private fun WelcomeLanguage(state: TourState) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val view = LocalView.current
    val store = remember(context) { LanguageStore.get(context) }
    val lang by store.language.collectAsStateWithLifecycle()
    val still = sx.anim == AnimLevel.OFF || state.welcomeAnimated
    val logo = remember { Animatable(if (still) 1f else 0f) }
    val halo = remember { Animatable(if (still) 1f else 0f) }
    val title = remember { Animatable(if (still) 1f else 0f) }
    val choice = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (still) return@LaunchedEffect
        state.welcomeAnimated = true
        launch { logo.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow)) }
        launch { halo.animateTo(1f, tween(1400, easing = FastOutSlowInEasing)) }
        delay(260)
        launch { title.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }
        delay(380)
        choice.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(0.9f))
        LogoBadge(logo.value, halo.value, 112.dp)
        Spacer(Modifier.height(26.dp))
        Column(
            Modifier.graphicsLayer { alpha = title.value; translationY = (1f - title.value) * 28.dp.toPx() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SText("به بلک دی خوش آمدید", size = 26.sp, weight = FontWeight.Bold, align = TextAlign.Center, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            SText("اینترنت آزاد، اتصال امن", size = 15.sp, color = sx.textDim, align = TextAlign.Center)
        }
        Spacer(Modifier.weight(1f))
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().graphicsLayer { alpha = choice.value; translationY = (1f - choice.value) * 40.dp.toPx() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Language, null, tint = sx.textDim, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                // Both languages on purpose: this line must read the same before and after the choice.
                PlainText("زبان برنامه · App language", 14.sp, sx.textDim, FontWeight.Medium)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LanguageCard("فارسی", "راست به چپ", lang == DrawerLanguage.PERSIAN, persian = true, modifier = Modifier.weight(1f).fillMaxHeight()) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    store.set(DrawerLanguage.PERSIAN)
                }
                LanguageCard("English", "Left to right", lang == DrawerLanguage.ENGLISH, persian = false, modifier = Modifier.weight(1f).fillMaxHeight()) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    store.set(DrawerLanguage.ENGLISH)
                }
            }
            Spacer(Modifier.height(20.dp))
            PrimaryButton("ادامه", Modifier.fillMaxWidth()) { state.toIntro() }
        }
    }
}

private data class IntroSlide(val icon: ImageVector, val title: String, val body: String)

private val SLIDES = listOf(
    IntroSlide(
        Icons.Outlined.TouchApp,
        "یک دکمه، اینترنت آزاد",
        "بلک دی چند راه مختلف برای رد شدن از فیلتر دارد و خودش بهترین را برای اینترنت شما پیدا می‌کند.",
    ),
    IntroSlide(
        Icons.Outlined.Shield,
        "ساده و امن",
        "بدون ثبت‌نام و بدون جمع کردن اطلاعات شما. حالا یک دور کوتاه در برنامه می‌زنیم تا همه‌چیز را بشناسید.",
    ),
)

@Composable
private fun IntroSlides(state: TourState) {
    val sx = LocalSx.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val page = state.introPage.coerceIn(0, SLIDES.lastIndex)
    val last = page == SLIDES.lastIndex
    var dragged by remember { mutableStateOf(0f) }
    Column(
        Modifier
            .fillMaxSize()
            .pointerInput(rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onHorizontalDrag = { _, dx -> dragged += dx },
                    onDragEnd = {
                        val forward = if (rtl) dragged > 60f else dragged < -60f
                        val backward = if (rtl) dragged < -60f else dragged > 60f
                        if (forward && state.introPage < SLIDES.lastIndex) state.introPage += 1
                        if (backward && state.introPage > 0) state.introPage -= 1
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).sxClick { state.finish() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                SText("بعداً", size = 14.sp, color = sx.textDim, weight = FontWeight.Medium)
            }
        }
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val k = if (sx.anim == AnimLevel.OFF) 0 else 1
                val dir = (if (targetState > initialState) 1 else -1) * (if (rtl) -1 else 1)
                (slideInHorizontally(tween(360 * k, easing = FastOutSlowInEasing)) { it / 3 * dir } + fadeIn(tween(300 * k))) togetherWith
                    (slideOutHorizontally(tween(300 * k)) { -it / 3 * dir } + fadeOut(tween(200 * k)))
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "introSlide",
        ) { p ->
            val slide = SLIDES[p]
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (p == 0) OrbitArt(sx.anim != AnimLevel.OFF) else ShieldArt(slide.icon)
                Spacer(Modifier.height(36.dp))
                SText(slide.title, size = 24.sp, weight = FontWeight.Bold, align = TextAlign.Center, maxLines = 2)
                Spacer(Modifier.height(12.dp))
                SText(slide.body, size = 15.5.sp, color = sx.textDim, align = TextAlign.Center, maxLines = 5, modifier = Modifier.widthIn(max = 420.dp))
            }
        }
        Row(Modifier.padding(bottom = 20.dp), horizontalArrangement = Arrangement.Center) {
            SLIDES.indices.forEach { i ->
                val w by animateDpAsState(if (i == page) 24.dp else 8.dp, tween(if (sx.anim == AnimLevel.OFF) 0 else 260), label = "dot")
                Box(
                    Modifier.padding(horizontal = 4.dp).height(8.dp).width(w).clip(CircleShape)
                        .background(if (i == page) sx.accent else sx.stroke),
                )
            }
        }
        PrimaryButton(if (last) "شروع آموزش" else "بعدی", Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            if (last) state.startTour() else state.introPage += 1
        }
    }
}

/** The app logo on a soft accent badge; [k] pops it in, [halo] runs two expanding rings once. */
@Composable
private fun LogoBadge(k: Float, halo: Float, badge: androidx.compose.ui.unit.Dp) {
    val sx = LocalSx.current
    Box(
        Modifier
            .size(badge * 1.9f)
            .drawBehind {
                val c = center
                val base = badge.toPx() / 2f
                drawCircle(
                    Brush.radialGradient(listOf(sx.accent.copy(alpha = 0.28f * k), Color.Transparent), c, base * 1.9f),
                    radius = base * 1.9f, center = c,
                )
                if (halo in 0.001f..0.999f) {
                    for (i in 0..1) {
                        val t = ((halo - i * 0.25f) / 0.75f).coerceIn(0f, 1f)
                        if (t > 0f && t < 1f) {
                            drawCircle(sx.accent.copy(alpha = (1f - t) * 0.5f), radius = base * (1f + t * 0.85f), center = c, style = Stroke(2.dp.toPx()))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.brand_logo),
            null,
            Modifier
                .size(badge)
                .graphicsLayer {
                    scaleX = 0.6f + 0.4f * k
                    scaleY = 0.6f + 0.4f * k
                    alpha = k.coerceIn(0f, 1f)
                    rotationZ = (1f - k) * -18f
                }
                .clip(RoundedCornerShape(badge * 0.26f)),
        )
    }
}

/** Logo with "engines" orbiting it: shown while slide 1 is on screen, stops with it. */
@Composable
private fun OrbitArt(animate: Boolean) {
    val sx = LocalSx.current
    val spin = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        // Two slow turns, then it rests: no endless animation behind the reading.
        spin.animateTo(2f, tween(9000, easing = LinearEasing))
    }
    Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r1 = size.minDimension * 0.36f
            val r2 = size.minDimension * 0.47f
            drawCircle(sx.accent.copy(alpha = 0.18f), r1, c, style = Stroke(1.4.dp.toPx()))
            drawCircle(sx.accent.copy(alpha = 0.10f), r2, c, style = Stroke(1.2.dp.toPx()))
            val n = 5
            for (i in 0 until n) {
                val ring = if (i % 2 == 0) r1 else r2
                val a = (spin.value * (if (i % 2 == 0) 1f else -0.6f) + i.toFloat() / n) * 2f * Math.PI.toFloat()
                val p = Offset(c.x + kotlin.math.cos(a) * ring, c.y + kotlin.math.sin(a) * ring)
                drawCircle(sx.accent.copy(alpha = 0.25f), 11.dp.toPx(), p)
                drawCircle(sx.accent, 5.dp.toPx(), p)
            }
        }
        Box(
            Modifier.size(92.dp).clip(RoundedCornerShape(26.dp)).background(sx.surface),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.brand_logo), null, Modifier.size(78.dp).clip(RoundedCornerShape(20.dp)))
        }
    }
}

@Composable
private fun ShieldArt(icon: ImageVector) {
    val sx = LocalSx.current
    val k by animateFloatAsState(1f, label = "shield")
    Box(
        Modifier.size(200.dp).drawBehind {
            drawCircle(Brush.radialGradient(listOf(sx.accent.copy(alpha = 0.22f), Color.Transparent), center, size.minDimension / 2f))
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(120.dp).graphicsLayer { scaleX = k; scaleY = k }.clip(RoundedCornerShape(36.dp)).background(sx.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = sx.accent, modifier = Modifier.size(64.dp))
        }
    }
}

@Composable
private fun LanguageCard(label: String, hint: String, selected: Boolean, persian: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val sx = LocalSx.current
    val shape = RoundedCornerShape(20.dp)
    val border by animateFloatAsState(if (selected) 1f else 0f, tween(if (sx.anim == AnimLevel.OFF) 0 else 220), label = "lang")
    Column(
        modifier
            .clip(shape)
            .background(androidx.compose.ui.graphics.lerp(sx.surface, sx.accent, 0.10f * border))
            .border((1f + border).dp, androidx.compose.ui.graphics.lerp(sx.stroke, sx.accent, border), shape)
            .sxClick(onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(if (selected) sx.accent else Color.Transparent)
                    .border(1.5.dp, if (selected) sx.accent else sx.textFaint, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Outlined.Check, null, tint = sx.onAccent, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        // Language names are never translated: each is written in its own script.
        androidx.compose.material3.Text(
            label,
            style = TextStyle(fontFamily = if (persian) Vazir else FontFamily.Default, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = sx.text),
        )
        androidx.compose.material3.Text(
            hint,
            style = TextStyle(fontFamily = if (persian) Vazir else FontFamily.Default, fontSize = 12.5.sp, color = sx.textDim),
        )
    }
}

@Composable
private fun PlainText(text: String, size: androidx.compose.ui.unit.TextUnit, color: Color, weight: FontWeight) {
    androidx.compose.material3.Text(text, style = TextStyle(fontFamily = Vazir, fontSize = size, color = color, fontWeight = weight))
}

@Composable
private fun PrimaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val sx = LocalSx.current
    Box(
        modifier.clip(RoundedCornerShape(18.dp)).background(sx.accent).sxClick(onClick).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        SText(text, size = 16.sp, weight = FontWeight.Bold, color = sx.onAccent)
    }
}

package com.uacspoofer.mobile.ui.shell

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * Small, one-shot motion for the shell. Every effect here runs once and stops; none of them
 * runs while the screen is idle, and all of them are skipped with animations off (the user's
 * setting, the ultra power mode, or the system "remove animations" switch, see SimorghShellTheme).
 */

/** When a screen first appeared; items composed later (scrolled into view) do not animate in. */
@Stable
class EnterClock internal constructor(private val start: Long) {
    fun fresh(): Boolean = SystemClock.uptimeMillis() - start < FRESH_MS

    private companion object {
        const val FRESH_MS = 450L
    }
}

@Composable
fun rememberEnterClock(): EnterClock = remember { EnterClock(SystemClock.uptimeMillis()) }

/**
 * Entrance for the cards of a screen: each fades in and rises 14 dp, one after the other
 * ([index] x 40 ms). Decided once per item, so a recomposition never restarts or cuts it.
 * The layer is only alpha/translation (no relayout).
 */
@Composable
fun Modifier.enterStagger(index: Int, clock: EnterClock): Modifier {
    val sx = LocalSx.current
    val animate = remember { sx.anim != AnimLevel.OFF && clock.fresh() }
    if (!animate) return this
    val full = sx.anim == AnimLevel.FULL
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (full) delay(index.coerceIn(0, 8) * 40L)
        progress.animateTo(1f, tween(if (full) 340 else 200, easing = FastOutSlowInEasing))
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        if (full) translationY = (1f - p) * 14.dp.toPx()
    }
}

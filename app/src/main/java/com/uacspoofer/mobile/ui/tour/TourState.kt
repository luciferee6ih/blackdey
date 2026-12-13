package com.uacspoofer.mobile.ui.tour

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.uacspoofer.mobile.ui.shell.Route
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Saved "has seen the first-run flow" flag. */
internal object TourPrefs {
    private const val PREFS = "simorgh_shell_v1"
    private const val KEY = "onboarding_v2_done"
    /** Flag of the earlier page-by-page welcome: people who saw it are not shown the new flow on their own. */
    private const val LEGACY_KEY = "tour_done"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isDone(context: Context): Boolean = prefs(context).let { it.getBoolean(KEY, false) || it.getBoolean(LEGACY_KEY, false) }

    fun markDone(context: Context) {
        prefs(context).edit().putBoolean(KEY, true).putBoolean(LEGACY_KEY, true).apply()
    }
}

/** "Replay the tour" from a screen that has no direct handle on the shell (Settings). */
object TourBus {
    private val requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val replays: SharedFlow<Unit> = requests.asSharedFlow()
    fun replay() {
        requests.tryEmit(Unit)
    }
}

enum class OnboardingPhase { NONE, WELCOME, INTRO, TOUR }

/**
 * State of the first-run flow. It is created ABOVE the shell theme (which re-keys its whole
 * content when the language changes), so picking English or Persian on the welcome screen does
 * not throw the flow back to its start.
 */
@Stable
class TourState internal constructor(private val appContext: Context, firstRun: Boolean) {
    var phase by mutableStateOf(if (firstRun) OnboardingPhase.WELCOME else OnboardingPhase.NONE)
        private set
    var introPage by mutableIntStateOf(0)
    var step by mutableIntStateOf(0)
        private set
    /** +1 when the last move was forward, -1 when back: missing parts are skipped the same way. */
    var direction by mutableIntStateOf(1)
        private set
    val steps: List<TourStep> = TourSteps.ALL

    val active: Boolean get() = phase != OnboardingPhase.NONE

    /** The welcome entrance plays once; a language switch rebuilds the screen without replaying it. */
    var welcomeAnimated: Boolean = false

    fun restartWelcome() {
        phase = OnboardingPhase.WELCOME
    }

    fun toIntro() {
        introPage = 0
        phase = OnboardingPhase.INTRO
    }

    fun startTour() {
        step = 0
        direction = 1
        phase = OnboardingPhase.TOUR
    }

    fun replay() = startTour()

    fun next() {
        if (step >= steps.lastIndex) finish() else { direction = 1; step += 1 }
    }

    fun previous() {
        if (step > 0) { direction = -1; step -= 1 }
    }

    /** Skips a step whose part is not on screen, in the direction the user was going. */
    fun skipMissing() {
        if (direction >= 0) next() else if (step > 0) previous() else { direction = 1; next() }
    }

    fun finish() {
        TourPrefs.markDone(appContext)
        phase = OnboardingPhase.NONE
    }
}

@Composable
fun rememberTourState(): TourState {
    val context = LocalContext.current
    // Custom entry/splash/first-run flow removed (owner, 2026-12-13): never auto-start the
    // welcome/tour on launch, so the app opens straight to the normal screen. The tour is still
    // available on demand via TourState.replay()/TourBus (Settings / Guide tab).
    return remember(context) { TourState(context.applicationContext, firstRun = false) }
}

/** How the tour moves the shell: which bottom tab shows and which full-screen pages are open. */
class TourNav(
    val tab: () -> Int,
    val setTab: (Int) -> Unit,
    val pages: () -> List<Route>,
    val setPages: (List<Route>) -> Unit,
)

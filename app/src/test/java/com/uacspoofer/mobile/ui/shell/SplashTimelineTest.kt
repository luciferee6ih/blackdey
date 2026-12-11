package com.uacspoofer.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashTimelineTest {
    @Test fun introBuildsUpThenSettles() {
        val start = SplashTimeline.frame(0f)
        assertEquals(0f, start.markAlpha, 1e-4f)
        assertEquals(0f, start.ringSweep, 1e-3f)
        val settled = SplashTimeline.frame(SplashTimeline.INTRO_MS)
        assertEquals(360f, settled.ringSweep, 0.5f)
        assertEquals(1f, settled.markAlpha, 1e-3f)
        assertEquals(1f, settled.markScale, 1e-3f)
        assertEquals(1f, settled.wordAlpha, 1e-3f)
        assertEquals(0f, settled.exit, 1e-4f)
    }

    @Test fun holdKeepsMovingWithoutFadingOut() {
        val a = SplashTimeline.frame(3000f)
        val b = SplashTimeline.frame(3400f)
        assertTrue(b.globePhase > a.globePhase)
        assertTrue(a.ringAlpha != b.ringAlpha)
        assertEquals(0f, b.exit, 1e-4f)
        assertTrue(SplashTimeline.frame(4000f).glowAlpha > SplashTimeline.frame(SplashTimeline.INTRO_MS).glowAlpha - 1e-4f)
    }

    @Test fun fadesOutBetween4600And5000() {
        assertEquals(0f, SplashTimeline.frame(4600f).exit, 1e-4f)
        assertTrue(SplashTimeline.frame(4800f).exit in 0.05f..0.95f)
        assertEquals(1f, SplashTimeline.frame(5000f).exit, 1e-4f)
    }

    @Test fun reducedIsAShortStaticFade() {
        val mid = SplashTimeline.reduced(300f)
        assertEquals(0f, mid.exit, 1e-4f)
        assertEquals(SplashTimeline.frame(SplashTimeline.INTRO_MS).globePhase, mid.globePhase, 1e-5f)
        assertEquals(1f, SplashTimeline.reduced(0f).exit, 1e-4f)
        assertEquals(1f, SplashTimeline.reduced(SplashTimeline.REDUCED_MS).exit, 1e-4f)
    }
}

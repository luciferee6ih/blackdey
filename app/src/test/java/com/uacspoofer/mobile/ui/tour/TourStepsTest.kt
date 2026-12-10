package com.uacspoofer.mobile.ui.tour

import androidx.compose.ui.geometry.Rect
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TourStepsTest {
    private val steps = TourSteps.ALL

    @Test fun nineteenStepsWithUniqueKeys() {
        assertEquals(19, steps.size)
        assertEquals(steps.size, steps.map { it.key }.toSet().size)
    }

    @Test fun everyStepCoversTheBrief() {
        val keys = steps.map { it.key }
        listOf("connect", "location", "speed", "map", "nav_engines", "engine_settings", "servers", "speed_test", "guide_why", "design", "settings", "addons", "channel")
            .forEach { assertTrue("missing $it", it in keys) }
        assertTrue(steps.last().channel)
        assertTrue("last step must always show", !steps.last().skipIfMissing)
    }

    @Test fun tabsAreValidAndTargetsSet() {
        steps.forEach { s ->
            assertTrue(s.key, s.tab in 0..4)
            if (!s.channel) assertTrue(s.key, s.targets.isNotEmpty())
        }
    }

    @Test fun homeCardIdsMatchConstants() {
        assertEquals(TourIds.LOCATION, TourIds.homeCard("LOCATION"))
        assertEquals(TourIds.MAP, TourIds.homeCard("MAP"))
        assertEquals(TourIds.SPEED, TourIds.homeCard("SPEED"))
        assertEquals(TourIds.SHORTCUTS, TourIds.homeCard("SHORTCUTS"))
    }

    @Test fun everyPersianTextHasEnglish() {
        val en = File("src/main/assets/i18n/en.json").takeIf { it.exists() } ?: File("app/src/main/assets/i18n/en.json")
        val exact = JSONObject(en.readText()).getJSONObject("exact")
        steps.forEach { s ->
            assertTrue("title ${s.key}", exact.has(s.title))
            assertTrue("body ${s.key}", exact.has(s.body))
        }
        listOf("رد کردن آموزش", "بعدی", "قبلی", "شروع", "عضویت در کانال", "به بلک دی خوش آمدید", "شروع آموزش", "ادامه", "بعداً")
            .forEach { assertTrue(it, exact.has(it)) }
    }

    @Test fun cardGoesBelowWhenTargetIsHigh() {
        val (side, top) = placeTourCard(Rect(0f, 100f, 400f, 200f), 300f, 40f, 1800f, 60f)
        assertEquals(CardSide.BELOW, side)
        assertEquals(260f, top, 0.01f)
    }

    @Test fun cardGoesAboveWhenTargetIsLow() {
        val (side, top) = placeTourCard(Rect(0f, 1500f, 400f, 1650f), 300f, 40f, 1800f, 60f)
        assertEquals(CardSide.ABOVE, side)
        assertEquals(1140f, top, 0.01f)
    }

    @Test fun cardCentredWithoutTarget() {
        val (side, top) = placeTourCard(null, 200f, 0f, 1000f, 60f)
        assertEquals(CardSide.CENTER, side)
        assertEquals(400f, top, 0.01f)
    }

    @Test fun cardStaysInsideSafeArea() {
        val (_, top) = placeTourCard(Rect(0f, 0f, 400f, 1700f), 300f, 40f, 1800f, 60f)
        assertTrue(top >= 40f && top + 300f <= 1800f)
    }

    @Test fun noScrollWhenTargetAndCardFit() {
        assertEquals(0f, tourScrollDelta(Rect(0f, 300f, 400f, 500f), 300f, 40f, 1600f, 60f, 16f), 0.01f)
    }

    @Test fun scrollsUpTargetBelowFold() {
        val d = tourScrollDelta(Rect(0f, 1700f, 400f, 1900f), 300f, 40f, 1600f, 60f, 16f)
        assertTrue(d > 0f)
        val newTop = 1700f - d
        assertTrue(newTop + 200f <= 1600f - 16f + 0.01f)
        assertTrue(newTop - 40f >= 360f - 0.01f || 1600f - (newTop + 200f) >= 360f - 0.01f)
    }

    @Test fun scrollsDownTargetAboveTop() {
        val d = tourScrollDelta(Rect(0f, -300f, 400f, -100f), 300f, 40f, 1600f, 60f, 16f)
        assertTrue(d < 0f)
    }
}

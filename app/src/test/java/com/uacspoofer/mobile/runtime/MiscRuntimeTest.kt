package com.uacspoofer.mobile.runtime

import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiscRuntimeTest {
    @Test fun bitmapSampleKeepsTheLongSideAboveTheTarget() {
        assertEquals(1, BitmapBudget.sampleSize(1200, 800, 1600))
        assertEquals(2, BitmapBudget.sampleSize(4000, 3000, 1600))
        assertEquals(2, BitmapBudget.sampleSize(3200, 3200, 1600))
        assertEquals(4, BitmapBudget.sampleSize(8000, 6000, 1600))
        assertEquals(1, BitmapBudget.sampleSize(0, 0, 1600))
    }

    @Test fun activeWorkCountsJobsUntilTheyComplete() {
        ActiveWork.clearForTest()
        val a = Job()
        val b = Job()
        ActiveWork.track("stats", a)
        ActiveWork.track("notif", b)
        ActiveWork.track("notif", Job().also { it.complete() })
        assertEquals(2, ActiveWork.count())
        assertEquals(listOf("notif", "stats"), ActiveWork.names())
        a.complete()
        b.cancel()
        assertEquals(0, ActiveWork.count())
        assertTrue(ActiveWork.summary().startsWith("jobs=0 [] procs="))
    }
}

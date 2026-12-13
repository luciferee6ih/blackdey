package com.uacspoofer.mobile.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateGateTest {

    private val up = UpdateGate.Status.Unknown

    @Test fun blocksWhenBelowMinimum() {
        val s = UpdateGate.evaluate(
            """{"minVersionCode":20,"url":"https://x/dl"}""", currentCode = 10, prior = up,
        )
        assertTrue(s is UpdateGate.Status.UpdateRequired)
        assertEquals("https://x/dl", (s as UpdateGate.Status.UpdateRequired).url)
    }

    @Test fun allowsWhenEqualOrAbove() {
        assertEquals(
            UpdateGate.Status.UpToDate,
            UpdateGate.evaluate("""{"minVersionCode":10}""", currentCode = 10, prior = up),
        )
        assertEquals(
            UpdateGate.Status.UpToDate,
            UpdateGate.evaluate("""{"minVersionCode":5}""", currentCode = 10, prior = up),
        )
    }

    @Test fun failsOpenOnUnreachableOrGarbage() {
        assertEquals(UpdateGate.Status.UpToDate, UpdateGate.evaluate(null, 10, up))
        assertEquals(UpdateGate.Status.UpToDate, UpdateGate.evaluate("not json", 10, up))
    }

    @Test fun defaultDownloadUrlWhenMissing() {
        val s = UpdateGate.evaluate("""{"minVersionCode":99}""", currentCode = 10, prior = up)
        assertTrue((s as UpdateGate.Status.UpdateRequired).url.contains("luciferee6ih/blackdey"))
    }

    @Test fun neverDowngradesAKnownBlock() {
        val blocked = UpdateGate.Status.UpdateRequired("https://x/dl")
        // Even a later "up to date" manifest does not unblock within a session.
        assertEquals(blocked, UpdateGate.evaluate("""{"minVersionCode":1}""", 10, blocked))
    }
}

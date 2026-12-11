package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A late stop from an older WARP UAC session must leave the shared engine to the newer one. */
class PowSessionsTest {
    @Test fun onlyTheNewestClaimOwnsTheSharedEngine() {
        val old = PowSessions.claim()
        assertTrue(PowSessions.owns(old))
        val newer = PowSessions.claim() // new connect, possibly in a new service instance
        assertFalse(PowSessions.owns(old)) // the stuck teardown that returns late
        assertTrue(PowSessions.owns(newer))
    }

    @Test fun aCoordinatorThatNeverConnectedDoesNotOwnAnotherSession() {
        PowSessions.claim()
        assertFalse(PowSessions.owns(0L))
    }
}

package com.uacspoofer.mobile.engine.argo

import org.junit.Assert.assertEquals
import org.junit.Test

class ArgoTest {
    /** Nothing is fetched until the owner or the user sets a collector. */
    @Test fun collectorShipsEmpty() {
        assertEquals("", Argo.OWNER_COLLECTOR_URL)
    }
}

package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.shape.ShapeBook
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectShapeConfigTest {
    @Test
    fun mapsPureFragmentRecipesToXrayFinalmask() {
        val s01 = ShapeBook.findById("s01")!!
        assertTrue(s01.mapsCleanlyToXray)
        val stage = DirectShapeConfig.toFragmentStageJson(s01)
        assertNotNull(stage)
        assertTrue(stage!!.contains("\"packets\":\"tlshello\""))
        assertTrue(stage.contains("\"lengths\":[\"8-20\"]"))
    }

    @Test
    fun leavesRelayRecipesUnmappedForXrayFragment() {
        val s03 = ShapeBook.findById("s03")!!
        assertFalse(s03.mapsCleanlyToXray)
        assertNull(DirectShapeConfig.toFragmentStageJson(s03))
        val outbound = DirectShapeConfig.buildTcpOutboundJson(
            tag = "direct-tls",
            recipe = s03,
            sockoptJson = "\"sockopt\":{\"domainStrategy\":\"UseIPv4v6\"}",
            relayDialerTag = "direct-shape-relay",
        )
        assertTrue(outbound.contains("\"dialerProxy\":\"direct-shape-relay\""))
    }
}

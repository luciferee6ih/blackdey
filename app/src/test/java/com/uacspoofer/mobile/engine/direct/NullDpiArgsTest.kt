package com.uacspoofer.mobile.engine.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NullDpiArgsTest {
    @Test
    fun buildsServeArgs() {
        assertEquals(
            listOf("serve", "--port", "0", "--socks-port", "18845", "--strategy", "oob:+sni", "--parent-pid", "4321"),
            NullDpiArgs.buildServe(socksPort = 18845, parentPid = 4321L),
        )
    }

    @Test
    fun rejectsRootFakeStrategyOrBadPort() {
        assertThrows(IllegalArgumentException::class.java) {
            NullDpiArgs.buildServe(18845, 4321L, "fake/oob:+sni")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NullDpiArgs.buildServe(0, 4321L)
        }
    }
}


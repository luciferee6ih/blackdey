package com.uacspoofer.mobile.engine.snowflake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnowflakeTorrcTest {
    @Test
    fun officialPlansWhenTheUserGaveNothing() {
        val plans = SnowflakeTorrc.plans("")
        assertEquals(listOf("snowflake:official", "snowflake:wide-ice"), plans.map { it.key })
        assertEquals(2, plans[0].bridges.size)
        assertTrue(plans[0].bridges.all { it.startsWith("snowflake 192.0.2.") && "url=https://1098762253.rsc.cdn77.org/" in it })
        assertTrue(plans[1].bridges.all { "ice=${SnowflakeTorrc.WIDE_ICE} " in it })
    }

    @Test
    fun userLinesComeFirstAndJunkIsIgnored() {
        val text = """
            Bridge snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://example.com/ fronts=a.example
            obfs4 192.0.2.9:443 ABC cert=x
            hello
        """.trimIndent()
        assertEquals(1, SnowflakeTorrc.parse(text).size)
        val plans = SnowflakeTorrc.plans(text)
        assertEquals(3, plans.size)
        assertTrue(plans[0].key.startsWith("snowflake:own:"))
    }

    @Test
    fun torrcRunsTheClientAsManagedTransport() {
        val rc = SnowflakeTorrc.render("/d", 9150, listOf("/lib/libsnowflake.so"), SnowflakeTorrc.OFFICIAL, "/d/sf.log")
        assertTrue("SocksPort 127.0.0.1:9150" in rc)
        assertTrue("UseBridges 1" in rc)
        assertTrue("ClientTransportPlugin snowflake exec /lib/libsnowflake.so -log /d/sf.log" in rc)
        assertEquals(2, rc.lines().count { it.startsWith("Bridge snowflake ") })
        assertEquals(45, SnowflakeTorrc.bootstrapPercent("Dec 04 [notice] Bootstrapped 45% (loading_descriptors): x"))
    }

    @Test
    fun inAppClientIsReachedOverSocks() {
        val rc = SnowflakeTorrc.render("/d", 9150, emptyList(), SnowflakeTorrc.OFFICIAL, "/d/sf.log", ptSocks = "127.0.0.1:43123")
        assertTrue("ClientTransportPlugin snowflake socks5 127.0.0.1:43123" in rc)
        assertTrue(rc.lines().none { it.contains(" exec ") })
        assertEquals("127.0.0.1:43123", SnowflakeTorrc.cmethodAddress("CMETHOD snowflake socks5 127.0.0.1:43123"))
        assertEquals(null, SnowflakeTorrc.cmethodAddress("CMETHOD snowflake socks5 10.0.0.1:43123"))
        assertEquals(null, SnowflakeTorrc.cmethodAddress("CMETHODS DONE"))
    }
}

package com.uacspoofer.mobile.simorgh.servers

import com.uacspoofer.mobile.engine.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerListTest {
    private fun row(
        id: String,
        title: String = id,
        protocol: String = "vless",
        ping: Long? = null,
        tcp: Long? = null,
        failed: Boolean = false,
        tcpFailed: Boolean = false,
        order: Int = 0,
        dup: String = "",
        sub: String = "",
        unsupported: Boolean = false,
        country: String = "",
    ) = FastRow(
        key = "cfg:$id", engine = EngineMode.XRAY_CF,
        source = if (sub.isEmpty()) RowSource.CONFIG else RowSource.SUBSCRIPTION,
        countryCode = country, title = title, tag = "", profileId = id, pingMs = ping, failed = failed,
        tcpMs = tcp, tcpFailed = tcpFailed, order = order, dupKey = dup, subscriptionId = sub, unsupported = unsupported,
        protocol = protocol, host = "$id.example.com",
    )

    @Test fun pingSortPutsRealThenTcpThenUntestedThenDead() {
        val rows = listOf(
            row("dead", failed = true, order = 0),
            row("untested", order = 1),
            row("tcp", tcp = 40, order = 2),
            row("real-slow", ping = 900, order = 3),
            row("real-fast", ping = 120, order = 4),
            row("bad", unsupported = true, order = 5),
        )
        assertEquals(listOf("real-fast", "real-slow", "tcp", "untested", "dead", "bad"), ServerList.sort(rows, ConfigSort.PING).map { it.profileId })
    }

    @Test fun nameAndAddedSorts() {
        val rows = listOf(row("b", "beta", order = 1), row("a", "Alpha", order = 2), row("c", "charlie", order = 0))
        assertEquals(listOf("a", "b", "c"), ServerList.sort(rows, ConfigSort.NAME).map { it.profileId })
        assertEquals(listOf("c", "b", "a"), ServerList.sort(rows, ConfigSort.ADDED).map { it.profileId })
    }

    @Test fun filterByQueryAndProtocol() {
        val rows = listOf(row("1", "Frankfurt WS", "vless", country = "DE"), row("2", "Tokyo", "vmess", country = "JP"), row("3", "Paris", "trojan", country = "FR"))
        assertEquals(listOf("1"), ServerList.filter(rows, "frank", null).map { it.profileId })
        assertEquals(listOf("2"), ServerList.filter(rows, "", "vmess").map { it.profileId })
        assertEquals(listOf("3"), ServerList.filter(rows, "فرانسه", null) { if (it == "FR") "فرانسه" else "" }.map { it.profileId })
        assertEquals(listOf("2"), ServerList.filter(rows, "vmess", null).map { it.profileId })
        assertEquals(listOf("1"), ServerList.filter(rows, "1.example", null).map { it.profileId })
    }

    @Test fun bestPrefersRealDelayOverTcp() {
        val rows = listOf(row("a", tcp = 10), row("b", ping = 300), row("c", ping = 150), row("x", ping = 5, unsupported = true))
        assertEquals("c", ServerList.best(rows)?.profileId)
        assertEquals("a", ServerList.best(listOf(row("a", tcp = 10), row("d", tcp = 30)))?.profileId)
        assertNull(ServerList.best(listOf(row("u"), row("f", failed = true))))
    }

    @Test fun deadIdsAreFailedOrUnsupportedOnly() {
        val rows = listOf(
            row("ok", ping = 100), row("failed", failed = true), row("tcpOnlyFailed", tcpFailed = true),
            row("tcpFailedButRealOk", ping = 200, tcpFailed = true), row("unsupported", unsupported = true), row("untested"),
        )
        assertEquals(setOf("failed", "tcpOnlyFailed", "unsupported"), ServerList.deadIds(rows))
    }

    @Test fun duplicatesKeepOwnConfigThenFastest() {
        val rows = listOf(
            row("subFast", ping = 50, dup = "k1", sub = "s1"),
            row("own", ping = 400, dup = "k1"),
            row("other", dup = "k2"),
            row("a", ping = 300, dup = "k3", sub = "s1", order = 1),
            row("b", ping = 100, dup = "k3", sub = "s2", order = 2),
            row("noKey"),
        )
        assertEquals(setOf("subFast", "a"), ServerList.duplicateIds(rows))
    }

    @Test fun protocolsInListOrderAndLabels() {
        val rows = listOf(row("1", protocol = "trojan"), row("2", protocol = "vless"), row("3", protocol = "socks"), row("4", protocol = "vless"))
        assertEquals(listOf("vless", "trojan", "socks"), ServerList.protocolsIn(rows))
        assertEquals("VMess", ServerList.protocolLabel("vmess"))
        assertEquals("SOCKS", ServerList.protocolLabel("socks"))
        assertTrue(ServerList.protocolLabel("").isEmpty())
    }
}

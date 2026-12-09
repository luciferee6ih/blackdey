package com.uacspoofer.mobile.engine.softether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftEtherGateListTest {
    @Test
    fun parsesValidRowsAndSkipsBadRows() {
        val csv = """
            *vpn_servers
            #HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64
            public-vpn-101,203.0.113.10,150000,12,80000000,Japan,JP,42,3600000,1000,9999999,2weeks,op1,,ZmFrZQ==
            public-vpn-102,198.51.100.25,120000,-,50000000,United States,US,10,120000,200,500000,2weeks,op2,,
            bad-truncated,203.0.113.11,100
            ,203.0.113.12,100,10,1000,Japan,JP,1,1,1,1,2weeks,op,,
            bad-ip-octets,999.0.0.1,100,10,1000,Japan,JP,1,1,1,1,2weeks,op,,
            bad-ip-blank,,100,10,1000,Japan,JP,1,1,1,1,2weeks,op,,
            duplicate-ip,203.0.113.10,90000,20,1000,Japan,JP,1,1,1,1,2weeks,op,,
            *
        """.trimIndent()

        val result = SoftEtherGateList.parse(csv)

        assertEquals(2, result.size)

        val first = result[0]
        assertEquals("203.0.113.10", first.host)
        assertEquals(443, first.port)
        assertEquals("VPNGATE", first.hub)
        assertEquals("vpn", first.username)
        assertEquals("vpn", first.password)
        assertEquals(SoftEtherTransport.TCP, first.transport)
        assertEquals("VPN Gate public-vpn-101 (JP)", first.label)

        val second = result[1]
        assertEquals("198.51.100.25", second.host)
        assertEquals(443, second.port)
        assertEquals("VPNGATE", second.hub)
        assertEquals("vpn", second.username)
        assertEquals("vpn", second.password)
        assertEquals(SoftEtherTransport.TCP, second.transport)
        assertEquals("VPN Gate public-vpn-102 (US)", second.label)
    }

    @Test
    fun returnsEmptyListForHeaderOnlyOrBlankCsv() {
        assertTrue(SoftEtherGateList.parse("").isEmpty())
        assertTrue(SoftEtherGateList.parse("*vpn_servers\n#HostName,IP\n*").isEmpty())
    }

    @Test
    fun handlesInvalidCountryCodeWithoutDroppingRow() {
        val row = "vpn-host,192.0.2.55,100,10,1000,Unknown,INVALID,1,1,1,1,2weeks,op,,dummy"
        val result = SoftEtherGateList.parse(row)

        assertEquals(1, result.size)
        assertEquals("VPN Gate vpn-host", result[0].label)
    }
}

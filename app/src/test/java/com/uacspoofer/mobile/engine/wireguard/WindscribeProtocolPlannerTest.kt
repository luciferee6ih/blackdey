package com.uacspoofer.mobile.engine.wireguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindscribeProtocolPlannerTest {

    @Test
    fun defaults_useWireGuardUdpAndExpectedFallbackOrderAndOnlyDerivablePorts() {
        val settings = WindscribeSettings()
        assertEquals(WindscribeProtocol.WIREGUARD_UDP, settings.protocol)
        assertNull(settings.port)
        assertEquals(
            listOf(
                WindscribeProtocol.WIREGUARD_UDP,
                WindscribeProtocol.STEALTH,
                WindscribeProtocol.WSTUNNEL,
            ),
            settings.autoFallbackOrder,
        )

        assertEquals(listOf(WsApi.WG_PORT), WindscribeProtocol.WIREGUARD_UDP.ports)
        assertTrue(WindscribeProtocol.STEALTH.ports.isEmpty())
        assertTrue(WindscribeProtocol.WSTUNNEL.ports.isEmpty())
    }

    @Test
    fun planAttempts_ordersSelectedProtocolFirstAndMarksNonDerivableAsNonExecutable() {
        val settings = WindscribeSettings(
            protocol = WindscribeProtocol.STEALTH,
            port = null,
            autoFallbackOrder = WindscribeProtocol.DEFAULT_FALLBACK_ORDER,
        )

        val all = WindscribeProtocolPlanner.planAttempts(settings)
        assertEquals(
            listOf(
                WindscribeProtocol.STEALTH,
                WindscribeProtocol.WIREGUARD_UDP,
                WindscribeProtocol.WSTUNNEL,
            ),
            all.map { it.protocol },
        )

        assertFalse(all[0].executable)
        assertNull(all[0].port)
        assertTrue(all[0].skipReason.orEmpty().contains("TODO"))

        assertTrue(all[1].executable)
        assertEquals(WsApi.WG_PORT, all[1].port)

        assertFalse(all[2].executable)
        assertNull(all[2].port)
        assertTrue(all[2].skipReason.orEmpty().contains("TODO"))

        val executable = WindscribeProtocolPlanner.executableAttempts(settings)
        assertEquals(1, executable.size)
        assertEquals(WindscribeProtocol.WIREGUARD_UDP, executable.single().protocol)
        assertEquals(WsApi.WG_PORT, executable.single().port)
    }

    @Test
    fun planAttempts_prioritizesConfiguredPortAndDeduplicatesWithDerivedPort() {
        val custom = WindscribeSettings(
            protocol = WindscribeProtocol.WIREGUARD_UDP,
            port = 51820,
            autoFallbackOrder = listOf(WindscribeProtocol.WIREGUARD_UDP, WindscribeProtocol.WSTUNNEL),
        )
        val executable = WindscribeProtocolPlanner.executableAttempts(custom)
        assertEquals(listOf(51820, WsApi.WG_PORT), executable.map { it.port })

        val sameAsDerived = custom.copy(port = WsApi.WG_PORT)
        assertEquals(listOf(WsApi.WG_PORT), WindscribeProtocolPlanner.executableAttempts(sameAsDerived).map { it.port })
    }

    @Test
    fun planAttempts_respectsEmptyFallbackOrderAndSuppliedDerivedPorts() {
        val noFallback = WindscribeSettings(
            protocol = WindscribeProtocol.WIREGUARD_UDP,
            autoFallbackOrder = emptyList(),
        )
        assertEquals(listOf(WindscribeProtocol.WIREGUARD_UDP), WindscribeProtocolPlanner.planOrder(noFallback))

        val futurePorts = mapOf(
            WindscribeProtocol.WIREGUARD_UDP to listOf(443),
            WindscribeProtocol.STEALTH to listOf(443, 8443),
            WindscribeProtocol.WSTUNNEL to listOf(443),
        )
        val allSupported = WindscribeProtocol.entries.toSet()
        val executable = WindscribeProtocolPlanner.executableAttempts(
            settings = WindscribeSettings(),
            availablePorts = futurePorts,
            supportedProtocols = allSupported,
        )
        assertEquals(
            listOf(
                WindscribeProtocol.WIREGUARD_UDP to 443,
                WindscribeProtocol.STEALTH to 443,
                WindscribeProtocol.STEALTH to 8443,
                WindscribeProtocol.WSTUNNEL to 443,
            ),
            executable.map { it.protocol to it.port },
        )
    }

    @Test
    fun fallbackOrderEncodingAndDecoding_roundTripsAndHandlesNullEmptyAndUnknownIds() {
        val order = listOf(WindscribeProtocol.WSTUNNEL, WindscribeProtocol.STEALTH, WindscribeProtocol.WSTUNNEL)
        val encoded = WindscribeSettings.encodeFallbackOrder(order)
        assertEquals("wstunnel,stealth", encoded)
        assertEquals(listOf(WindscribeProtocol.WSTUNNEL, WindscribeProtocol.STEALTH), WindscribeSettings.decodeFallbackOrder(encoded))

        assertEquals(WindscribeProtocol.DEFAULT_FALLBACK_ORDER, WindscribeSettings.decodeFallbackOrder(null))
        assertEquals(emptyList<WindscribeProtocol>(), WindscribeSettings.decodeFallbackOrder(""))
        assertEquals(listOf(WindscribeProtocol.STEALTH), WindscribeSettings.decodeFallbackOrder("unknown,stealth,unknown"))
        assertEquals(WindscribeProtocol.DEFAULT_FALLBACK_ORDER, WindscribeSettings.decodeFallbackOrder("unknown_only"))
    }
}

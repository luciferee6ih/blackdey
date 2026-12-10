package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.vpn.AdaptiveDnsResolver
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectStrategyTest {
    private val sockoptSample = """"sockopt":{"domainStrategy":"UseIPv4v6","tcpFastOpen":true,"tcpKeepAliveInterval":15}"""

    @Test
    fun fragmentRandomJsonShapeAndBounds() {
        repeat(50) { seed ->
            val s = DirectStrategy.create(DirectStrategyKind.FRAGMENT_RANDOM, Random(seed))
                as DirectStrategy.FragmentRandom
            assertTrue(s.lengthMin in DirectStrategy.FragmentRandom.LENGTH_MIN_LOW..DirectStrategy.FragmentRandom.LENGTH_MIN_HIGH)
            assertTrue(s.lengthMax in s.lengthMin..DirectStrategy.FragmentRandom.LENGTH_MAX_HIGH)
            assertTrue(s.delayMinMs in DirectStrategy.FragmentRandom.DELAY_MIN_LOW..DirectStrategy.FragmentRandom.DELAY_MIN_HIGH)
            assertTrue(s.delayMaxMs in s.delayMinMs..DirectStrategy.FragmentRandom.DELAY_MAX_HIGH)
            assertTrue(s.maxSplit in DirectStrategy.FragmentRandom.MAX_SPLIT_LOW..DirectStrategy.FragmentRandom.MAX_SPLIT_HIGH)
            assertFalse(s.blockQuic)

            val tcpJson = s.buildTcpOutboundJson("direct-tls", sockoptSample)
            assertTrue(tcpJson.contains(""""tag":"direct-tls""""))
            assertTrue(tcpJson.contains(""""protocol":"freedom""""))
            assertTrue(tcpJson.contains(""""packets":"tlshello""""))
            assertTrue(tcpJson.contains(""""lengths":["${s.lengthMin}-${s.lengthMax}"]"""))
            assertTrue(tcpJson.contains(""""delays":["${s.delayMinMs}-${s.delayMaxMs}"]"""))
            assertTrue(tcpJson.contains(""""maxSplit":"${s.maxSplit}""""))
            assertNull(s.buildUdpOutboundJson("direct-udp-noise", sockoptSample))
        }
    }

    @Test
    fun recordSplitJsonShapeAndBounds() {
        repeat(50) { seed ->
            val s = DirectStrategy.create(DirectStrategyKind.RECORD_SPLIT, Random(seed))
                as DirectStrategy.RecordSplit
            assertTrue(s.lengthMin in DirectStrategy.RecordSplit.LENGTH_MIN_LOW..DirectStrategy.RecordSplit.LENGTH_MIN_HIGH)
            assertTrue(s.lengthMax in s.lengthMin..DirectStrategy.RecordSplit.LENGTH_MAX_HIGH)
            assertTrue(s.delayMinMs in DirectStrategy.RecordSplit.DELAY_MIN_LOW..DirectStrategy.RecordSplit.DELAY_MIN_HIGH)
            assertTrue(s.delayMaxMs in s.delayMinMs..DirectStrategy.RecordSplit.DELAY_MAX_HIGH)
            assertTrue(s.maxSplit in DirectStrategy.RecordSplit.MAX_SPLIT_LOW..DirectStrategy.RecordSplit.MAX_SPLIT_HIGH)

            val tcpJson = s.buildTcpOutboundJson("direct-tls", sockoptSample)
            assertTrue(tcpJson.contains(""""packets":"1-3""""))
            assertTrue(tcpJson.contains(""""lengths":["${s.lengthMin}-${s.lengthMax}"]"""))
            assertTrue(tcpJson.contains(""""delays":["${s.delayMinMs}-${s.delayMaxMs}"]"""))
            assertNull(s.buildUdpOutboundJson("direct-udp-noise", sockoptSample))
        }
    }

    @Test
    fun udpNoiseJsonShapeAndBounds() {
        repeat(30) { seed ->
            val s = DirectStrategy.create(DirectStrategyKind.NOISE, Random(seed))
                as DirectStrategy.UdpNoise
            assertTrue(s.resetSec in DirectStrategy.UdpNoise.RESET_MIN_SEC..DirectStrategy.UdpNoise.RESET_MAX_SEC)
            assertTrue(s.noises.size in DirectStrategy.UdpNoise.MIN_ITEMS..DirectStrategy.UdpNoise.MAX_ITEMS)
            assertTrue(s.noises.any { it.payload is NoisePayload.Rand })
            assertTrue(s.noises.any { it.payload is NoisePayload.Base64Payload })
            for (item in s.noises) {
                assertTrue(item.delayMinMs in NoiseEntry.MIN_DELAY_MS..NoiseEntry.MAX_DELAY_MS)
                assertTrue(item.delayMaxMs in item.delayMinMs..NoiseEntry.MAX_DELAY_MS)
                when (val p = item.payload) {
                    is NoisePayload.Rand -> {
                        assertTrue(p.minBytes in NoisePayload.MIN_RAND_BYTES..NoisePayload.MAX_RAND_BYTES)
                        assertTrue(p.maxBytes in p.minBytes..NoisePayload.MAX_RAND_BYTES)
                    }
                    is NoisePayload.Base64Payload -> {
                        val raw = Base64.getDecoder().decode(p.data)
                        assertTrue(raw.size in NoisePayload.MIN_B64_BYTES..NoisePayload.MAX_B64_BYTES)
                    }
                }
            }
            val udpJson = s.buildUdpOutboundJson("direct-udp-noise", sockoptSample)
            assertNotNull(udpJson)
            assertTrue(udpJson!!.contains(""""type":"noise""""))
            assertTrue(udpJson.contains(""""reset":"${s.resetSec}""""))
            assertTrue(udpJson.contains(""""rand":"""))
            assertTrue(udpJson.contains(""""base64":"""))
        }
    }

    @Test
    fun tcpOnlyDisablesQuicAndBuildsTlsFragment() {
        val s = DirectStrategy.create(DirectStrategyKind.TCP_ONLY, Random(7))
            as DirectStrategy.TcpOnly
        assertTrue(s.blockQuic)
        val tcpJson = s.buildTcpOutboundJson("direct-tls", sockoptSample)
        assertTrue(tcpJson.contains(""""packets":"tlshello""""))
        assertNull(s.buildUdpOutboundJson("direct-udp-noise", sockoptSample))

        val config = DirectXrayConfig.build(
            strategy = s,
            raw = DirectEngineSettings.DEFAULT,
            socksAddress = "127.0.0.1",
            socksPort = 10808,
            tunMtu = 1500,
            nativeTun = false,
            hasWorkingIpv6 = true,
            tcpFastOpenSupported = true,
        )
        assertTrue(config.contains(""""protocol":["quic"],"outboundTag":"block""""))
        assertTrue(config.contains(""""network":"udp","port":"443","outboundTag":"block""""))
    }

    @Test
    fun mixedCombinesFragmentRecordSplitAndNoise() {
        val s = DirectStrategy.create(DirectStrategyKind.MIXED, Random(99))
            as DirectStrategy.Mixed
        assertFalse(s.blockQuic)
        val tcpJson = s.buildTcpOutboundJson("direct-tls", sockoptSample)
        assertTrue(tcpJson.contains(""""packets":"tlshello""""))
        assertTrue(tcpJson.contains(""""packets":"1-3""""))
        val udpJson = s.buildUdpOutboundJson("direct-udp-noise", sockoptSample)!!
        assertTrue(udpJson.contains(""""type":"noise""""))
        assertTrue(udpJson.contains(""""rand":"""))
        assertTrue(udpJson.contains(""""base64":"""))
    }

    @Test
    fun randomizationVariesAcrossSeedsAndIsDeterministicPerSeed() {
        val a1 = DirectStrategy.create(DirectStrategyKind.FRAGMENT_RANDOM, Random(12345))
        val a2 = DirectStrategy.create(DirectStrategyKind.FRAGMENT_RANDOM, Random(12345))
        assertEquals(a1, a2)

        val variants = (1..20).map { DirectStrategy.create(DirectStrategyKind.FRAGMENT_RANDOM, Random(it)) }.toSet()
        assertTrue("Expected multiple distinct randomized parameter sets", variants.size > 5)
        assertNotEquals(
            DirectStrategy.create(DirectStrategyKind.NOISE, Random(1)),
            DirectStrategy.create(DirectStrategyKind.NOISE, Random(2)),
        )
    }

    @Test
    fun configBuilderWithStrategyAppliesSpeedSockoptDnsAndOptionalGeoBypass() {
        val tmpDir = Files.createTempDirectory("geo-test").toFile()
        try {
            // Create synthetic protobuf geo files containing CATEGORY-IR and IR markers.
            File(tmpDir, "geosite.dat").writeBytes(
                byteArrayOf(0x0A, 0x0B) + "CATEGORY-IR".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x12, 0x00),
            )
            File(tmpDir, "geoip.dat").writeBytes(
                byteArrayOf(0x0A, 0x02, 'I'.code.toByte(), 'R'.code.toByte(), 0x12, 0x00),
            )

            val strategy = DirectStrategy.create(DirectStrategyKind.FRAGMENT_RANDOM, Random(42))
            val primary = AdaptiveDnsResolver("cf", "Cloudflare", "https://1.1.1.1/dns-query", emptyMap())
            val secondary = AdaptiveDnsResolver("goog", "Google", "https://8.8.8.8/dns-query", emptyMap())
            val configWithGeo = DirectXrayConfig.build(
                strategy = strategy,
                raw = DirectEngineSettings.DEFAULT,
                socksAddress = "127.0.0.1",
                socksPort = 10808,
                tunMtu = 1500,
                nativeTun = true,
                sessionDns = primary,
                secondaryDns = secondary,
                hasWorkingIpv6 = true,
                tcpFastOpenSupported = true,
                geoFilesDir = tmpDir,
            )
            assertTrue(configWithGeo.contains(""""tcpFastOpen":true"""))
            assertTrue(configWithGeo.contains(""""tcpKeepAliveInterval":15"""))
            assertTrue(configWithGeo.contains(""""domainStrategy":"UseIPv4v6""""))
            assertTrue(configWithGeo.contains(""""prioritizeIPv6":true"""))
            assertTrue(configWithGeo.contains(""""queryStrategy":"UseIP""""))
            assertTrue(configWithGeo.contains(""""disableCache":false"""))
            assertTrue(configWithGeo.contains(""""dns-unfiltered","dns-secondary","dns-cloudflare","dns-google"],"outboundTag":"direct-tls""""))
            assertTrue(configWithGeo.contains("geosite:category-ir"))
            assertTrue(configWithGeo.contains("geoip:ir"))

            // Without geo files, geosite:category-ir / geoip:ir must be skipped.
            val emptyDir = Files.createTempDirectory("geo-empty").toFile()
            try {
                val configWithoutGeo = DirectXrayConfig.build(
                    strategy = strategy,
                    raw = DirectEngineSettings.DEFAULT,
                    socksAddress = "127.0.0.1",
                    socksPort = 10808,
                    tunMtu = 1500,
                    nativeTun = false,
                    hasWorkingIpv6 = false,
                    tcpFastOpenSupported = false,
                    geoFilesDir = emptyDir,
                )
                assertFalse(configWithoutGeo.contains("geosite:category-ir"))
                assertFalse(configWithoutGeo.contains("geoip:ir"))
                assertFalse(configWithoutGeo.contains(""""tcpFastOpen":true"""))
                assertTrue(configWithoutGeo.contains(""""prioritizeIPv6":false"""))
                assertTrue(configWithoutGeo.contains(""""queryStrategy":"UseIPv4""""))
            } finally {
                emptyDir.deleteRecursively()
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}

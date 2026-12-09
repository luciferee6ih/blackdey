package com.uacspoofer.mobile.engine.pow.sni

import com.uacspoofer.mobile.engine.pow.PowCoreConfig
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import com.uacspoofer.mobile.engine.pow.PowOuterPlan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PowCoreConfigSniTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        AetherCapabilities.clearCacheForTest()
        tempDir = createTempDirectory("aether-cap-test").toFile()
    }

    @After
    fun tearDown() {
        AetherCapabilities.clearCacheForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun capabilityCheckDetectsConnectSniAsciiInLibAether() {
        val missingDir = File(tempDir, "missing").apply { mkdirs() }
        assertFalse(AetherCapabilities.supportsConnectSniInDir(missingDir))

        val oldDir = File(tempDir, "old").apply { mkdirs() }
        File(oldDir, "libaether.so").writeBytes("ELF_BINARY_WITHOUT_NEW_OPTION".toByteArray(Charsets.US_ASCII))
        assertFalse(AetherCapabilities.supportsConnectSniInDir(oldDir))

        val newDir = File(tempDir, "new").apply { mkdirs() }
        val payload = ByteArray(70_000) { 'A'.code.toByte() }
        val marker = "connect_sni".toByteArray(Charsets.US_ASCII)
        // Place across the 64 KiB chunk boundary to test streaming overlap search.
        System.arraycopy(marker, 0, payload, 65_530, marker.size)
        File(newDir, "libaether.so").writeBytes(payload)
        assertTrue(AetherCapabilities.supportsConnectSniInDir(newDir))
    }

    @Test
    fun connectSniAddedOnlyWhenCapabilityTrueAndLearnedSniDiffersFromDefault() {
        val settings = PowEngineSettings(smartSni = true, linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        val h2Plan = PowOuterPlan(listOf("masque"), "both", "h2", false, true, "MASQUE HTTP/2")
        val baseJson = """{"protocol":"masque","masque_transport":"h2","gateway":false}"""

        val withCap = PowCoreConfig.attachConnectSni(
            json = baseJson,
            protocol = "masque",
            settings = settings,
            plan = h2Plan,
            capabilitySupported = true,
            learnedSni = "chatgpt.com",
        )
        assertEquals(
            """{"protocol":"masque","masque_transport":"h2","gateway":false,"connect_sni":"chatgpt.com"}""",
            withCap,
        )

        val withoutCap = PowCoreConfig.attachConnectSni(
            json = baseJson,
            protocol = "masque",
            settings = settings,
            plan = h2Plan,
            capabilitySupported = false,
            learnedSni = "chatgpt.com",
        )
        assertEquals(baseJson, withoutCap)
        assertFalse(withoutCap.contains("connect_sni"))

        val withDefaultSni = PowCoreConfig.attachConnectSni(
            json = baseJson,
            protocol = "masque",
            settings = settings,
            plan = h2Plan,
            capabilitySupported = true,
            learnedSni = SmartSniCandidates.DEFAULT_SNI,
        )
        assertEquals(baseJson, withDefaultSni)

        val withDisabledSetting = PowCoreConfig.attachConnectSni(
            json = baseJson,
            protocol = "masque",
            settings = settings.copy(smartSni = false),
            plan = h2Plan,
            capabilitySupported = true,
            learnedSni = "chatgpt.com",
        )
        assertEquals(baseJson, withDisabledSetting)

        val h3Plan = PowOuterPlan(listOf("masque"), "v4", "h3", false, true, "MASQUE HTTP/3")
        assertNull(
            PowCoreConfig.resolveConnectSni(
                protocol = "masque",
                settings = settings,
                plan = h3Plan,
                capabilitySupported = true,
                learnedSni = "chatgpt.com",
            ),
        )
    }
}

package com.uacspoofer.mobile.engine.addon

import com.uacspoofer.mobile.engine.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineAddonsTest {
    @Test
    fun idsAndLibrariesAreUnique() {
        val all = EngineAddons.all
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.lib }.toSet().size)
        all.forEach {
            assertTrue(it.id, it.id.matches(Regex("[a-z0-9]+")))
            assertTrue(it.lib, it.lib.startsWith("lib") && it.lib.endsWith(".so"))
        }
    }

    @Test
    fun coreEnginesAreNotAddons() {
        listOf("libxray.so", "libgojni.so", "libgopsi.so", "libaether.so", "libDirect.so", "libbyedpi.so", "libtor.so", "libwebtunnel.so", "libzeptun-jni.so", "libhev-socks5-tunnel.so")
            .forEach { assertEquals(it, null, EngineAddons.forLib(it)) }
        listOf(EngineMode.XRAY_CF, EngineMode.TOR_WEBTUNNEL, EngineMode.UAC_POW, EngineMode.UAC_DIRECT, EngineMode.WIREGUARD, EngineMode.CLOUDFLARE)
            .forEach { assertTrue(it.name, EngineAddons.forMode(it).isEmpty()) }
    }

    @Test
    fun addonEnginesMapToTheirAddon() {
        assertEquals("lantern", EngineAddons.forMode(EngineMode.LANTERN).single().id)
        assertEquals("foxybox", EngineAddons.forMode(EngineMode.DONATED_QUIC).single().id)
        assertEquals("foxybox", EngineAddons.forMode(EngineMode.FOXY_FIREFOX).single().id)
        assertEquals("snowflake", EngineAddons.forMode(EngineMode.SNOWFLAKE).single().id)
        assertEquals("blackdey-addon-geph-arm64-v8a.apk", EngineAddons.fileName(EngineAddons.byId("geph")!!, "arm64-v8a"))
    }

    @Test
    fun ciScriptBuildsTheSameAddons() {
        val script = listOf(File("../ci/build-addons.sh"), File("ci/build-addons.sh")).firstOrNull { it.isFile } ?: return
        val pairs = Regex("([a-z0-9]+):(lib[A-Za-z0-9_\\-]+\\.so)").findAll(script.readText()).map { it.groupValues[1] to it.groupValues[2] }.toSet()
        assertEquals(EngineAddons.all.map { it.id to it.lib }.toSet(), pairs)
    }

    @Test
    fun onlyHttpsDownloadUrls() {
        assertTrue(AddonPrefs.isAllowedUrl(AddonPrefs.DEFAULT_BASE_URL + "x.apk"))
        assertTrue(!AddonPrefs.isAllowedUrl("http://example.com/x.apk"))
        assertTrue(!AddonPrefs.isAllowedUrl("file:///sdcard/x.apk"))
    }
}

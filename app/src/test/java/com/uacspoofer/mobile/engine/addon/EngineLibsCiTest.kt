package com.uacspoofer.mobile.engine.addon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ci/build-engine-libs.sh builds in-app libraries only for engines the app may load that way. */
class EngineLibsCiTest {
    @Test
    fun ciEngineListMatchesTheApp() {
        val script = listOf(File("../ci/build-engine-libs.sh"), File("ci/build-engine-libs.sh")).firstOrNull { it.isFile } ?: return
        val block = script.readText().substringAfter("ENGINES=\"").substringBefore("\"\n")
        val rows = block.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { it.split(":") }
        assertTrue(rows.isNotEmpty())
        rows.forEach { (id, lib) ->
            val addon = EngineAddons.byId(id)
            assertNotNull("unknown engine $id", addon)
            assertEquals(id, addon!!.lib, lib)
            assertTrue("$id is not allowed in-app", addon.inApp)
        }
        // Arman only runs exec'd (it stops by closing stdin): never a library.
        assertTrue("arman", rows.none { it[0] == "arman" })
        // Snowflake runs in-app as a managed transport tor reaches over SOCKS5.
        assertTrue("snowflake", rows.any { it[0] == "snowflake" })
        // Every in-app engine but Geph (Rust, no wrapper yet) is built.
        EngineAddons.all.filter { it.inApp && it.id != "geph" }.forEach { a -> assertTrue("${a.id} not built", rows.any { it[0] == a.id }) }
    }
}

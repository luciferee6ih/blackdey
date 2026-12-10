package com.uacspoofer.mobile.engine.direct.shape

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRecipeMemoryTest {
    @Test
    fun persistsAcrossInstancesAndRespectsBestFor() {
        val dir = Files.createTempDirectory("shape-mem-1").toFile()
        try {
            val file = File(dir, NetworkRecipeMemory.FILE_NAME)
            val mem1 = NetworkRecipeMemory(file)
            mem1.recordSuccess("cellular:mci", "s03")
            mem1.recordSuccess("cellular:mci", "s03")

            val mem2 = NetworkRecipeMemory(file)
            assertEquals("s03", mem2.bestFor("cellular:mci"))
            assertFalse(mem2.isBad("cellular:mci", "s03"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun marksBadAfterTwoFailuresAndDecaysAfter24Hours() {
        val dir = Files.createTempDirectory("shape-mem-2").toFile()
        try {
            val file = File(dir, NetworkRecipeMemory.FILE_NAME)
            var now = 1_000_000L
            val mem = NetworkRecipeMemory(file, clock = { now })

            mem.recordSuccess("wifi:abc123", "s02")
            assertEquals("s02", mem.bestFor("wifi:abc123"))

            mem.recordFailure("wifi:abc123", "s02")
            assertFalse(mem.isBad("wifi:abc123", "s02"))
            assertEquals("s02", mem.bestFor("wifi:abc123"))

            now += 1_000L
            mem.recordFailure("wifi:abc123", "s02")
            assertTrue(mem.isBad("wifi:abc123", "s02"))
            assertNull(mem.bestFor("wifi:abc123"))

            // 23 hours later: still bad
            now += 23L * 60L * 60L * 1000L
            assertTrue(mem.isBad("wifi:abc123", "s02"))

            // Past 24 hours: decayed
            now += 2L * 60L * 60L * 1000L
            assertFalse(mem.isBad("wifi:abc123", "s02"))
            assertEquals("s02", mem.bestFor("wifi:abc123"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun boundsStorageTo30Networks() {
        val dir = Files.createTempDirectory("shape-mem-3").toFile()
        try {
            val file = File(dir, NetworkRecipeMemory.FILE_NAME)
            var now = 10_000L
            val mem = NetworkRecipeMemory(file, clock = { now })

            for (i in 1..35) {
                now += 100L
                mem.recordSuccess("net-$i", "s01")
            }

            assertEquals(30, mem.networkCount())
            assertNull(mem.bestFor("net-1"))
            assertEquals("s01", mem.bestFor("net-35"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wifiKeyHashesSsidAndNeverStoresRawSsid() {
        val key = NetworkRecipeMemory.buildNetworkKey("wifi", "MySecretHomeWifi")
        assertTrue(key.startsWith("wifi:"))
        assertFalse(key.contains("MySecretHomeWifi"))
    }
}

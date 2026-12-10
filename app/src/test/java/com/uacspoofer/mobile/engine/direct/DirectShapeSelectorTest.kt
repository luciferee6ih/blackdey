package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.shape.NetworkRecipeMemory
import com.uacspoofer.mobile.engine.direct.shape.ShapeBook
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectShapeSelectorTest {
    @Test
    fun usesRememberedRecipeImmediatelyWithoutProbing() = runBlocking {
        val dir = Files.createTempDirectory("shape-sel-1").toFile()
        try {
            val memory = NetworkRecipeMemory(File(dir, NetworkRecipeMemory.FILE_NAME))
            memory.recordSuccess("cellular:mci", "s03")

            var probeCalls = 0
            val result = DirectShapeSelector.selectRecipe(
                networkKey = "cellular:mci",
                prober = { _, _ ->
                    probeCalls++
                    ShapeProbeOutcome(true, 100)
                },
                memory = memory,
            )

            assertEquals("s03", result.recipe.id)
            assertTrue(result.fromMemory)
            assertEquals(0, probeCalls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun probesUpToFourRecipesAndSavesFirstWorkingOne() = runBlocking {
        val dir = Files.createTempDirectory("shape-sel-2").toFile()
        try {
            val memory = NetworkRecipeMemory(File(dir, NetworkRecipeMemory.FILE_NAME))
            val probed = mutableListOf<String>()

            val result = DirectShapeSelector.selectRecipe(
                networkKey = "cellular:irancell",
                prober = { recipe, _ ->
                    probed += recipe.id
                    if (recipe.id == "s03") ShapeProbeOutcome(true, 120) else ShapeProbeOutcome(false)
                },
                memory = memory,
            )

            assertEquals(listOf("s01", "s02", "s03"), probed)
            assertEquals("s03", result.recipe.id)
            assertFalse(result.fromMemory)
            assertTrue(result.verifiedByProbe)
            assertEquals("s03", memory.bestFor("cellular:irancell"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stopsAfterFourFailedProbes() = runBlocking {
        val dir = Files.createTempDirectory("shape-sel-3").toFile()
        try {
            val memory = NetworkRecipeMemory(File(dir, NetworkRecipeMemory.FILE_NAME))
            val probed = mutableListOf<String>()

            val result = DirectShapeSelector.selectRecipe(
                networkKey = "wifi:unknown",
                prober = { recipe, _ ->
                    probed += recipe.id
                    ShapeProbeOutcome(false)
                },
                memory = memory,
            )

            assertEquals(4, probed.size)
            assertFalse(result.verifiedByProbe)
            assertEquals(ShapeBook.recipes.first().id, result.recipe.id)
        } finally {
            dir.deleteRecursively()
        }
    }
}

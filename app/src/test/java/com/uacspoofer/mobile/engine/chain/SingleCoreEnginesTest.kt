package com.uacspoofer.mobile.engine.chain

import com.uacspoofer.mobile.engine.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every single-core engine runs on the chain plumbing with no hop 1, and every engine is in the cycle once. */
class SingleCoreEnginesTest {
    @Test
    fun singleCoreEnginesHaveASpecWithoutHopOne() {
        val single = EngineMode.entries.filter { it.isSingleCore }
        assertTrue(single.isNotEmpty())
        single.forEach { mode ->
            val spec = ChainSpecs.of(mode)
            assertEquals(mode, spec?.mode)
            assertEquals(ChainOuter.NONE, spec?.outer)
            assertTrue(mode.onChainPlumbing)
            assertFalse(mode.isChain)
            assertTrue(mode.number >= 14)
        }
        ChainSpecs.chains.forEach { assertTrue(it.mode.isChain); assertTrue(it.outer != ChainOuter.NONE) }
        assertEquals(EngineMode.entries.filter { it.onChainPlumbing }.toSet(), ChainSpecs.all.map { it.mode }.toSet())
    }

    @Test
    fun cycleVisitsEveryEngineOnce() {
        val seen = mutableListOf<EngineMode>()
        var m = EngineMode.XRAY_CF
        repeat(EngineMode.entries.size) { seen += m; m = m.next() }
        assertEquals(EngineMode.XRAY_CF, m)
        assertEquals(EngineMode.entries.toSet(), seen.toSet())
    }
}

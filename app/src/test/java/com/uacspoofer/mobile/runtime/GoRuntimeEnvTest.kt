package com.uacspoofer.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class GoRuntimeEnvTest {
    @Test fun lowEndPhonesGetOneSchedulerThreadOthersTwo() {
        assertEquals(1, GoRuntimeEnv.profileFor(cores = 8, lowRamDevice = true, totalMemMiB = 8_000).maxProcs)
        assertEquals(1, GoRuntimeEnv.profileFor(cores = 4, lowRamDevice = false, totalMemMiB = 1_900).maxProcs)
        assertEquals(1, GoRuntimeEnv.profileFor(cores = 2, lowRamDevice = false, totalMemMiB = 6_000).maxProcs)
        assertEquals(2, GoRuntimeEnv.profileFor(cores = 8, lowRamDevice = false, totalMemMiB = 6_000).maxProcs)
        // Unknown memory (no context) is not treated as low-end.
        assertEquals(2, GoRuntimeEnv.profileFor(cores = 8, lowRamDevice = false, totalMemMiB = 0).maxProcs)
    }

    @Test fun memoryLimitScalesWithTheDevice() {
        assertEquals(160, GoRuntimeEnv.profileFor(8, true, 2_000).memLimitMiB)
        assertEquals(256, GoRuntimeEnv.profileFor(8, false, 3_800).memLimitMiB)
        assertEquals(384, GoRuntimeEnv.profileFor(8, false, 12_000).memLimitMiB)
    }

    @Test fun varsCarryTheMobileKnobs() {
        val v = GoRuntimeEnv.vars(GoRuntimeEnv.Profile(2, 50, 256))
        assertEquals("2", v["GOMAXPROCS"])
        assertEquals("50", v["GOGC"])
        assertEquals("256MiB", v["GOMEMLIMIT"])
        assertEquals("madvdontneed=1", v["GODEBUG"])
    }

    @Test fun mergeNeverOverridesAValueTheSiteSetAndMergesGodebug() {
        val env = mutableMapOf("GOGC" to "30", "GODEBUG" to "x509sha1=1", "HOME" to "/h")
        GoRuntimeEnv.merge(env, GoRuntimeEnv.vars(GoRuntimeEnv.Profile(1, 50, 160)))
        assertEquals("30", env["GOGC"])
        assertEquals("1", env["GOMAXPROCS"])
        assertEquals("x509sha1=1,madvdontneed=1", env["GODEBUG"])
        assertEquals("/h", env["HOME"])
        // Idempotent.
        GoRuntimeEnv.merge(env, GoRuntimeEnv.vars(GoRuntimeEnv.Profile(1, 50, 160)))
        assertEquals("x509sha1=1,madvdontneed=1", env["GODEBUG"])
    }
}

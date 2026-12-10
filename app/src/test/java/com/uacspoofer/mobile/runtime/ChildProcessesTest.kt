package com.uacspoofer.mobile.runtime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ChildProcessesTest {
    private var now = 1_000L
    private val started = ArrayList<Process>()

    @Before fun setUp() {
        assumeTrue(File("/bin/sleep").exists() || File("/usr/bin/sleep").exists())
        ChildProcesses.clearForTest()
        ChildProcesses.clock = { now }
    }

    @After fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        ChildProcesses.clearForTest()
    }

    private fun sleeper(): Process = ProcessBuilder("sleep", "30").start().also { started += it }

    @Test fun reapKillsOnlyCoresStartedBeforeTheDisconnect() {
        val old = ChildProcesses.track("old-core", sleeper())
        now = 2_000L
        val cutoff = ChildProcesses.now()
        now = 3_000L
        val fresh = ChildProcesses.track("new-probe", sleeper())
        assertEquals(2, ChildProcesses.aliveCount())

        val reaped = ChildProcesses.reap("test", startedBeforeMs = cutoff, graceMs = 2_000L)

        assertEquals(1, reaped)
        assertFalse(ChildProcesses.isAlive(old))
        assertTrue(ChildProcesses.isAlive(fresh))
        assertEquals(listOf("new-probe"), ChildProcesses.aliveNames())
    }

    @Test fun reapAllLeavesNothingAndExitedProcessesArePruned() {
        ChildProcesses.track("a", sleeper())
        ChildProcesses.track("b", sleeper())
        val quick = ChildProcesses.track("quick", ProcessBuilder("true").start().also { started += it })
        quick.waitFor()
        assertEquals(2, ChildProcesses.aliveCount())
        assertEquals(2, ChildProcesses.reap("test", graceMs = 2_000L))
        assertEquals(0, ChildProcesses.aliveCount())
        assertEquals(0, ChildProcesses.reap("again"))
    }

    @Test fun startTrackedAddsGoKnobsAndRegisters() {
        val pb = ProcessBuilder("sh", "-c", "echo \$GOGC \$GODEBUG; sleep 30")
        pb.environment()["GOGC"] = "30"
        val p = pb.startTracked("env-check").also { started += it }
        val line = p.inputStream.bufferedReader().readLine()
        assertEquals("30 madvdontneed=1", line)
        assertEquals(listOf("env-check"), ChildProcesses.aliveNames())
    }
}

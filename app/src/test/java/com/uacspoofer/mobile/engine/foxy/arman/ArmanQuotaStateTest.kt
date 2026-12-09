package com.uacspoofer.mobile.engine.foxy.arman

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArmanQuotaStateTest {
    @Test
    fun maskEmailMasksVariousFormats() {
        assertEquals("", ArmanQuotaState.maskEmail(""))
        assertEquals("", ArmanQuotaState.maskEmail("   "))
        assertEquals("*@example.com", ArmanQuotaState.maskEmail("a@example.com"))
        assertEquals("a*@example.com", ArmanQuotaState.maskEmail("ab@example.com"))
        assertEquals("al***@example.com", ArmanQuotaState.maskEmail("alice@example.com"))
        assertEquals("al***@sub.domain.org", ArmanQuotaState.maskEmail("  alice.bob@sub.domain.org  "))
        assertEquals("us***", ArmanQuotaState.maskEmail("username"))
    }

    @Test
    fun buildsQuotaStateFromAccountsWithActiveAccountAndCounts() {
        val accounts = listOf(
            ArmanAccount(
                id = "acc-1",
                email = "primary@example.com",
                status = "active",
                enabled = true,
                active = true,
                usedBytes = 15L * 1024L * 1024L * 1024L,
                limitBytes = 50L * 1024L * 1024L * 1024L,
                resetAt = "2026-06-01T00:00:00Z",
            ),
            ArmanAccount(
                id = "acc-2",
                email = "backup@example.com",
                status = "ready",
                enabled = true,
                active = false,
            ),
            ArmanAccount(
                id = "acc-3",
                email = "disabled@example.com",
                status = "ready",
                enabled = false,
                active = false,
            ),
            ArmanAccount(
                id = "acc-4",
                email = "reauth@example.com",
                status = "reauth_required",
                enabled = true,
                active = false,
            ),
        )

        val state = ArmanQuotaState.from(status = null, accounts = accounts)

        assertTrue(state.hasActiveAccount)
        assertEquals("acc-1", state.activeAccountId)
        assertEquals("pr***@example.com", state.activeEmailMasked)
        assertEquals(15L * 1024L * 1024L * 1024L, state.usedBytes)
        assertEquals(50L * 1024L * 1024L * 1024L, state.limitBytes)
        assertEquals(35L * 1024L * 1024L * 1024L, state.remainingBytes)
        assertEquals(30f, state.percent, 0.01f)
        assertEquals(0.30f, state.fraction, 0.001f)
        assertEquals("2026-06-01", state.resetDate)
        assertEquals(2, state.readyAccountCount)
        assertFalse(state.unlimited)
    }

    @Test
    fun buildsQuotaStateWhenOnlyRemainingAndLimitAreProvidedAndUnixResetDate() {
        val accounts = listOf(
            ArmanAccount(
                id = "acc-unix",
                email = "u@test.org",
                status = "ready",
                enabled = true,
                active = true,
                limitBytes = 1000L,
                remainingBytes = 250L,
                resetAt = "1767225600",
            ),
        )

        val state = ArmanQuotaState.from(status = null, accounts = accounts)

        assertEquals(750L, state.usedBytes)
        assertEquals(1000L, state.limitBytes)
        assertEquals(250L, state.remainingBytes)
        assertEquals(75f, state.percent, 0.01f)
        assertEquals("2026-01-01", state.resetDate)
        assertEquals("*@test.org", state.activeEmailMasked)
    }

    @Test
    fun buildsUnlimitedQuotaState() {
        val accounts = listOf(
            ArmanAccount(
                id = "acc-unlim",
                email = "vip@example.com",
                status = "active",
                enabled = true,
                active = true,
                usedBytes = 4096L,
                unlimited = true,
            ),
        )

        val state = ArmanQuotaState.from(status = null, accounts = accounts)

        assertTrue(state.unlimited)
        assertEquals(0f, state.percent, 0.001f)
        assertEquals(4096L, state.usedBytes)
        assertEquals("vi***@example.com", state.activeEmailMasked)
    }

    @Test
    fun handlesEmptyAccountsGracefully() {
        val state = ArmanQuotaState.from(status = null, accounts = emptyList())

        assertFalse(state.hasActiveAccount)
        assertEquals("", state.activeEmailMasked)
        assertEquals(0L, state.usedBytes)
        assertEquals(0L, state.limitBytes)
        assertEquals(0L, state.remainingBytes)
        assertEquals(0f, state.percent, 0.001f)
        assertEquals(0, state.readyAccountCount)
    }

    @Test
    fun monitorRefreshesPeriodicallyAndOnDemandAndStopsCleanly() = runBlocking {
        val fetchCount = AtomicInteger(0)
        val refreshedIds = mutableListOf<String>()
        val source = object : ArmanQuotaSource {
            override fun statusOrNull(): ArmanStatus? = null
            override fun accounts(): List<ArmanAccount> {
                val n = fetchCount.incrementAndGet()
                return listOf(
                    ArmanAccount(
                        id = "acc-live",
                        email = "live@example.com",
                        status = "active",
                        enabled = true,
                        active = true,
                        usedBytes = n * 100L,
                        limitBytes = 1000L,
                        resetAt = "2026-07-01T00:00:00Z",
                    ),
                )
            }

            override fun refreshAccountQuota(id: String) {
                synchronized(refreshedIds) {
                    refreshedIds.add(id)
                }
            }
        }

        val monitor = ArmanQuotaMonitor(
            scope = this,
            ioDispatcher = Dispatchers.Unconfined,
            refreshIntervalMs = 20L,
        )
        try {
            monitor.start(source)
            delay(55L)
            val countAfterTicks = fetchCount.get()
            assertTrue("Expected periodic refreshes, got $countAfterTicks", countAfterTicks >= 2)
            assertEquals("li***@example.com", monitor.state.value.activeEmailMasked)

            val updated = monitor.refreshNow()
            assertEquals(listOf("acc-live"), refreshedIds)
            assertTrue(updated.usedBytes >= 300L)
        } finally {
            monitor.stop()
        }

        val countAtStop = fetchCount.get()
        delay(45L)
        assertEquals(countAtStop, fetchCount.get())
        assertFalse(monitor.state.value.hasActiveAccount)
    }
}

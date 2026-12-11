package com.uacspoofer.mobile.simorgh.auto

import com.uacspoofer.mobile.engine.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoAttemptOrderTest {
    private val userOrder = listOf(
        EngineMode.XRAY_CF, EngineMode.TOR_WEBTUNNEL, EngineMode.UAC_POW,
        EngineMode.GEPH, EngineMode.UAC_DIRECT, EngineMode.WIREGUARD,
    )

    @Test
    fun slowStartersGoAfterQuickEnginesKeepingTheUserOrderInsideEachGroup() {
        assertEquals(
            listOf(
                EngineMode.XRAY_CF, EngineMode.UAC_DIRECT, EngineMode.WIREGUARD,
                EngineMode.TOR_WEBTUNNEL, EngineMode.UAC_POW, EngineMode.GEPH,
            ),
            AutoAttemptOrder.fastFirst(userOrder, keepHead = false),
        )
    }

    @Test
    fun aProvenHeadStaysFirstEvenWhenSlow() {
        val plan = listOf(EngineMode.UAC_POW) + (userOrder - EngineMode.UAC_POW)
        val ordered = AutoAttemptOrder.fastFirst(plan, keepHead = true)
        assertEquals(EngineMode.UAC_POW, ordered.first())
        assertEquals(EngineMode.XRAY_CF, ordered[1])
        assertEquals(plan.toSet(), ordered.toSet())
        assertEquals(plan.size, ordered.size)
    }

    @Test
    fun unprovenSlowHeadMovesBack() {
        val plan = listOf(EngineMode.UAC_POW, EngineMode.UAC_DIRECT)
        assertEquals(listOf(EngineMode.UAC_DIRECT, EngineMode.UAC_POW), AutoAttemptOrder.fastFirst(plan, keepHead = false))
    }

    @Test
    fun tinyPlansAreUntouched() {
        assertEquals(listOf(EngineMode.UAC_POW), AutoAttemptOrder.fastFirst(listOf(EngineMode.UAC_POW), false))
        assertEquals(emptyList<EngineMode>(), AutoAttemptOrder.fastFirst(emptyList(), false))
    }

    @Test
    fun boardBestSlowEngineLeadsAndFailingEnginesGoLast() {
        val now = System.currentTimeMillis()
        val won = (1..4).fold(NetEngineStat()) { st, _ -> st.success(900L, now) }
        val failing = NetEngineStat().failure(now).failure(now)
        val board = mapOf(EngineMode.UAC_POW to won, EngineMode.XRAY_CF to failing)
        val ordered = NetworkEngineBoard.reorder(userOrder, board, now)
        assertEquals(EngineMode.UAC_POW, ordered.first())
        val plan = AutoAttemptOrder.plan(ordered, headProven = true, board = board)
        // Best-on-this-network first even though it is a slow starter.
        assertEquals(EngineMode.UAC_POW, plan.first())
        // Quick untried engines before untried slow ones; the failing engine at the very back.
        assertEquals(listOf(EngineMode.UAC_DIRECT, EngineMode.WIREGUARD, EngineMode.TOR_WEBTUNNEL, EngineMode.GEPH), plan.subList(1, 5))
        assertEquals(EngineMode.XRAY_CF, plan.last())
    }

    @Test
    fun withoutAProvenHeadSlowStartersStillWait() {
        val plan = AutoAttemptOrder.plan(userOrder, headProven = false, board = emptyMap())
        assertEquals(AutoAttemptOrder.fastFirst(userOrder, keepHead = false), plan)
    }
}

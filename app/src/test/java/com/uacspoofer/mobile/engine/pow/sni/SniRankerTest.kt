package com.uacspoofer.mobile.engine.pow.sni

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SniRankerTest {

    @Test
    fun wilsonLowerBoundOrdersHigherConfidenceAboveSmallSample() {
        assertEquals(0.0, SniRanker.wilsonLowerBound(0.0, 0.0), 1e-9)
        assertEquals(0.0, SniRanker.wilsonLowerBound(0.0, 5.0), 1e-9)

        val oneOfOne = SniRanker.wilsonLowerBound(1.0, 0.0)
        val tenOfTen = SniRanker.wilsonLowerBound(10.0, 0.0)
        val eightOfTen = SniRanker.wilsonLowerBound(8.0, 2.0)

        assertTrue(oneOfOne > 0.0)
        assertTrue(tenOfTen > oneOfOne)
        assertTrue(eightOfTen > oneOfOne)
        assertTrue(tenOfTen > eightOfTen)
    }

    @Test
    fun decayHalvesCountsEveryThreeDays() {
        val t0 = 1_700_000_000_000L
        val halfLife = SniRanker.DEFAULT_HALF_LIFE_MS

        assertEquals(1.0, SniRanker.decayFactor(0L), 1e-9)
        assertEquals(0.5, SniRanker.decayFactor(halfLife), 1e-9)
        assertEquals(0.25, SniRanker.decayFactor(halfLife * 2L), 1e-9)

        val (s1, f1) = SniRanker.decayCounts(8.0, 4.0, lastUpdatedMs = t0, nowMs = t0 + halfLife)
        assertEquals(4.0, s1, 1e-9)
        assertEquals(2.0, f1, 1e-9)

        val (s2, f2) = SniRanker.decayCounts(8.0, 4.0, lastUpdatedMs = t0, nowMs = t0 + halfLife * 2L)
        assertEquals(2.0, s2, 1e-9)
        assertEquals(1.0, f2, 1e-9)
    }

    @Test
    fun rankPrefersFreshWinnersOverDecayedOnes() {
        val halfLife = SniRanker.DEFAULT_HALF_LIFE_MS
        val now = 1_700_000_000_000L + halfLife * 4L

        val stale = SniStats(
            sni = "stale.example.com",
            successes = 8.0,
            failures = 0.0,
            lastUpdatedMs = now - halfLife * 4L, // decays to 0.5
        )
        val fresh = SniStats(
            sni = "fresh.example.com",
            successes = 4.0,
            failures = 0.0,
            lastUpdatedMs = now, // remains 4.0
        )

        val ranked = SniRanker.rank(listOf(stale, fresh), nowMs = now)
        assertEquals(listOf("fresh.example.com", "stale.example.com"), ranked.map { it.sni })
        assertEquals(0.5, ranked[1].decayedSuccesses, 1e-9)
    }

    @Test
    fun planCandidatesRespectsHybridLocalGlobalPoolAndFailuresOrder() {
        val now = 1_700_000_000_000L
        val plan = SniRanker.planCandidates(
            customSnis = listOf("custom.example.com", "local-win.example.com"),
            localStats = listOf(
                SniStats("local-win.example.com", successes = 6.0, failures = 1.0, lastUpdatedMs = now),
                SniStats("local-best.example.com", successes = 10.0, failures = 0.0, lastUpdatedMs = now),
                SniStats("local-fail.example.com", successes = 0.0, failures = 4.0, lastUpdatedMs = now),
            ),
            globalStats = listOf(
                SniStats("global-win.example.com", successes = 8.0, failures = 1.0, lastUpdatedMs = now),
                SniStats("local-fail.example.com", successes = 20.0, failures = 0.0, lastUpdatedMs = now),
            ),
            discoveryPool = listOf("untested1.example.com", "untested2.example.com", "local-fail.example.com"),
            nowMs = now,
            epsilon = 0.0,
            random = Random(42),
        )

        assertNull(plan.exploredSni)
        assertEquals(
            listOf(
                "custom.example.com",
                "local-win.example.com",
                "local-best.example.com",
                "global-win.example.com",
                "untested1.example.com",
                "untested2.example.com",
                "local-fail.example.com",
            ),
            plan.ordered,
        )
    }

    @Test
    fun explorationIsDeterministicWithSeededRandom() {
        val now = 1_700_000_000_000L
        val local = listOf(SniStats("winner.example.com", successes = 5.0, failures = 0.0, lastUpdatedMs = now))
        val pool = listOf("u1.example.com", "u2.example.com", "u3.example.com", "u4.example.com")

        // Find a seed that triggers exploration at epsilon = 0.15
        val triggeringSeed = (0..200).first { seed ->
            val r = Random(seed)
            r.nextDouble() < 0.15
        }

        val planA = SniRanker.planCandidates(
            localStats = local,
            discoveryPool = pool,
            nowMs = now,
            epsilon = 0.15,
            random = Random(triggeringSeed),
        )
        val planB = SniRanker.planCandidates(
            localStats = local,
            discoveryPool = pool,
            nowMs = now,
            epsilon = 0.15,
            random = Random(triggeringSeed),
        )

        assertNotNull(planA.exploredSni)
        assertEquals(planA, planB)
        assertEquals("winner.example.com", planA.ordered[0])
        assertEquals(planA.exploredSni, planA.ordered[1])
        assertEquals(pool.size + 1, planA.ordered.toSet().size)

        // With a non-triggering seed at epsilon = 0.15, no exploration happens.
        val quietSeed = (0..200).first { seed ->
            val r = Random(seed)
            r.nextDouble() >= 0.15
        }
        val quietPlan = SniRanker.planCandidates(
            localStats = local,
            discoveryPool = pool,
            nowMs = now,
            epsilon = 0.15,
            random = Random(quietSeed),
        )
        assertNull(quietPlan.exploredSni)
        assertEquals(listOf("winner.example.com") + pool, quietPlan.ordered)
    }
}

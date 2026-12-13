package com.uacspoofer.mobile.engine.chain

import kotlin.coroutines.cancellation.CancellationException

/**
 * The shared chain plumbing: brings up the outer leg's loopback SOCKS5, then the inner core
 * dialing through it, attempt by attempt, until one passes a real request and the exit check.
 *
 * Each step is logged under the engine's tag:
 *  - start: which legs and how many attempts;
 *  - hop 1 (outer): start, its SOCKS5 answering, or why not;
 *  - hop 2 (inner) per attempt: start through hop 1, its SOCKS5 answering;
 *  - the first real request through both hops;
 *  - the exit check. An exit in Iran unblocks nothing: that attempt is marked bad and the next
 *    is tried. An exit the lookup could not name is accepted and logged as unknown;
 *  - every failure reason.
 * If hop 1 dies between attempts it is started again (once per run). When nothing connects,
 * both legs are stopped and [ChainException] carries the last reason.
 *
 * Pure: legs, probes, ports and the clock are handed in, so the order of steps is unit-tested.
 */
class ChainRunner(
    private val spec: ChainSpec,
    private val outer: OuterLeg,
    private val inner: InnerLeg,
    private val probe: ChainProbe,
    private val log: ChainLog,
    private val freePort: () -> Int,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onPhase: (ChainPhase, String) -> Unit = { _, _ -> },
    private val maxAttempts: Int = MAX_ATTEMPTS,
) {
    private val tag = spec.tag

    suspend fun run(
        memory: ChainMemory,
        onResult: (InnerAttempt, ChainAttemptResult) -> Unit = { _, _ -> },
    ): ChainSession {
        val started = clock()
        val bad = memory.bad(started)
        val plan = ChainOrder.order(inner.attempts(), bad, memory.lastGood, maxAttempts)
        if (plan.isEmpty()) {
            val all = inner.attempts().size
            log.warn("$tag ${inner.name}: no attempt to run (${all} configured, ${bad.size} marked bad, max $maxAttempts)")
            onPhase(ChainPhase.FAILED, "${inner.name}: کانفیگی برای امتحان نیست")
            throw ChainException("${inner.name}: کانفیگی برای امتحان نیست؛ در صفحهٔ این موتور کانفیگ اضافه کنید", ChainPhase.INNER)
        }
        log.info(
            (if (spec.outer == ChainOuter.NONE) "$tag start: ${inner.name}, ${plan.size} attempt(s)"
            else "$tag start: hop 1 ${outer.name} -> hop 2 ${inner.name}, ${plan.size} attempt(s)") +
                if (bad.isNotEmpty()) ", ${bad.size} with an Iranian exit tried last" else "",
        )
        var outerPort = startOuter()
        var outerRestarts = 0
        var last: Throwable? = null
        for ((n, attempt) in plan.withIndex()) {
            val label = "${n + 1}/${plan.size} ${attempt.label}"
            if (!outer.isAlive()) {
                if (outerRestarts >= 1) {
                    stopBoth()
                    throw ChainException("hop 1 ${outer.name} keeps exiting", ChainPhase.OUTER, last)
                }
                outerRestarts++
                log.warn("$tag hop 1 ${outer.name} exited; starting it again")
                outerPort = startOuter()
            }
            try {
                val session = tryAttempt(attempt, label, outerPort, freePort(), started, onResult)
                onPhase(ChainPhase.CONNECTED, "${spec.mode.label} · exit ${session.exitCountry.ifBlank { "?" }}")
                return session
            } catch (cancelled: CancellationException) {
                stopBoth()
                throw cancelled
            } catch (error: Throwable) {
                last = error
            }
        }
        stopBoth()
        onPhase(ChainPhase.FAILED, "${spec.mode.label}: nothing connected")
        log.warn("$tag no ${inner.name} attempt connected (${plan.size} tried)")
        throw ChainException(
            "${spec.mode.label}: no ${inner.name} attempt connected (${last?.message.orEmpty().take(120)})",
            ChainPhase.INNER,
            last,
        )
    }

    /**
     * Auto-rotate: swaps the inner exit of a running [current] session for the first of
     * [candidates] that passes the same checks, keeping hop 1 (and its port) up. The inner core is
     * restarted on the port it served, so the entry in front of it keeps working. The caller puts
     * the current exit last in [candidates] to fall back to it. Null when none passed; the inner
     * core is then stopped and the caller reconnects.
     */
    suspend fun swapInner(
        current: ChainSession,
        candidates: List<InnerAttempt>,
        onResult: (InnerAttempt, ChainAttemptResult) -> Unit = { _, _ -> },
        max: Int = SWAP_ATTEMPTS,
    ): ChainSession? {
        val plan = candidates.distinctBy { it.key }.take(max)
        if (plan.isEmpty()) {
            log.info("$tag rotate: no other exit to try")
            return null
        }
        if (spec.outer != ChainOuter.NONE && !outer.isAlive()) {
            log.warn("$tag rotate: hop 1 ${outer.name} is down; not swapping")
            return null
        }
        log.info("$tag rotate: swapping exit ${current.attempt.label}, ${plan.size} candidate(s), hop 1 stays up")
        runCatching { inner.stop() }
        val started = clock()
        for ((n, attempt) in plan.withIndex()) {
            try {
                val next = tryAttempt(attempt, "rotate ${n + 1}/${plan.size} ${attempt.label}", current.outerPort, current.innerPort, started, onResult)
                log.ok("$tag rotate: now on ${attempt.label} exit=${next.exitCountry.ifBlank { "?" }}")
                return next
            } catch (cancelled: CancellationException) {
                runCatching { inner.stop() }
                throw cancelled
            } catch (_: Throwable) {
                // Logged in tryAttempt; next candidate.
            }
        }
        log.warn("$tag rotate: no candidate passed")
        return null
    }

    /** One inner attempt through hop 1: start, SOCKS5 answer, a real request, the exit check. */
    private suspend fun tryAttempt(
        attempt: InnerAttempt,
        label: String,
        outerPort: Int,
        wantedPort: Int,
        started: Long,
        onResult: (InnerAttempt, ChainAttemptResult) -> Unit,
    ): ChainSession {
        var exitCountry = ""
        try {
            onPhase(ChainPhase.INNER, "${inner.name} · ${attempt.label}")
            log.info(
                if (spec.outer == ChainOuter.NONE) "$tag ${inner.name} $label: starting"
                else "$tag hop 2 ${inner.name} $label: dialing through 127.0.0.1:$outerPort",
            )
            val t0 = clock()
            val innerPort = inner.start(attempt, outerPort, wantedPort)
            if (!probe.socksGreets(innerPort)) error("${inner.name} SOCKS5 on 127.0.0.1:$innerPort did not answer")
            log.info("$tag ${hop2()}${inner.name} up in ${clock() - t0}ms")
            onPhase(ChainPhase.REQUEST, "first request · ${attempt.label}")
            val ms = probe.realRequestMs(innerPort) ?: probe.realRequestMs(innerPort)
                ?: error(if (spec.outer == ChainOuter.NONE) "core up but no answer through it" else "both hops up but no answer through the chain")
            log.info("$tag first real request through ${if (spec.outer == ChainOuter.NONE) inner.name else "the chain"}: ${ms}ms")
            onPhase(ChainPhase.EXIT_CHECK, "exit check · ${attempt.label}")
            val exit = probe.exit(innerPort)
            exitCountry = exit?.countryCode.orEmpty().uppercase()
            log.info("$tag exit check: ${exit?.let { "${it.countryCode.uppercase()} via ${it.via}" } ?: "unknown (lookup failed)"}")
            if (exitCountry == IRAN) throw BadExit()
            val session = ChainSession(spec, outerPort, innerPort, attempt, exitCountry, ms, clock() - started)
            onResult(attempt, ChainAttemptResult(true, ms, exitCountry))
            log.ok("$tag connected ${attempt.label} exit=${exitCountry.ifBlank { "?" }} ${ms}ms in ${session.elapsedMs}ms")
            return session
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val badExit = error is BadExit
            val reason = error.message.orEmpty().take(160).ifBlank { error.javaClass.simpleName }
            log.warn(
                if (badExit) "$tag $label failed: exit is in Iran; marked bad, trying the next"
                else "$tag $label failed: $reason",
            )
            onResult(attempt, ChainAttemptResult(false, null, exitCountry, badExit, reason))
            runCatching { inner.stop() }
            throw error
        }
    }

    private fun hop2(): String = if (spec.outer == ChainOuter.NONE) "" else "hop 2 "

    private suspend fun startOuter(): Int {
        // A single-core engine has no hop 1: its core dials the network itself.
        if (spec.outer == ChainOuter.NONE) return 0
        val port = freePort()
        onPhase(ChainPhase.OUTER, outer.name)
        log.info("$tag hop 1 ${outer.name}: starting, local SOCKS5 127.0.0.1:$port")
        val t0 = clock()
        try {
            outer.start(port)
            if (!probe.socksGreets(port)) error("${outer.name} SOCKS5 on 127.0.0.1:$port did not answer")
        } catch (cancelled: CancellationException) {
            runCatching { outer.stop() }
            throw cancelled
        } catch (error: Throwable) {
            runCatching { outer.stop() }
            val reason = error.message.orEmpty().take(160).ifBlank { error.javaClass.simpleName }
            log.warn("$tag hop 1 ${outer.name} failed: $reason")
            onPhase(ChainPhase.FAILED, "${outer.name}: $reason")
            throw ChainException("hop 1 ${outer.name} failed: $reason", ChainPhase.OUTER, error)
        }
        log.ok("$tag hop 1 ${outer.name} up in ${clock() - t0}ms")
        return port
    }

    private suspend fun stopBoth() {
        runCatching { inner.stop() }
        runCatching { outer.stop() }
    }

    private class BadExit : IllegalStateException("exit country is IR")

    companion object {
        const val IRAN = "IR"
        /** A connect stops after this many inner attempts so the user is never kept waiting long. */
        const val MAX_ATTEMPTS = 4
        /** Exits one rotation may try (two others, then the one it had) before leaving it to the watchdog. */
        const val SWAP_ATTEMPTS = 3
    }
}

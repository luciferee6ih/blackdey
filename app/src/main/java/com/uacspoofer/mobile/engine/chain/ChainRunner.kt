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
            onPhase(ChainPhase.FAILED, "${inner.name}: nothing to try")
            throw ChainException("${inner.name} has nothing to try", ChainPhase.INNER)
        }
        log.info(
            "$tag start: hop 1 ${outer.name} -> hop 2 ${inner.name}, ${plan.size} attempt(s)" +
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
            var innerPort = freePort()
            var exitCountry = ""
            try {
                onPhase(ChainPhase.INNER, "${inner.name} · ${attempt.label}")
                log.info("$tag hop 2 ${inner.name} $label: dialing through 127.0.0.1:$outerPort")
                val t0 = clock()
                innerPort = inner.start(attempt, outerPort, innerPort)
                if (!probe.socksGreets(innerPort)) error("${inner.name} SOCKS5 on 127.0.0.1:$innerPort did not answer")
                log.info("$tag hop 2 ${inner.name} up in ${clock() - t0}ms")
                onPhase(ChainPhase.REQUEST, "first request · ${attempt.label}")
                val ms = probe.realRequestMs(innerPort) ?: probe.realRequestMs(innerPort)
                    ?: error("both hops up but no answer through the chain")
                log.info("$tag first real request through the chain: ${ms}ms")
                onPhase(ChainPhase.EXIT_CHECK, "exit check · ${attempt.label}")
                val exit = probe.exit(innerPort)
                exitCountry = exit?.countryCode.orEmpty().uppercase()
                log.info("$tag exit check: ${exit?.let { "${it.countryCode.uppercase()} via ${it.via}" } ?: "unknown (lookup failed)"}")
                if (exitCountry == IRAN) throw BadExit()
                val session = ChainSession(spec, outerPort, innerPort, attempt, exitCountry, ms, clock() - started)
                onResult(attempt, ChainAttemptResult(true, ms, exitCountry))
                onPhase(ChainPhase.CONNECTED, "${spec.mode.label} · exit ${exitCountry.ifBlank { "?" }}")
                log.ok("$tag connected ${attempt.label} exit=${exitCountry.ifBlank { "?" }} ${ms}ms in ${session.elapsedMs}ms")
                return session
            } catch (cancelled: CancellationException) {
                stopBoth()
                throw cancelled
            } catch (error: Throwable) {
                last = error
                val badExit = error is BadExit
                val reason = error.message.orEmpty().take(160).ifBlank { error.javaClass.simpleName }
                log.warn(
                    if (badExit) "$tag $label failed: exit is in Iran; marked bad, trying the next"
                    else "$tag $label failed: $reason",
                )
                onResult(attempt, ChainAttemptResult(false, null, exitCountry, badExit, reason))
                runCatching { inner.stop() }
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

    private suspend fun startOuter(): Int {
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
    }
}

package com.uacspoofer.mobile.vpn

import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Connect-time probes ask several targets at once. Waiting for every target meant one blocked
 * site (read timeout 4 s) held "connected" back after another target had already carried real
 * payload (owner log 2026-12-11 19:19:13-25: YouTube answered, Google and Telegram timed out,
 * the candidate probe took 11.4 s). [raceTargets] runs all tasks together and returns once one
 * succeeded plus a short [graceMs] for the others, so a second target that is about to finish
 * still counts for the score. Tasks still running then are cancelled and come back as null.
 * With no success it waits for every task, exactly as before.
 */
internal suspend fun <T> raceTargets(
    tasks: List<suspend () -> T>,
    isSuccess: (T) -> Boolean,
    graceMs: Long,
): List<T?> {
    if (tasks.isEmpty()) return emptyList()
    val results = arrayOfNulls<Any?>(tasks.size)
    val finished = BooleanArray(tasks.size)
    coroutineScope {
        val events = Channel<Int>(tasks.size)
        val jobs = tasks.mapIndexed { index, task ->
            launch {
                try {
                    results[index] = task()
                    finished[index] = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // A task that threw is finished without a result.
                }
                events.send(index)
            }
        }
        var remaining = tasks.size
        var hit = false
        while (remaining > 0 && !hit) {
            val index = events.receive()
            remaining--
            @Suppress("UNCHECKED_CAST")
            if (finished[index] && isSuccess(results[index] as T)) hit = true
        }
        if (hit && remaining > 0 && graceMs > 0L) {
            withTimeoutOrNull(graceMs) {
                while (remaining > 0) {
                    events.receive()
                    remaining--
                }
            }
        }
        jobs.forEach { if (!it.isCompleted) it.cancel() }
    }
    @Suppress("UNCHECKED_CAST")
    return results.mapIndexed { index, value -> if (finished[index]) value as T else null }
}

/**
 * Runs blocking socket work on the IO pool but stops waiting the moment the caller is
 * cancelled: the registered abort action closes the connection so the worker thread unblocks
 * on its own, and the coroutine resumes at once instead of sitting out a read timeout
 * (runInterruptible cannot do that: socket reads ignore thread interrupts).
 */
internal suspend fun <T> abortableBlocking(
    block: (register: (abort: () -> Unit) -> Unit) -> T,
): T = suspendCancellableCoroutine { cont ->
    val abort = AtomicReference<(() -> Unit)?>(null)
    val task = FutureTask<Unit> {
        val outcome = runCatching { block { action -> abort.set(action) } }
        outcome.fold(
            onSuccess = { cont.resume(it) },
            onFailure = { cont.resumeWithException(it) },
        )
    }
    cont.invokeOnCancellation {
        runCatching { abort.getAndSet(null)?.invoke() }
        runCatching { task.cancel(true) }
    }
    try {
        Dispatchers.IO.asExecutor().execute(task)
    } catch (error: Throwable) {
        cont.resumeWithException(error)
    }
}

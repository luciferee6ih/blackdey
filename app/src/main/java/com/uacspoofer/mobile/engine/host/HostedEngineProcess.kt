package com.uacspoofer.mobile.engine.host

import android.os.IBinder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An engine running in a host process, shaped as a [java.lang.Process] so the coordinators read
 * its output, wait for it and stop it exactly as they do with an exec'd binary:
 *
 *  - [getInputStream] is the engine's stdout + stderr (one pipe, like redirectErrorStream(true));
 *    it ends when the host process ends.
 *  - [destroy] asks the engine to exit (blackdey_stop), and ends the host process if it is still
 *    there after [GRACE_MS]; [destroyForcibly] ends it at once.
 *  - The exit code is what blackdey_start returned, or [EngineHostProtocol.EXIT_KILLED] when the
 *    process died without saying.
 */
class HostedEngineProcess internal constructor(
    private val lease: EngineHostPool.Lease,
    private val binder: IBinder,
    /** The host process id (same UID as the app). */
    val pid: Int,
    private val output: InputStream,
    /** Separate stderr when the caller did not merge it; null: stderr is in [output]. */
    private val errors: InputStream? = null,
) : Process() {
    private val done = CountDownLatch(1)
    @Volatile private var code: Int = EngineHostProtocol.EXIT_KILLED

    /** Keeps the callback binder alive as long as the process object. */
    @Volatile internal var callback: IBinder? = null

    internal fun exited(exitCode: Int) {
        synchronized(this) {
            if (done.count == 0L) return
            code = exitCode
            done.countDown()
        }
        lease.release()
    }

    override fun getOutputStream(): OutputStream = NullOutput

    override fun getInputStream(): InputStream = output

    override fun getErrorStream(): InputStream = errors ?: ByteArrayInputStream(ByteArray(0))

    override fun waitFor(): Int {
        done.await()
        return code
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = done.await(timeout, unit)

    override fun exitValue(): Int {
        if (done.count > 0L) throw IllegalThreadStateException("engine is still running")
        return code
    }

    override fun isAlive(): Boolean = done.count > 0L

    override fun destroy() {
        if (!isAlive()) return
        EngineHostPool.simpleCall(binder, EngineHostProtocol.STOP)
        Thread({
            if (!runCatching { done.await(GRACE_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)) forceEnd()
        }, "engine-stop").apply { isDaemon = true }.start()
    }

    override fun destroyForcibly(): Process {
        forceEnd()
        return this
    }

    private fun forceEnd() {
        if (!isAlive()) return
        EngineHostPool.kill(binder)
        if (!runCatching { done.await(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            // Same UID: the app may end its own host process directly.
            runCatching { android.os.Process.killProcess(pid) }
        }
    }

    private object NullOutput : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    companion object {
        const val GRACE_MS = 1_500L
    }
}

package com.uacspoofer.mobile.engine.host

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The host refused or could not start the library. [code] is an [EngineHostProtocol] error code. */
class EngineHostException(val code: Int, message: String) : IOException(message)

/**
 * The app side of the engine hosts: [SLOTS] services, each in its own process, one engine per
 * process. [start] binds a free slot, makes sure its process is fresh (no engine ran in it yet),
 * hands it the library and the log pipe, and returns the engine as a [Process] the coordinators
 * already know how to read, wait for and stop.
 *
 * Blocking (binds and waits for the connection); never call it on the main thread.
 */
object EngineHostPool {
    private const val TAG = "EngineHostPool"
    const val SLOTS = 6
    private const val BIND_TIMEOUT_MS = 10_000L
    private const val FREE_SLOT_WAIT_MS = 3_000L

    private val hostClasses: List<Class<out EngineHostService>> = listOf(
        EngineHost0::class.java, EngineHost1::class.java, EngineHost2::class.java,
        EngineHost3::class.java, EngineHost4::class.java, EngineHost5::class.java,
    )

    private val busy = BooleanArray(SLOTS)
    private val lock = Any()

    /** Slots in use right now (debug counters). */
    fun inUse(): Int = synchronized(lock) { busy.count { it } }

    internal class Lease(val slot: Int, val context: Context) : ServiceConnection {
        @Volatile var binder: IBinder? = null
        private val connected = CountDownLatch(1)
        @Volatile var released = false
        @Volatile var onDisconnect: (() -> Unit)? = null

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // The host process died. Unbind at once, or Android would start the slot again.
            onDisconnect?.invoke()
            release()
        }

        override fun onBindingDied(name: ComponentName?) {
            onDisconnect?.invoke()
            release()
        }

        fun await(): IBinder? = if (connected.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) binder else null

        fun release() {
            synchronized(this) {
                if (released) return
                released = true
            }
            runCatching { context.unbindService(this) }
            synchronized(lock) { busy[slot] = false }
        }
    }

    /**
     * Starts [lib] (already installed and recorded with [size] / [sha256]) with [argv] (argv[0]
     * included), [env] and [workDir] in a fresh host process.
     */
    fun start(
        context: Context,
        lib: File,
        size: Long,
        sha256: String,
        argv: List<String>,
        env: Map<String, String>,
        workDir: File?,
        mergeStderr: Boolean = true,
    ): HostedEngineProcess {
        check(Looper.myLooper() != Looper.getMainLooper()) { "engine start on the main thread" }
        val app = context.applicationContext ?: context
        var lastError: Throwable? = null
        // A slot whose previous process has not finished dying yet answers "used": let it go and
        // take another (or the same one again once its process is gone).
        repeat(SLOTS + 2) {
            val lease = acquireWaiting(app)
                ?: throw EngineHostException(EngineHostProtocol.ERR_USED, "all $SLOTS engine hosts are busy").also {
                    Log.w(TAG, "no free engine host slot in ${FREE_SLOT_WAIT_MS} ms (${inUse()} busy)")
                }
            try {
                val binder = lease.await() ?: throw IOException("engine host did not connect")
                val (pid, used) = ping(binder)
                if (used) {
                    kill(binder)
                    lease.release()
                    Thread.sleep(150)
                    return@repeat
                }
                return launch(lease, binder, pid, lib, size, sha256, argv, env, workDir, mergeStderr)
            } catch (e: EngineHostException) {
                lease.release()
                // A host that turned out to be used already (its process was still ending): take another.
                if (e.code != EngineHostProtocol.ERR_USED) throw e
                Log.w(TAG, "engine host slot ${lease.slot} was already used; retrying")
                lastError = e
            } catch (e: Throwable) {
                lease.release()
                Log.w(TAG, "engine host slot ${lease.slot} failed: ${e.message}")
                lastError = e
            }
        }
        throw IOException("could not start an engine host", lastError)
    }

    /**
     * A free slot, waiting briefly when all are taken: an engine that was just stopped frees its
     * slot only once its host process has ended (up to [HostedEngineProcess.GRACE_MS]).
     */
    private fun acquireWaiting(app: Context): Lease? {
        val deadline = android.os.SystemClock.elapsedRealtime() + FREE_SLOT_WAIT_MS
        while (true) {
            acquire(app)?.let { return it }
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return null
            Thread.sleep(100)
        }
    }

    private fun acquire(app: Context): Lease? {
        val slot = synchronized(lock) {
            val free = busy.indexOfFirst { !it }
            if (free < 0) return null
            busy[free] = true
            free
        }
        val lease = Lease(slot, app)
        val ok = runCatching {
            app.bindService(
                Intent(app, hostClasses[slot]),
                lease,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
            )
        }.getOrDefault(false)
        if (!ok) {
            lease.release()
            return null
        }
        return lease
    }

    private fun ping(binder: IBinder): Pair<Int, Boolean> {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(EngineHostProtocol.DESCRIPTOR)
            if (!binder.transact(EngineHostProtocol.PING, data, reply, 0)) throw IOException("engine host ping refused")
            return reply.readInt() to (reply.readInt() != 0)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    internal fun simpleCall(binder: IBinder, code: Int) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(EngineHostProtocol.DESCRIPTOR)
            binder.transact(code, data, reply, 0)
        } catch (_: Throwable) {
            // A host that is already gone needs nothing more.
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    internal fun kill(binder: IBinder) = simpleCall(binder, EngineHostProtocol.KILL)

    private fun launch(
        lease: Lease,
        binder: IBinder,
        pid: Int,
        lib: File,
        size: Long,
        sha256: String,
        argv: List<String>,
        env: Map<String, String>,
        workDir: File?,
        mergeStderr: Boolean,
    ): HostedEngineProcess {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        val errPipe = if (mergeStderr) null else ParcelFileDescriptor.createPipe()
        val proc = HostedEngineProcess(
            lease, binder, pid,
            ParcelFileDescriptor.AutoCloseInputStream(readEnd),
            errPipe?.let { ParcelFileDescriptor.AutoCloseInputStream(it[0]) },
        )
        val callback = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != EngineHostProtocol.EXITED) return super.onTransact(code, data, reply, flags)
                if (Binder.getCallingUid() != android.os.Process.myUid()) return false
                data.enforceInterface(EngineHostProtocol.CALLBACK_DESCRIPTOR)
                proc.exited(data.readInt())
                return true
            }
        }
        proc.callback = callback
        lease.onDisconnect = { proc.exited(EngineHostProtocol.EXIT_KILLED) }
        runCatching { binder.linkToDeath({ proc.exited(EngineHostProtocol.EXIT_KILLED) }, 0) }

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(EngineHostProtocol.DESCRIPTOR)
            data.writeString(lib.absolutePath)
            data.writeString(sha256)
            data.writeLong(size)
            data.writeString(workDir?.absolutePath.orEmpty())
            data.writeInt(argv.size)
            argv.forEach { data.writeString(it) }
            data.writeInt(env.size)
            env.forEach { (k, v) ->
                data.writeString(k)
                data.writeString(v)
            }
            data.writeFileDescriptor(writeEnd.fileDescriptor)
            if (errPipe != null) {
                data.writeInt(1)
                data.writeFileDescriptor(errPipe[1].fileDescriptor)
            } else {
                data.writeInt(0)
            }
            data.writeStrongBinder(callback)
            if (!binder.transact(EngineHostProtocol.START, data, reply, 0)) throw IOException("engine host start refused")
            val status = reply.readInt()
            val message = reply.readString().orEmpty()
            if (status != EngineHostProtocol.OK) {
                runCatching { readEnd.close() }
                errPipe?.let { runCatching { it[0].close() } }
                kill(binder)
                throw EngineHostException(status, message)
            }
        } finally {
            data.recycle()
            reply.recycle()
            // Our copy of the write end: the host holds its own, so EOF comes when it ends.
            runCatching { writeEnd.close() }
            errPipe?.let { runCatching { it[1].close() } }
        }
        Log.i(TAG, "engine ${lib.name} runs in host slot ${lease.slot} (pid $pid)")
        return proc
    }
}

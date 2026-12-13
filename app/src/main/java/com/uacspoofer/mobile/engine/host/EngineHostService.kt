package com.uacspoofer.mobile.engine.host

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.uacspoofer.mobile.engine.download.EngineLibraryStore
import com.uacspoofer.mobile.engine.download.EngineCipher
import com.uacspoofer.mobile.engine.download.EngineStoreKey
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One engine host: a service in its own process (`:engine0` … `:engine5`, see the manifest) that
 * runs exactly one downloaded engine library for its whole life. Android 10+ does not allow
 * exec() of files the app downloaded, so these engines are shared libraries loaded here with
 * dlopen; and two Go runtimes cannot share a process, hence one engine per process.
 *
 * The process ends itself when the engine returns, when the app asks ([EngineHostProtocol.KILL]),
 * when the app process dies (death link on its callback) or when the app unbinds. The app then
 * binds the slot again for the next engine and gets a fresh process.
 *
 * The library is stored encrypted ([EngineCipher]). Here it is decrypted into a private file of
 * this process, checked against the size and SHA-256 the app sends (from the verified manifest
 * entry it was installed from) while decrypting, loaded, and the file deleted at once: the bytes
 * that get loaded are the bytes that were checked, and no plain library stays on disk.
 */
open class EngineHostService : Service() {
    private val used = AtomicBoolean(false)
    private val running = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder = HostBinder()

    override fun onUnbind(intent: Intent?): Boolean {
        // The app let go of this slot: an engine still running here has nobody to report to.
        if (used.get()) endProcess("unbound")
        return false
    }

    override fun onDestroy() {
        if (used.get()) endProcess("destroyed")
        super.onDestroy()
    }

    private fun endProcess(why: String) {
        Log.i(TAG, "engine host ${Process.myPid()} ends ($why)")
        if (running.get()) runCatching { EngineBridge.stop() }
        Process.killProcess(Process.myPid())
    }

    private inner class HostBinder : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code in EngineHostProtocol.PING..EngineHostProtocol.KILL) {
                // Only this app (same UID) may drive a host; the service is not exported either.
                if (Binder.getCallingUid() != Process.myUid()) return false
                data.enforceInterface(EngineHostProtocol.DESCRIPTOR)
            }
            when (code) {
                EngineHostProtocol.PING -> {
                    reply?.writeInt(Process.myPid())
                    reply?.writeInt(if (used.get()) 1 else 0)
                }
                EngineHostProtocol.START -> {
                    val (status, message) = start(data)
                    reply?.writeInt(status)
                    reply?.writeString(message)
                }
                EngineHostProtocol.STOP -> {
                    if (running.get()) runCatching { EngineBridge.stop() }
                }
                EngineHostProtocol.KILL -> {
                    // Reply first, then end the process from another thread.
                    Thread({
                        runCatching { Thread.sleep(30) }
                        endProcess("kill")
                    }, "engine-host-kill").start()
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }
    }

    private fun start(data: Parcel): Pair<Int, String> {
        if (!used.compareAndSet(false, true)) return EngineHostProtocol.ERR_USED to "host already used"
        var out: ParcelFileDescriptor? = null
        var err: ParcelFileDescriptor? = null
        try {
            val libPath = data.readString().orEmpty()
            val sha256 = data.readString().orEmpty()
            val size = data.readLong()
            val workDir = data.readString().orEmpty()
            val argc = data.readInt()
            if (argc !in 1..512) return EngineHostProtocol.ERR_BAD_REQUEST to "bad argc"
            val argv = Array(argc) { data.readString().orEmpty() }
            val envCount = data.readInt()
            if (envCount !in 0..256) return EngineHostProtocol.ERR_BAD_REQUEST to "bad env"
            val env = (0 until envCount).map { data.readString().orEmpty() to data.readString().orEmpty() }
            out = data.readFileDescriptor()
            if (data.readInt() == 1) err = data.readFileDescriptor()
            val callback = data.readStrongBinder() ?: return EngineHostProtocol.ERR_BAD_REQUEST to "no callback"

            // Only libraries from the app's own engines folder are ever loaded.
            val lib = File(libPath).canonicalFile
            val enginesRoot = File(noBackupFilesDir, EngineLibraryStore.DIR).canonicalFile
            if (!lib.path.startsWith(enginesRoot.path + File.separator)) {
                return EngineHostProtocol.ERR_BAD_REQUEST to "library outside the engines folder"
            }
            if (!lib.name.endsWith(EngineLibraryStore.ENC_SUFFIX)) {
                return EngineHostProtocol.ERR_BAD_REQUEST to "not an encrypted engine file"
            }
            if (!lib.isFile) return EngineHostProtocol.ERR_SIZE to "engine file missing"

            env.forEach { (k, v) -> if (k.isNotEmpty()) EngineBridge.setEnv(k, v) }
            if (workDir.isNotEmpty()) EngineBridge.changeDir(workDir)
            val fd = out?.fd ?: -1
            if (fd < 0 || EngineBridge.redirectOutput(fd, err?.fd ?: -1) != 0) return EngineHostProtocol.ERR_BAD_REQUEST to "no output pipe"
            // fd 1 and 2 now hold their own copies.
            runCatching { out?.close() }
            runCatching { err?.close() }
            out = null
            err = null

            // Decrypt into a private file of this process only, check it against the manifest's
            // size and SHA-256 while decrypting, load it, and delete it at once (the mapping
            // stays; the plain library never outlives this call on disk).
            val plain = plainTarget(lib)
            val t0 = android.os.SystemClock.elapsedRealtime()
            try {
                val key = try {
                    EngineStoreKey.dataKey(this, create = false)
                } catch (e: Throwable) {
                    return EngineHostProtocol.ERR_DECRYPT to "engine key unavailable: ${e.message}"
                }
                try {
                    EngineCipher.decryptToFile(lib, plain, key, size, sha256)
                } catch (_: EngineCipher.HashMismatchException) {
                    return EngineHostProtocol.ERR_HASH to "SHA-256 mismatch"
                } catch (e: EngineCipher.DecryptException) {
                    return (if (e.message == "size mismatch") EngineHostProtocol.ERR_SIZE else EngineHostProtocol.ERR_DECRYPT) to (e.message ?: "decrypt failed")
                } finally {
                    key.fill(0)
                }
                // Loaded code must be read-only (Android 14+ dynamic code loading rules).
                plain.setWritable(false, false)
                plain.setReadable(true, true)
                Log.i(TAG, "engine ${lib.name} decrypted and checked in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                EngineBridge.open(plain.path)?.let { return EngineHostProtocol.ERR_LOAD to it }
            } finally {
                plain.setWritable(true, true)
                plain.delete()
            }

            // The app process died: nothing will ever stop this engine, so end now.
            runCatching { callback.linkToDeath({ endProcess("app died") }, 0) }
                .onFailure { return EngineHostProtocol.ERR_BAD_REQUEST to "app is gone" }

            running.set(true)
            Thread({
                val exit = runCatching { EngineBridge.start(argv) }.getOrDefault(-1)
                running.set(false)
                runCatching {
                    val p = Parcel.obtain()
                    try {
                        p.writeInterfaceToken(EngineHostProtocol.CALLBACK_DESCRIPTOR)
                        p.writeInt(exit)
                        callback.transact(EngineHostProtocol.EXITED, p, null, IBinder.FLAG_ONEWAY)
                    } finally {
                        p.recycle()
                    }
                }
                // A Go runtime cannot start twice in one process: this host is done.
                endProcess("engine returned $exit")
            }, "engine-main").start()
            return EngineHostProtocol.OK to ""
        } catch (e: Throwable) {
            Log.w(TAG, "engine host start failed", e)
            return EngineHostProtocol.ERR_BAD_REQUEST to (e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { out?.close() }
            runCatching { err?.close() }
        }
    }

    /**
     * Where this process puts the plain library for the moment it is loaded: its own folder under
     * codeCacheDir (private, not backed up, cleared by the system on app updates). Files a crashed
     * host left behind are removed first.
     */
    private fun plainTarget(lib: File): File {
        val root = File(codeCacheDir, RUN_DIR).apply { mkdirs() }
        root.listFiles()?.forEach { f ->
            // Another host may be decrypting right now: only folders older than a few minutes go.
            if (f.name != Process.myPid().toString() && System.currentTimeMillis() - f.lastModified() > STALE_MS) {
                f.listFiles()?.forEach { runCatching { it.setWritable(true, true); it.delete() } }
                runCatching { f.delete() }
            }
        }
        val mine = File(root, Process.myPid().toString()).apply { mkdirs() }
        // The library keeps its own file name (no .bde) so the linker's soname/path checks are as before.
        return File(mine, lib.name.removeSuffix(EngineLibraryStore.ENC_SUFFIX))
    }

    companion object {
        private const val RUN_DIR = "engine-run"
        private const val STALE_MS = 3 * 60_000L
        private const val TAG = "EngineHost"

        /** True in an engine host process (`<package>:engineN`). */
        fun isHostProcess(processName: String?): Boolean =
            processName != null && Regex(".*:engine[0-9]+$").matches(processName)
    }
}

class EngineHost0 : EngineHostService()
class EngineHost1 : EngineHostService()
class EngineHost2 : EngineHostService()
class EngineHost3 : EngineHostService()
class EngineHost4 : EngineHostService()
class EngineHost5 : EngineHostService()

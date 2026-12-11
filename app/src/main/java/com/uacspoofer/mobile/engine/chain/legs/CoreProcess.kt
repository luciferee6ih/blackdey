package com.uacspoofer.mobile.engine.chain.legs

import com.uacspoofer.mobile.runtime.startTracked
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.chain.Socks5Greeting
import com.uacspoofer.mobile.engine.tor.TorExec
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * One native core exec'd from nativeLibraryDir as a child process with the app's UID (the app is
 * outside its own VPN, so the core's sockets leave on the phone's network), the way the Amnezia,
 * Outline and OpenVPN cores run. Every output line goes to [onLine]; the last few are kept for the
 * failure reason. Started with the plain path first, then through the system linker for ROMs that
 * refuse to exec from the app's library directory.
 */
internal class CoreProcess private constructor(private val process: Process, private val name: String) {
    private val tail = ArrayDeque<String>()

    val isAlive: Boolean get() = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    fun lastLines(): String = synchronized(tail) { tail.joinToString(" | ") }.take(240)

    /**
     * Waits until a SOCKS5 server answers on 127.0.0.1:[port].
     * Throws with the core's last lines when it exits or the budget runs out.
     */
    suspend fun awaitSocks(port: Int, budgetMs: Long) {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        while (SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            if (!isAlive) break
            if (Socks5Greeting.greets(port, 500)) return
            delay(150)
        }
        val last = lastLines()
        val why = if (isAlive) "did not open 127.0.0.1:$port in ${budgetMs / 1000}s" else "exited"
        stop()
        error("$name $why" + if (last.isNotBlank()) " ($last)" else "")
    }

    fun stop() {
        if (!isAlive) return
        runCatching { process.destroy() }
        val deadline = SystemClock.elapsedRealtime() + 1_500L
        while (isAlive && SystemClock.elapsedRealtime() < deadline) Thread.sleep(40)
        if (isAlive && android.os.Build.VERSION.SDK_INT >= 26) runCatching { process.destroyForcibly() }
    }

    companion object {
        fun binary(context: Context, libName: String): File? =
            NativeBins.find(context, libName)

        fun workDir(context: Context, name: String): File =
            File(context.applicationContext.noBackupFilesDir, "core-$name").apply { mkdirs() }

        fun start(
            context: Context,
            libName: String,
            name: String,
            args: List<String>,
            env: Map<String, String> = emptyMap(),
            executable: File? = null,
            onLine: (String) -> Unit = {},
        ): CoreProcess {
            val bin = executable ?: binary(context, libName) ?: error(NativeBins.missingMessage(libName))
            val dir = workDir(context, name.lowercase().filter { it.isLetterOrDigit() })
            val attempts = listOfNotNull(
                TorExec.argv(bin, args),
                TorExec.detectLinker()?.let { TorExec.argv(bin, args, linker = it) },
            ).distinct()
            var last: Throwable? = null
            for (argv in attempts) {
                val started = runCatching {
                    ProcessBuilder(argv).directory(dir).redirectErrorStream(true).also { pb ->
                        pb.environment().apply {
                            put("HOME", dir.absolutePath)
                            put("TMPDIR", context.cacheDir.absolutePath)
                            put("GOGC", "50")
                            putAll(env)
                        }
                    }.startTracked(name, context)
                }
                val p = started.getOrNull()
                if (p == null) {
                    last = started.exceptionOrNull()
                    continue
                }
                val core = CoreProcess(p, name)
                Thread({
                    runCatching {
                        p.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { raw ->
                                val line = raw.trim()
                                if (line.isEmpty()) return@forEach
                                synchronized(core.tail) {
                                    core.tail.addLast(line.take(200))
                                    if (core.tail.size > 6) core.tail.removeFirst()
                                }
                                runCatching { onLine(line) }
                            }
                        }
                    }
                }, "core-$name").apply { isDaemon = true }.start()
                return core
            }
            throw IllegalStateException("could not start $libName", last)
        }
    }
}

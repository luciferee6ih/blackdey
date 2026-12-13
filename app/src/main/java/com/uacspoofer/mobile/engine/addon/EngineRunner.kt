package com.uacspoofer.mobile.engine.addon

import android.content.Context
import com.uacspoofer.mobile.engine.download.EngineDownloads
import com.uacspoofer.mobile.engine.host.EngineHostException
import com.uacspoofer.mobile.engine.host.EngineHostPool
import com.uacspoofer.mobile.engine.host.EngineHostProtocol
import com.uacspoofer.mobile.engine.tor.TorExec
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.runtime.ChildProcesses
import com.uacspoofer.mobile.runtime.GoRuntimeEnv
import com.uacspoofer.mobile.runtime.startTracked
import java.io.File

/**
 * The one way coordinators start a separate engine (Lantern, sing-box, Geph, OpenVPN, …),
 * whichever form it is on this phone ([NativeBins.resolve]):
 *
 *  - base APK or signed add-on APK: exec'd as a child process from that native library folder,
 *    first by path and then through the system linker (ROMs that refuse a direct exec);
 *  - downloaded in-app library: loaded in a fresh engine host process ([EngineHostPool]), which
 *    checks its SHA-256 again before loading.
 *
 * Either way the caller gets a [Process] with the engine's stdout + stderr merged on
 * [Process.getInputStream], registered in [ChildProcesses]. Blocking; call off the main thread.
 */
object EngineRunner {
    /**
     * Starts [libName] with [args] in [workDir] with [env] on top of the Go runtime knobs.
     * [linkerFallback]: also try `linker64 <binary>` for an exec'd binary (the sites that always
     * did so keep doing it). Throws [EngineAddonMissingException] when the engine is nowhere.
     */
    fun start(
        context: Context,
        libName: String,
        name: String,
        args: List<String>,
        workDir: File?,
        env: Map<String, String> = emptyMap(),
        linkerFallback: Boolean = true,
        /** False keeps stderr apart on [Process.getErrorStream] (a caller that parses stdout). */
        mergeStderr: Boolean = true,
    ): Process {
        val app = context.applicationContext ?: context
        val binary = NativeBins.resolve(app, libName) ?: throw EngineAddonMissingException(libName)
        return when (binary) {
            is EngineBinary.Exec -> exec(app, binary.file, name, args, workDir, env, linkerFallback, mergeStderr)
            is EngineBinary.Library -> try {
                hosted(app, binary, name, args, workDir, env, mergeStderr)
            } catch (e: EngineHostException) {
                if (e.code != EngineHostProtocol.ERR_HASH && e.code != EngineHostProtocol.ERR_SIZE && e.code != EngineHostProtocol.ERR_DECRYPT) {
                    AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $name ($libName) could not start in-app: code ${e.code} ${e.message}")
                    throw e
                }
                // The file changed since it was checked: never load it, forget it, and use the
                // add-on APK if one is installed; otherwise the user downloads it again.
                AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $libName failed its check (${e.message}); removed")
                EngineDownloads.markBroken(app, libName)
                val addon = EngineAddons.forLib(libName)
                val fallback = addon?.let { NativeBins.fromAddon(app, it) }
                    ?: throw IllegalStateException(brokenMessage(addon), e)
                exec(app, fallback, name, args, workDir, env, linkerFallback, mergeStderr)
            } catch (e: Throwable) {
                // Binding or talking to the host failed (not the library itself): say so in the log.
                AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $name ($libName) engine host failed: ${e.message.orEmpty().take(160)}")
                throw e
            }
        }
    }

    /** Old path: exec the binary with the app's UID, plain path first, then via the linker. */
    fun exec(
        context: Context,
        bin: File,
        name: String,
        args: List<String>,
        workDir: File?,
        env: Map<String, String>,
        linkerFallback: Boolean = true,
        mergeStderr: Boolean = true,
    ): Process {
        val attempts = if (linkerFallback) {
            listOfNotNull(
                TorExec.argv(bin, args),
                TorExec.detectLinker()?.let { TorExec.argv(bin, args, linker = it) },
            ).distinct()
        } else {
            listOf(listOf(bin.absolutePath) + args)
        }
        var last: Throwable? = null
        for (argv in attempts) {
            val started = runCatching {
                ProcessBuilder(argv).redirectErrorStream(mergeStderr).also { pb ->
                    if (workDir != null) pb.directory(workDir)
                    pb.environment().putAll(env)
                }.startTracked(name, context)
            }
            started.getOrNull()?.let { return it }
            last = started.exceptionOrNull()
        }
        AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $name: could not exec ${bin.name} (${attempts.size} way(s)): ${last?.message.orEmpty().take(160)}")
        throw IllegalStateException("could not start ${bin.name}", last)
    }

    private fun hosted(
        context: Context,
        lib: EngineBinary.Library,
        name: String,
        args: List<String>,
        workDir: File?,
        env: Map<String, String>,
        mergeStderr: Boolean,
    ): Process {
        val fullEnv = LinkedHashMap(env)
        GoRuntimeEnv.applyTo(fullEnv, context)
        workDir?.mkdirs()
        val proc = EngineHostPool.start(
            context = context,
            lib = lib.file,
            size = lib.size,
            sha256 = lib.sha256,
            argv = listOf(lib.file.absolutePath) + args,
            env = fullEnv,
            workDir = workDir,
            mergeStderr = mergeStderr,
        )
        AppLogRepository.info(LogSource.SERVICE, "[ENGINE] $name runs as in-app library ${lib.file.name} ${lib.version}")
        return ChildProcesses.track(name, proc)
    }

    private fun brokenMessage(addon: EngineAddon?): String =
        "فایل موتور «${addon?.title ?: "?"}» آسیب دیده بود و پاک شد. از تنظیمات › موتورهای داخل برنامه دوباره دانلودش کنید."
}

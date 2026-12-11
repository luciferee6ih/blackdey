package com.uacspoofer.mobile.runtime

import java.io.File

/**
 * Finds and kills native cores left behind by an earlier app process.
 *
 * When Android kills the app (low memory, crash, force-stop on some ROMs) a core it exec'd is
 * re-parented to init (PPid 1) and can keep running for days: an xray / tor / add-on binary
 * holding sockets, waking the CPU and draining the battery with no tunnel attached. /proc only
 * shows this app's own UID on modern Android, and only processes whose parent is init and whose
 * command line is not one of the app's own processes are touched. A live session's cores always
 * have an app process as parent, so they are never candidates.
 */
object OrphanReaper {
    data class Candidate(val pid: Int, val name: String)

    /**
     * Pure check on /proc/<pid>/status and /proc/<pid>/cmdline contents (cmdline with NUL
     * separators). True only for a process of [uid] whose parent is init, that is not an app
     * process of [packageName], and that runs an absolute-path binary.
     */
    fun isOrphan(status: String, cmdline: String, uid: Int, packageName: String): Boolean {
        val ppid = field(status, "PPid")?.trim()?.toIntOrNull() ?: return false
        if (ppid != 1) return false
        val realUid = field(status, "Uid")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull() ?: return false
        if (realUid != uid) return false
        val argv0 = cmdline.substringBefore('\u0000').trim()
        if (argv0.isEmpty()) return false
        if (argv0 == packageName || argv0.startsWith("$packageName:")) return false
        return argv0.startsWith("/")
    }

    private fun field(status: String, key: String): String? =
        status.lineSequence().firstOrNull { it.startsWith("$key:") }?.substringAfter(':')

    /** Scans /proc for orphans of this app. Never includes this process. */
    fun scan(packageName: String, proc: File = File("/proc")): List<Candidate> {
        val myPid = android.os.Process.myPid()
        val uid = android.os.Process.myUid()
        val dirs = proc.listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) } ?: return emptyList()
        val out = ArrayList<Candidate>()
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            if (pid == myPid) continue
            val status = runCatching { File(dir, "status").readText() }.getOrNull() ?: continue
            val cmd = runCatching { File(dir, "cmdline").readText() }.getOrNull() ?: continue
            if (isOrphan(status, cmd, uid, packageName)) {
                out.add(Candidate(pid, cmd.substringBefore('\u0000').substringAfterLast('/').take(40)))
            }
        }
        return out
    }

    /** Kills every orphan found (SIGKILL, same UID only). Returns their names. Blocking IO. */
    fun reap(packageName: String, reason: String): List<String> {
        val found = runCatching { scan(packageName) }.getOrDefault(emptyList())
        if (found.isEmpty()) return emptyList()
        found.forEach { runCatching { android.os.Process.killProcess(it.pid) } }
        runCatching {
            com.uacspoofer.mobile.logging.AppLogRepository.warning(
                com.uacspoofer.mobile.logging.LogSource.SERVICE,
                "Killed ${found.size} orphaned core process(es) ($reason): " + found.joinToString(",") { it.name },
            )
        }
        return found.map { it.name }
    }
}

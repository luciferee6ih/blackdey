package com.uacspoofer.mobile.logging

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow


object AppLogRepository {
    private const val MAX_ENTRIES = 2_000
    private val sequence = AtomicLong(0L)
    private val lock = Any()
    private val mutableEntries = MutableStateFlow<List<AppLogEntry>>(emptyList())

    val entries: StateFlow<List<AppLogEntry>> = mutableEntries.asStateFlow()

    /** Mirror POW lines to logcat (tag UAC-POW) so release builds can be read over adb. */
    @Volatile var powLogcatMirror: Boolean = true
    private const val LOGCAT_TAG = "SMG-POW"

    /** Mirror TOR lines to logcat (tag UAC-TOR). */
    @Volatile var torLogcatMirror: Boolean = true
    private const val TOR_LOGCAT_TAG = "SMG-TOR"

    /** Mirror Auto/ECH (ADAPTIVE) lines to logcat (tag UAC-ADAPT). */
    @Volatile var adaptLogcatMirror: Boolean = true
    private const val ADAPT_LOGCAT_TAG = "SMG-ADAPT"

    /**
     * True while the live log page is on screen. With it closed, DEBUG lines are capped at
     * [DEBUG_CAP_PER_WINDOW] per [DEBUG_WINDOW_MS]: a chatty engine no longer copies the whole
     * log list hundreds of times a minute in the background. INFO and above are always kept.
     */
    @Volatile var viewerOpen: Boolean = false
    private const val DEBUG_WINDOW_MS = 10_000L
    private const val DEBUG_CAP_PER_WINDOW = 40
    @Volatile private var debugWindowStart = 0L
    @Volatile private var debugInWindow = 0
    private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

    init {
        info(LogSource.APP, "Live logging initialized")
    }

    /** Whether a DEBUG line may be kept now (always while the live log page is open). */
    internal fun admitDebug(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (viewerOpen) return true
        synchronized(lock) {
            if (nowMs - debugWindowStart > DEBUG_WINDOW_MS || nowMs < debugWindowStart) {
                debugWindowStart = nowMs
                debugInWindow = 0
            }
            debugInWindow++
            return debugInWindow <= DEBUG_CAP_PER_WINDOW
        }
    }

    fun debug(source: LogSource, message: String) = append(LogLevel.DEBUG, source, message)
    fun info(source: LogSource, message: String) = append(LogLevel.INFO, source, message)
    fun success(source: LogSource, message: String) = append(LogLevel.SUCCESS, source, message)
    fun warning(source: LogSource, message: String, error: Throwable? = null) =
        append(LogLevel.WARNING, source, withError(message, error))

    fun error(source: LogSource, message: String, error: Throwable? = null) =
        append(LogLevel.ERROR, source, withError(message, error))

    fun clear() {
        synchronized(lock) { mutableEntries.value = emptyList() }
    }

    fun snapshotText(snapshot: List<AppLogEntry> = entries.value): String = snapshot.joinToString(separator = "\n") { entry ->
        "${entry.timestamp}  ${entry.level.label.padEnd(5)}  ${entry.source.label.padEnd(7)}  ${entry.message}"
    }

    fun entryCount(): Int = entries.value.size

    fun estimatedBytes(): Long = entries.value.sumOf { entry ->
        80L + (entry.message.length + entry.timestamp.length + entry.source.label.length) * 2L
    }

    private fun append(level: LogLevel, source: LogSource, rawMessage: String) {
        val message = rawMessage
            .replace('\r', ' ')
            .lineSequence()
            .joinToString(" ") { it.trim() }
            .trim()
            .take(2_000)
        if (message.isEmpty()) return
        if (level == LogLevel.DEBUG && !admitDebug()) return
        if (source == LogSource.POW && powLogcatMirror) mirrorToLogcat(level, message)
        if (source == LogSource.TOR && torLogcatMirror) mirrorToLogcat(level, message, TOR_LOGCAT_TAG)
        if (source == LogSource.ADAPTIVE && adaptLogcatMirror) mirrorToLogcat(level, message, ADAPT_LOGCAT_TAG)
        if (source == LogSource.TUN && message.startsWith("[TUN]")) mirrorToLogcat(level, message, "SMG-TUN")

        val entry = AppLogEntry(
            id = sequence.incrementAndGet(),
            timestamp = timeFormat.get()!!.format(Date()),
            level = level,
            source = source,
            message = message,
        )
        synchronized(lock) {
            val current = mutableEntries.value
            mutableEntries.value = if (current.size < MAX_ENTRIES) {
                current + entry
            } else {
                current.drop(current.size - MAX_ENTRIES + 1) + entry
            }
        }
    }

    private fun mirrorToLogcat(level: LogLevel, message: String, tag: String = LOGCAT_TAG) {
        val priority = when (level) {
            LogLevel.DEBUG -> android.util.Log.DEBUG
            LogLevel.INFO, LogLevel.SUCCESS -> android.util.Log.INFO
            LogLevel.WARNING -> android.util.Log.WARN
            LogLevel.ERROR -> android.util.Log.ERROR
        }
        // runCatching: android.util.Log is a stub in JVM unit tests.
        runCatching { android.util.Log.println(priority, tag, message) }
    }

    private fun withError(message: String, error: Throwable?): String = if (error == null) {
        message
    } else {
        "$message — ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
    }
}

data class AppLogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val source: LogSource,
    val message: String,
)

enum class LogLevel(val label: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    SUCCESS("OK"),
    WARNING("WARN"),
    ERROR("ERROR"),
}

enum class LogSource(val label: String) {
    APP("APP"),
    SERVICE("SERVICE"),
    ADAPTIVE("ADAPT"),
    XRAY("XRAY"),
    PROXY("PROXY"),
    TUN("TUN"),
    TOR("TOR"),
    /** Engine 3, WARP UAC. */
    POW("WARP UAC"),
    /** Engine 4, DIRECT UAC. */
    DIRECT("DIRECT UAC"),
}

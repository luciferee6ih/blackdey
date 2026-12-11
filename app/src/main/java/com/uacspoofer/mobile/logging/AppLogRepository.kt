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

    // Lines live in a fixed ring; the public list is rebuilt at most every PUBLISH_MS,
    // and only while the log page is open. Saves a 2000-item copy per log line.
    private val ring = ArrayDeque<AppLogEntry>(MAX_ENTRIES)
    private const val PUBLISH_MS = 250L
    @Volatile private var lastPublishMs = 0L
    @Volatile private var dirty = false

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
        set(value) {
            field = value
            if (value) publishNow()
        }
    private const val DEBUG_WINDOW_MS = 10_000L
    private const val DEBUG_CAP_PER_WINDOW = 40
    @Volatile private var debugWindowStart = 0L
    @Volatile private var debugInWindow = 0
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val reusableDate = Date()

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
        synchronized(lock) {
            ring.clear()
            dirty = false
            mutableEntries.value = emptyList()
        }
    }

    /** Current lines, always fresh (the [entries] flow may lag while the log page is closed). */
    fun snapshot(): List<AppLogEntry> = synchronized(lock) {
        if (viewerOpen && dirty) publishLocked(System.currentTimeMillis())
        if (dirty) ring.toList() else mutableEntries.value
    }

    /** Publishes lines held back by the throttle (called by the open log page). */
    fun flushIfDirty() {
        if (dirty && viewerOpen) publishNow()
    }

    private fun publishNow() = synchronized(lock) { publishLocked(System.currentTimeMillis()) }

    private fun publishLocked(nowMs: Long) {
        mutableEntries.value = ring.toList()
        lastPublishMs = nowMs
        dirty = false
    }

    fun snapshotText(snapshot: List<AppLogEntry> = snapshot()): String = snapshot.joinToString(separator = "\n") { entry ->
        "${entry.timestamp}  ${entry.level.label.padEnd(5)}  ${entry.source.label.padEnd(7)}  ${entry.message}"
    }

    fun entryCount(): Int = synchronized(lock) { ring.size }

    fun estimatedBytes(): Long = synchronized(lock) {
        ring.sumOf { entry ->
            80L + (entry.message.length + entry.timestamp.length + entry.source.label.length) * 2L
        }
    }

    /**
     * Wall time of the last thing any engine reported (a log line, even a debug line that the
     * rate cap drops, or [touch]). The service's connect watchdog reads it as "still making
     * progress".
     */
    @Volatile var lastActivityMs: Long = 0L
        private set

    /** Progress without a log line (a rescue scan step, a route switch). */
    fun touch() {
        lastActivityMs = System.currentTimeMillis()
    }

    private fun append(level: LogLevel, source: LogSource, rawMessage: String) {
        lastActivityMs = System.currentTimeMillis()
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

        synchronized(lock) {
            val now = System.currentTimeMillis()
            reusableDate.time = now
            val entry = AppLogEntry(
                id = sequence.incrementAndGet(),
                timestamp = timeFormat.format(reusableDate),
                level = level,
                source = source,
                message = message,
            )
            if (ring.size >= MAX_ENTRIES) ring.removeFirst()
            ring.addLast(entry)
            dirty = true
            if (viewerOpen && (now - lastPublishMs >= PUBLISH_MS || now < lastPublishMs)) publishLocked(now)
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

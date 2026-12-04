package com.uacspoofer.mobile.engine.chain

/** Where the chain writes its live-log lines; the runner adds the engine's tag. */
interface ChainLog {
    fun info(message: String)
    fun warn(message: String)
    fun ok(message: String)
}

/** The outer leg: reaches past the filter and serves a loopback SOCKS5. */
interface OuterLeg {
    val name: String

    /** Starts the leg serving SOCKS5 on 127.0.0.1:[port]; returns once it is up, or throws with the reason. */
    suspend fun start(port: Int)

    fun isAlive(): Boolean

    suspend fun stop()
}

/** The empty hop 1 of a single-core engine ([ChainOuter.NONE]): nothing to start, always "up". */
object NoOuterLeg : OuterLeg {
    override val name = "network"
    override suspend fun start(port: Int) = Unit
    override fun isAlive(): Boolean = true
    override suspend fun stop() = Unit
}

/** One thing the inner core can try: a Psiphon strategy, a batch of Tor bridges. */
data class InnerAttempt(
    /** Stable across connects: the key a bad (Iranian) exit is remembered under. */
    val key: String,
    /** What the live log shows for it. */
    val label: String,
)

/** The inner core: picks the exit and dials every connection through the outer leg. */
interface InnerLeg {
    val name: String

    /** Everything this connect may try, best first, before [ChainOrder] puts known-bad ones last. */
    fun attempts(): List<InnerAttempt>

    /**
     * Starts the core for [attempt], dialing through the SOCKS5 at 127.0.0.1:[upstreamPort] and
     * serving its own SOCKS5, on 127.0.0.1:[port] unless the core keeps a fixed port; returns the
     * port it serves once it is connected, or throws.
     */
    suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int

    fun isAlive(): Boolean

    suspend fun stop()
}

/** The country the chain comes out in, and who answered. */
data class ChainExit(val countryCode: String, val via: String)

/** The checks between steps; real network calls in the app, fakes in tests. */
interface ChainProbe {
    /** True when a SOCKS5 server on 127.0.0.1:[port] answers a no-auth greeting. */
    fun socksGreets(port: Int): Boolean

    /** One real HTTPS request through 127.0.0.1:[port]; its time in ms, null when none answered. */
    suspend fun realRequestMs(port: Int): Long?

    /** The exit country seen through 127.0.0.1:[port]; null when the lookup failed. */
    suspend fun exit(port: Int): ChainExit?
}

enum class ChainPhase { IDLE, OUTER, INNER, REQUEST, EXIT_CHECK, CONNECTED, FAILED }

/** What one inner attempt ended with, for [ChainMemory]. */
data class ChainAttemptResult(
    val ok: Boolean,
    val latencyMs: Long? = null,
    val exitCountry: String = "",
    val badExit: Boolean = false,
    val reason: String = "",
)

/** A chain that is up: the outer leg's port, the inner core's port, and where it comes out. */
data class ChainSession(
    val spec: ChainSpec,
    val outerPort: Int,
    val innerPort: Int,
    val attempt: InnerAttempt,
    val exitCountry: String,
    val latencyMs: Long,
    val elapsedMs: Long,
)

/** A chain that did not come up; [stage] says which leg failed last. */
class ChainException(message: String, val stage: ChainPhase, cause: Throwable? = null) : IllegalStateException(message, cause)

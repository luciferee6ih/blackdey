package com.uacspoofer.mobile.engine.direct

/** Timing rules for Direct's connect path (kept here so tests can pin them). */
internal object DirectStartupPolicy {
    /**
     * The strategy learner's 1 MB throughput score runs this long after "connected", so the
     * user's first page loads are not competing with it. It is not part of the connect.
     */
    const val THROUGHPUT_SCORE_DELAY_MS = 15_000L
}

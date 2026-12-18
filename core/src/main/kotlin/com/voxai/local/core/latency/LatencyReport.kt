package com.voxai.local.core.latency

/**
 * Timing shown on the pill.
 *
 * [answered] selects `Answered - N ms`. Otherwise the line is `Intent: N ms, UI: M ms`.
 */
data class LatencyReport(
    val intentMs: Long,
    val uiMs: Long,
    val answered: Boolean,
) {
    init {
        require(intentMs >= 0 && uiMs >= 0)
    }

    /** Pill text. Both inputs are non-negative; the constructor rejects negatives. */
    fun label(): String = if (answered) {
        "Answered - $intentMs ms"
    } else {
        "Intent: $intentMs ms, UI: $uiMs ms"
    }
}

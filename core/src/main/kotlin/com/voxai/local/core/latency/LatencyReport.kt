package com.voxai.local.core.latency

data class LatencyReport(
    val intentMs: Long,
    val uiMs: Long,
    val answered: Boolean,
) {
    init {
        require(intentMs >= 0 && uiMs >= 0)
    }

    fun label(): String = if (answered) {
        "Answered - $intentMs ms"
    } else {
        "Intent: $intentMs ms, UI: $uiMs ms"
    }
}

package com.voxai.local.core.voice

/**
 * Hard maximum continuous listening duration.
 *
 * A forgotten session must not leave the microphone or the accessibility
 * service acting indefinitely. The default cap is 10 minutes.
 */
object SessionCap {
    const val MAX_MS = 10L * 60L * 1000L
    const val STATUS = "Listening stopped after 10 minutes."

    /** True when [startedAtMs] is set and [nowMs] is at least [capMs] later. */
    fun expired(startedAtMs: Long, nowMs: Long, capMs: Long = MAX_MS): Boolean {
        if (startedAtMs <= 0L) return false
        return nowMs - startedAtMs >= capMs
    }

    /** Milliseconds remaining, or 0 when the cap has already fired. */
    fun remainingMs(startedAtMs: Long, nowMs: Long, capMs: Long = MAX_MS): Long {
        if (startedAtMs <= 0L) return capMs
        return (capMs - (nowMs - startedAtMs)).coerceAtLeast(0L)
    }
}

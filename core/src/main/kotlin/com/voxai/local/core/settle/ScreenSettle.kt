package com.voxai.local.core.settle

/** Accessibility events that mean the window is still changing. */
enum class UiChangeKind {
    WINDOW_STATE,
    WINDOW_CONTENT,
    OTHER,
}

/**
 * Quiet detector for post-action screenshots.
 *
 * A wait ends when no `TYPE_WINDOW_STATE_CHANGED` or
 * `TYPE_WINDOW_CONTENT_CHANGED` event has arrived for [quietMs], or when
 * [capMs] has elapsed, whichever comes first. A screen that has already been
 * quiet for [quietMs] proceeds immediately.
 */
class ScreenSettleDetector(
    val quietMs: Long = QUIET_MS,
    val capMs: Long = CAP_MS,
) {
    var lastChangeAt: Long = Long.MIN_VALUE
        private set

    /** Record a UI event. Only window-state and window-content events reset quiet. */
    fun onEvent(kind: UiChangeKind, nowMs: Long) {
        if (kind == UiChangeKind.WINDOW_STATE || kind == UiChangeKind.WINDOW_CONTENT) {
            lastChangeAt = nowMs
        }
    }

    /**
     * Milliseconds still to wait. Zero means the screen is settled or the
     * hard cap has been reached.
     */
    fun remainingMs(nowMs: Long, waitStartedAt: Long): Long {
        val elapsed = (nowMs - waitStartedAt).coerceAtLeast(0L)
        if (elapsed >= capMs) return 0L
        val quietFor = if (lastChangeAt == Long.MIN_VALUE) {
            elapsed
        } else {
            (nowMs - lastChangeAt).coerceAtLeast(0L)
        }
        val quietNeed = (quietMs - quietFor).coerceAtLeast(0L)
        val capNeed = capMs - elapsed
        return minOf(quietNeed, capNeed)
    }

    /** True when [remainingMs] is zero. */
    fun settled(nowMs: Long, waitStartedAt: Long): Boolean = remainingMs(nowMs, waitStartedAt) == 0L

    companion object {
        const val QUIET_MS = 250L
        const val CAP_MS = 2_500L
    }
}

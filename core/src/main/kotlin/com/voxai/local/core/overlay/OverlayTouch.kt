package com.voxai.local.core.overlay

/**
 * Touch rules for the two overlay windows.
 *
 * The pill must receive taps on Stop and Close. The feedback layer is
 * match-parent and must never take those taps. A frozen "Listening" pill
 * after Stop is a state-sync failure, not a reason to leave capture running.
 */
object OverlayTouch {
    fun pillReceivesTaps(flags: Set<OverlayFlag> = OverlayWindows.pillFlags()): Boolean {
        return OverlayFlag.NOT_TOUCHABLE !in flags &&
            OverlayFlag.NOT_FOCUSABLE in flags &&
            OverlayFlag.NOT_TOUCH_MODAL in flags
    }

    fun feedbackPassesTouchesThrough(flags: Set<OverlayFlag> = OverlayWindows.feedbackFlags()): Boolean {
        return OverlayFlag.NOT_TOUCHABLE in flags
    }

    /** Overlay chrome after any Stop entry point. */
    fun pillShowsListening(listening: Boolean, stopped: Boolean): Boolean {
        return listening && !stopped
    }
}

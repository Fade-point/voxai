package com.voxai.local.core.safety

/** Why an automated tap or type was not performed. */
enum class InterruptReason {
    NONE,
    STALE_SCREEN,
    USER_TOUCH,
}

/**
 * Stale-screen and user-touch interrupt.
 *
 * A real `TYPE_TOUCH_INTERACTION_START` pauses automation so VoxAI does not
 * fight the user's fingers. A fingerprint mismatch after inference aborts
 * the proposed action so a tap cannot land on the wrong control.
 */
class ActionInterrupt {
    var pausedByTouch: Boolean = false
        private set

    /** Pause automation. Synthetic gestures pass [synthetic] true and are ignored. */
    fun onUserTouch(synthetic: Boolean) {
        if (!synthetic) pausedByTouch = true
    }

    /** Clear the pause at the start of a new user command. */
    fun clearPause() {
        pausedByTouch = false
    }

    /** Decide whether the pending tap or type must be dropped. */
    fun decide(beforeHash: String, afterHash: String): InterruptReason {
        if (pausedByTouch) return InterruptReason.USER_TOUCH
        if (ScreenFingerprint.stale(beforeHash, afterHash)) return InterruptReason.STALE_SCREEN
        return InterruptReason.NONE
    }

    companion object {
        const val STALE_STATUS = "The screen changed, so I didn't tap."
        const val TOUCH_STATUS = "Paused — you touched the screen."
    }
}

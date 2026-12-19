package com.voxai.local.core.voice

/**
 * Timing for the Android SpeechRecognizer start and stop earcons.
 *
 * `startListening()` is asynchronous IPC. Restoring volume when that call
 * returns is too early: the beep often plays after `onReadyForSpeech`.
 * Hold the dip until ready plus a short tail, keep a watchdog, restore
 * immediately on error or user stop, and dip again around the end cue.
 */
object EarconTiming {
    const val READY_HOLD_MS = 200L
    const val END_HOLD_MS = 250L
    const val WATCHDOG_MS = 2_500L
}

enum class EarconPhase {
    IDLE,
    HOLDING_START,
    HOLDING_END,
}

/** One scheduled restore. [immediate] skips the delay. */
data class EarconRestore(
    val delayMs: Long,
    val immediate: Boolean,
)

/**
 * Pure lifecycle for one recognizer earcon window.
 *
 * Tests drive this without Android audio APIs. [EarconGuard] applies the
 * same holds to the real streams.
 */
class EarconSession {
    var holding: Boolean = false
        private set

    var phase: EarconPhase = EarconPhase.IDLE
        private set

    /** Dip before `startListening`. Returns the watchdog delay. */
    fun onStartListening(): Long {
        holding = true
        phase = EarconPhase.HOLDING_START
        return EarconTiming.WATCHDOG_MS
    }

    /**
     * Mic is open. Keep holding for [EarconTiming.READY_HOLD_MS] so a late
     * start beep is still covered, then restore.
     */
    fun onReadyForSpeech(): EarconRestore? {
        if (!holding || phase != EarconPhase.HOLDING_START) return null
        return EarconRestore(delayMs = EarconTiming.READY_HOLD_MS, immediate = false)
    }

    /** End beep window. Dip again and restore after [EarconTiming.END_HOLD_MS]. */
    fun onEndCue(): EarconRestore {
        holding = true
        phase = EarconPhase.HOLDING_END
        return EarconRestore(delayMs = EarconTiming.END_HOLD_MS, immediate = false)
    }

    /** Error, user stop, or cancel. Put volumes back immediately. */
    fun onErrorOrStop(): EarconRestore {
        holding = false
        phase = EarconPhase.IDLE
        return EarconRestore(delayMs = 0L, immediate = true)
    }

    /** Ready never arrived. Restore so a stuck dip cannot linger. */
    fun onWatchdog(): EarconRestore? {
        if (!holding) return null
        holding = false
        phase = EarconPhase.IDLE
        return EarconRestore(delayMs = 0L, immediate = true)
    }

    /** Delayed restore fired. */
    fun onRestored() {
        holding = false
        phase = EarconPhase.IDLE
    }
}

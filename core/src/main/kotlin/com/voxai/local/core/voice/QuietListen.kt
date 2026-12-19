package com.voxai.local.core.voice

/**
 * Quiet open listening.
 *
 * Fluid capture has no start/stop earcon. The Android recognizer is one-shot
 * and plays a system beep on each [restart]. Longer silence windows cut those
 * cycles. Earcon streams may be dipped only for the beep, then restored.
 * Alarm, ring, and voice-call volumes are never touched.
 */
object QuietListen {
    const val COMPLETE_SILENCE_MS = 2_500
    const val POSSIBLY_COMPLETE_SILENCE_MS = 1_800
    const val MINIMUM_LENGTH_MS = 1_200
    const val RESTART_DELAY_MS = 450
    const val EARCON_RESTORE_MS = EarconTiming.WATCHDOG_MS
    const val EARCON_READY_HOLD_MS = EarconTiming.READY_HOLD_MS
    const val EARCON_END_HOLD_MS = EarconTiming.END_HOLD_MS

    val silencedStreams: List<String> = listOf("music", "system", "notification")
    val untouchedStreams: List<String> = listOf("alarm", "ring", "voice_call")

    fun maySilence(stream: String): Boolean = stream in silencedStreams && stream !in untouchedStreams

    fun mustRestoreAfterEarcon(): Boolean = true

    fun unmatchedSpeechIsSilent(): Boolean = !CommandFeedback.shouldSpeak(CommandFeedback.UNMATCHED)
}

/** Saved stream volumes that must be put back after a beep window. */
data class StreamVolume(
    val stream: String,
    val volume: Int,
    val muted: Boolean,
)

/** Records volumes before an earcon dip and restores that exact snapshot. */
class VolumeSnapshot {
    private var saved: List<StreamVolume>? = null

    val holding: Boolean get() = saved != null

    fun capture(current: List<StreamVolume>) {
        if (saved == null) saved = current
    }

    fun restore(): List<StreamVolume> {
        val snapshot = saved ?: return emptyList()
        saved = null
        return snapshot
    }
}

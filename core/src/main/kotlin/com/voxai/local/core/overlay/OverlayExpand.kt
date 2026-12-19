package com.voxai.local.core.overlay

/** Compact waveform-only, or the full pill with Start / Stop and Close. */
enum class OverlayExpandPhase {
    COLLAPSED,
    EXPANDED,
}

/**
 * Overlay expand / collapse state.
 *
 * The overlay starts collapsed. A waveform tap toggles. A drag past touch
 * slop never toggles. Dismiss and a fresh show both reset to collapsed.
 */
class OverlayExpandMachine {
    var phase: OverlayExpandPhase = OverlayExpandPhase.COLLAPSED
        private set

    var dragging: Boolean = false
        private set

    val expanded: Boolean get() = phase == OverlayExpandPhase.EXPANDED

    /** Overlay became visible. Always start as the compact waveform. */
    fun onShow() {
        phase = OverlayExpandPhase.COLLAPSED
        dragging = false
    }

    /** Overlay was closed or hidden. Next show is collapsed again. */
    fun onDismiss() {
        phase = OverlayExpandPhase.COLLAPSED
        dragging = false
    }

    /** Finger went down on the waveform or the drag handle. */
    fun onPointerDown() {
        dragging = false
    }

    /** Movement passed touch slop. Later release must not toggle. */
    fun onDragPastSlop() {
        dragging = true
    }

    /** Finger lifted. Clears the drag mark after the gesture ends. */
    fun onPointerUp() {
        dragging = false
    }

    /**
     * Force the full pill open so a five-second confirmation can show the
     * banner, countdown, and Stop. Returns true when the phase changed.
     */
    fun expandForConfirm(): Boolean {
        if (phase == OverlayExpandPhase.EXPANDED) return false
        phase = OverlayExpandPhase.EXPANDED
        dragging = false
        return true
    }

    /**
     * Waveform tap. [movedPastSlop] is true when this gesture dragged.
     * Returns true when the phase changed.
     */
    fun onWaveformTap(movedPastSlop: Boolean): Boolean {
        if (movedPastSlop || dragging) {
            dragging = false
            return false
        }
        phase = if (phase == OverlayExpandPhase.COLLAPSED) {
            OverlayExpandPhase.EXPANDED
        } else {
            OverlayExpandPhase.COLLAPSED
        }
        return true
    }
}

/** Live microphone level helpers for the overlay waveform. */
object MicLevel {
    /** Map Android `onRmsChanged` dB into 0..1. */
    fun fromRmsDb(rmsdB: Float): Float = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)

    /** PCM16 RMS already scaled to 0..1. */
    fun fromRms(rms: Double): Float = rms.toFloat().coerceIn(0f, 1f)

    /** Exponential smooth so the bars do not strobe. */
    fun smooth(previous: Float, next: Float, alpha: Float = 0.32f): Float {
        val clamped = next.coerceIn(0f, 1f)
        return (previous + (clamped - previous) * alpha.coerceIn(0.05f, 1f)).coerceIn(0f, 1f)
    }
}

package com.voxai.local.core.overlay

/**
 * Pill container opacity for the compact waveform and the expanded overlay.
 *
 * Compact fill stays in the 55–65% range so content underneath remains
 * visible. Expanded fill is fully opaque. Waveform bars stay at full opacity
 * because only the container fill and stroke change.
 */
object OverlayPillChrome {
    const val COMPACT_FILL_ALPHA = 0.60f
    const val EXPANDED_FILL_ALPHA = 1.0f
    const val COMPACT_STROKE_ALPHA = 0.42f
    const val EXPANDED_STROKE_ALPHA = 0f
    const val WAVEFORM_ALPHA = 1.0f

    fun fillAlpha(expanded: Boolean): Float {
        return if (expanded) EXPANDED_FILL_ALPHA else COMPACT_FILL_ALPHA
    }

    fun strokeAlpha(expanded: Boolean): Float {
        return if (expanded) EXPANDED_STROKE_ALPHA else COMPACT_STROKE_ALPHA
    }

    /** ARGB color with [alpha] applied to the RGB channels of [color]. */
    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}

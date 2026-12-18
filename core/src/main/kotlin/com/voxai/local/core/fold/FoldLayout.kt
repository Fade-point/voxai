package com.voxai.local.core.fold

import kotlin.math.round
import kotlin.math.sqrt

enum class HingeOrientation {
    HORIZONTAL,
    VERTICAL,
}

enum class HingeState {
    FLAT,
    HALF_OPENED,
}

enum class WindowSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

enum class Posture {
    COVER,
    UNFOLDED,
    BOOK,
    TABLETOP,
}

enum class PaneMode {
    SINGLE,
    TWO_PANE,
    TABLETOP,
}

data class Hinge(
    val orientation: HingeOrientation,
    val state: HingeState,
    val separating: Boolean,
)

data class FoldDecision(
    val posture: Posture,
    val paneMode: PaneMode,
    val sizeClass: WindowSizeClass,
)

object ZFold8 {
    const val COVER_WIDTH_PX = 1248
    const val COVER_HEIGHT_PX = 1972
    const val COVER_DIAGONAL_INCHES = 5.5
    const val INNER_WIDTH_PX = 2448
    const val INNER_HEIGHT_PX = 1848
    const val INNER_DIAGONAL_INCHES = 7.6

    fun dpi(widthPx: Int, heightPx: Int, diagonalInches: Double): Double {
        val diagonalPx = sqrt(widthPx.toDouble() * widthPx + heightPx.toDouble() * heightPx)
        return diagonalPx / diagonalInches
    }

    fun pxToDp(px: Int, dpi: Double): Int = round(px * 160.0 / dpi).toInt()

    fun coverDpi(): Double = dpi(COVER_WIDTH_PX, COVER_HEIGHT_PX, COVER_DIAGONAL_INCHES)

    fun innerDpi(): Double = dpi(INNER_WIDTH_PX, INNER_HEIGHT_PX, INNER_DIAGONAL_INCHES)

    fun coverWidthDp(): Int = pxToDp(COVER_WIDTH_PX, coverDpi())

    fun coverHeightDp(): Int = pxToDp(COVER_HEIGHT_PX, coverDpi())

    fun innerWidthDp(): Int = pxToDp(INNER_WIDTH_PX, innerDpi())

    fun innerHeightDp(): Int = pxToDp(INNER_HEIGHT_PX, innerDpi())
}

object FoldLayout {
    fun sizeClass(widthDp: Int): WindowSizeClass = when {
        widthDp < 600 -> WindowSizeClass.COMPACT
        widthDp < 840 -> WindowSizeClass.MEDIUM
        else -> WindowSizeClass.EXPANDED
    }

    fun decide(widthDp: Int, heightDp: Int, hinge: Hinge?): FoldDecision {
        require(widthDp >= 0 && heightDp >= 0)
        val size = sizeClass(widthDp)
        if (hinge != null && hinge.state == HingeState.HALF_OPENED && hinge.orientation == HingeOrientation.HORIZONTAL) {
            return FoldDecision(Posture.TABLETOP, PaneMode.TABLETOP, size)
        }
        if (hinge != null && hinge.separating && hinge.orientation == HingeOrientation.VERTICAL && widthDp >= 600) {
            val posture = if (hinge.state == HingeState.HALF_OPENED) Posture.BOOK else Posture.UNFOLDED
            return FoldDecision(posture, PaneMode.TWO_PANE, size)
        }
        if (size == WindowSizeClass.EXPANDED) {
            return FoldDecision(Posture.UNFOLDED, PaneMode.TWO_PANE, size)
        }
        if (size == WindowSizeClass.COMPACT) {
            return FoldDecision(Posture.COVER, PaneMode.SINGLE, size)
        }
        return FoldDecision(Posture.COVER, PaneMode.SINGLE, size)
    }
}

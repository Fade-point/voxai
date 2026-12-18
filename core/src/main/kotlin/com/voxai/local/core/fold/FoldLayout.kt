package com.voxai.local.core.fold

import kotlin.math.round
import kotlin.math.sqrt

/** Hinge axis reported by WindowManager. Horizontal is the tabletop fold. */
enum class HingeOrientation {
    HORIZONTAL,
    VERTICAL,
}

/** Flat open, or paused halfway. Half-opened changes the pane mode. */
enum class HingeState {
    FLAT,
    HALF_OPENED,
}

/** Width class. Compact is under 600 dp, medium under 840 dp, expanded at 840 and above. */
enum class WindowSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

/** Physical pose of a Z Fold-class device, independent of how many panes are drawn. */
enum class Posture {
    COVER,
    UNFOLDED,
    BOOK,
    TABLETOP,
}

/** How the home screen splits the window. */
enum class PaneMode {
    SINGLE,
    TWO_PANE,
    TABLETOP,
}

/** Hinge snapshot. [separating] is true when the hinge splits the window into two regions. */
data class Hinge(
    val orientation: HingeOrientation,
    val state: HingeState,
    val separating: Boolean,
)

/** Posture plus the pane mode the UI should render for the current width. */
data class FoldDecision(
    val posture: Posture,
    val paneMode: PaneMode,
    val sizeClass: WindowSizeClass,
)

/** Pixel sizes of the Galaxy Z Fold 8 cover (5.5") and inner (7.6") displays. */
object ZFold8 {
    const val COVER_WIDTH_PX = 1248
    const val COVER_HEIGHT_PX = 1972
    const val COVER_DIAGONAL_INCHES = 5.5
    const val INNER_WIDTH_PX = 2448
    const val INNER_HEIGHT_PX = 1848
    const val INNER_DIAGONAL_INCHES = 7.6

    /** Diagonal pixels divided by the advertised diagonal, in pixels per inch. */
    fun dpi(widthPx: Int, heightPx: Int, diagonalInches: Double): Double {
        val diagonalPx = sqrt(widthPx.toDouble() * widthPx + heightPx.toDouble() * heightPx)
        return diagonalPx / diagonalInches
    }

    /** Converts pixels to dp at [dpi], using the 160 dpi baseline. */
    fun pxToDp(px: Int, dpi: Double): Int = round(px * 160.0 / dpi).toInt()

    /** DPI implied by the cover panel's pixel size and 5.5" diagonal. */
    fun coverDpi(): Double = dpi(COVER_WIDTH_PX, COVER_HEIGHT_PX, COVER_DIAGONAL_INCHES)

    /** DPI implied by the inner panel's pixel size and 7.6" diagonal. */
    fun innerDpi(): Double = dpi(INNER_WIDTH_PX, INNER_HEIGHT_PX, INNER_DIAGONAL_INCHES)

    /** Cover width in dp. Under 600, so the cover is a single column. */
    fun coverWidthDp(): Int = pxToDp(COVER_WIDTH_PX, coverDpi())

    /** Cover height in dp. */
    fun coverHeightDp(): Int = pxToDp(COVER_HEIGHT_PX, coverDpi())

    /** Inner width in dp. Above 840, so the unfolded inner screen is two panes. */
    fun innerWidthDp(): Int = pxToDp(INNER_WIDTH_PX, innerDpi())

    /** Inner height in dp. */
    fun innerHeightDp(): Int = pxToDp(INNER_HEIGHT_PX, innerDpi())
}

/** Pure fold rules. Callers pass width, height, and an optional hinge. */
object FoldLayout {
    /** Compact under 600 dp, medium under 840 dp, otherwise expanded. */
    fun sizeClass(widthDp: Int): WindowSizeClass = when {
        widthDp < 600 -> WindowSizeClass.COMPACT
        widthDp < 840 -> WindowSizeClass.MEDIUM
        else -> WindowSizeClass.EXPANDED
    }

    /**
     * Tabletop wins on a half-opened horizontal hinge. A separating vertical
     * hinge at 600 dp or wider is book or unfolded two panes. Expanded width
     * without that hinge is still two panes. Every other width is a cover column.
     */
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

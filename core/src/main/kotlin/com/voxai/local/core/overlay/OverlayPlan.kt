package com.voxai.local.core.overlay

/**
 * Which overlay window the session may add.
 *
 * Accessibility overlay is preferred while the accessibility service is the
 * host. Draw-over is the fallback when that window cannot attach, and also
 * the way the pill can appear when listening starts without the service.
 */
enum class OverlayWindowKind {
    ACCESSIBILITY,
    APPLICATION,
}

/** What the home screen should ask for when the pill cannot be shown. */
data class OverlayChoice(
    val window: OverlayWindowKind?,
    val askDrawOverlay: Boolean,
    val askAccessibility: Boolean,
    val detail: String,
) {
    val canShow: Boolean = window != null
}

/** Decides the window type from permission and service state. No Android types. */
object OverlayGate {
    fun choose(
        accessibilityConnected: Boolean,
        accessibilityAttachFailed: Boolean,
        canDrawOverlays: Boolean,
    ): OverlayChoice {
        if (accessibilityConnected && !accessibilityAttachFailed) {
            return OverlayChoice(
                window = OverlayWindowKind.ACCESSIBILITY,
                askDrawOverlay = false,
                askAccessibility = false,
                detail = "accessibility-overlay",
            )
        }
        if (canDrawOverlays) {
            return OverlayChoice(
                window = OverlayWindowKind.APPLICATION,
                askDrawOverlay = false,
                askAccessibility = !accessibilityConnected,
                detail = if (accessibilityAttachFailed) "accessibility-overlay-failed" else "application-overlay",
            )
        }
        if (!accessibilityConnected) {
            return OverlayChoice(
                window = null,
                askDrawOverlay = true,
                askAccessibility = true,
                detail = "needs-access",
            )
        }
        return OverlayChoice(
            window = null,
            askDrawOverlay = true,
            askAccessibility = false,
            detail = "draw-overlay-denied",
        )
    }
}

/** Flags the overlay windows must set. Names, not platform constants. */
enum class OverlayFlag {
    NOT_FOCUSABLE,
    LAYOUT_IN_SCREEN,
    HARDWARE_ACCELERATED,
    NOT_TOUCH_MODAL,
    NOT_TOUCHABLE,
    TRANSLUCENT,
}

object OverlayWindows {
    /** Pill window: touches inside the pill, everything else is not modal. */
    fun pillFlags(): Set<OverlayFlag> = setOf(
        OverlayFlag.NOT_FOCUSABLE,
        OverlayFlag.LAYOUT_IN_SCREEN,
        OverlayFlag.HARDWARE_ACCELERATED,
        OverlayFlag.NOT_TOUCH_MODAL,
        OverlayFlag.TRANSLUCENT,
    )

    /** Feedback window: click-through so taps reach the pill and the app underneath. */
    fun feedbackFlags(): Set<OverlayFlag> = setOf(
        OverlayFlag.NOT_FOCUSABLE,
        OverlayFlag.LAYOUT_IN_SCREEN,
        OverlayFlag.HARDWARE_ACCELERATED,
        OverlayFlag.NOT_TOUCHABLE,
        OverlayFlag.NOT_TOUCH_MODAL,
        OverlayFlag.TRANSLUCENT,
    )
}

/**
 * Visible area of one display.
 *
 * Cover and inner screens of a foldable are different snapshots. Placement
 * is recomputed from the snapshot that is on, not from a cached coordinate.
 */
data class OverlayDisplay(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val statusBarPx: Int,
    val cutoutTopPx: Int,
    val cutoutLeftPx: Int,
    val cutoutRightPx: Int,
    val cutoutBottomPx: Int,
    val navigationBarPx: Int,
)

/** Pixel box of the pill inside the display. */
data class PillLayout(
    val widthPx: Int,
    val heightPx: Int,
    val x: Int,
    val y: Int,
)

/**
 * Keeps the pill on the visible display.
 *
 * A measured size of 0 becomes the minimum pill. Coordinates are clamped
 * inside the status bar, cutout, and navigation insets.
 */
object OverlayPlacement {
    fun minimumWidth(display: OverlayDisplay): Int = dp(display, 280).coerceAtLeast(1)

    fun minimumHeight(display: OverlayDisplay): Int = dp(display, 64).coerceAtLeast(1)

    fun collapsedWidth(display: OverlayDisplay): Int = dp(display, 72).coerceAtLeast(1)

    fun collapsedHeight(display: OverlayDisplay): Int = dp(display, 56).coerceAtLeast(1)

    fun size(
        display: OverlayDisplay,
        measuredWidth: Int,
        measuredHeight: Int,
        collapsed: Boolean = false,
    ): Pair<Int, Int> {
        val frame = frame(display)
        val frameWidth = (frame.right - frame.left).coerceAtLeast(1)
        val frameHeight = (frame.bottom - frame.top).coerceAtLeast(1)
        val minW = (if (collapsed) collapsedWidth(display) else minimumWidth(display)).coerceAtMost(frameWidth)
        val minH = (if (collapsed) collapsedHeight(display) else minimumHeight(display)).coerceAtMost(frameHeight)
        val maxW = (display.widthPx * 0.92f).toInt().coerceIn(minW, frameWidth)
        val width = if (measuredWidth <= 0) {
            minW
        } else {
            measuredWidth.coerceIn(1, maxW)
        }
        val height = if (measuredHeight <= 0) {
            minH
        } else {
            measuredHeight.coerceIn(1, frameHeight)
        }
        return width to height
    }

    /** Top-center, just under the taller of the status bar and the cutout. */
    fun center(
        display: OverlayDisplay,
        measuredWidth: Int,
        measuredHeight: Int,
        collapsed: Boolean = false,
    ): PillLayout {
        val (width, height) = size(display, measuredWidth, measuredHeight, collapsed)
        val frame = frame(display)
        val x = frame.left + ((frame.right - frame.left - width) / 2).coerceAtLeast(0)
        val y = frame.top + dp(display, 8)
        return clamp(display, width, height, x, y)
    }

    /** Drag position, still inside the same visible frame. */
    fun drag(
        display: OverlayDisplay,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        collapsed: Boolean = false,
    ): PillLayout {
        val (safeWidth, safeHeight) = size(display, width, height, collapsed)
        return clamp(display, safeWidth, safeHeight, x, y)
    }

    /**
     * Horizontal center for the expanded pill.
     *
     * Uses `(frameWidth - expandedWidth) / 2` inside the visible frame so
     * cutout insets on the cover and the inner screen stay clear. Vertical
     * position is kept and then clamped.
     */
    fun expandCentered(
        display: OverlayDisplay,
        measuredWidth: Int,
        measuredHeight: Int,
        currentY: Int,
    ): PillLayout {
        val (width, height) = size(display, measuredWidth, measuredHeight, collapsed = false)
        val frame = frame(display)
        val x = frame.left + ((frame.right - frame.left - width) / 2).coerceAtLeast(0)
        return clamp(display, width, height, x, currentY)
    }

    /** Restore the compact waveform to the saved position, clamped on screen. */
    fun restoreCollapsed(
        display: OverlayDisplay,
        compactX: Int,
        compactY: Int,
        measuredWidth: Int,
        measuredHeight: Int,
    ): PillLayout {
        return drag(
            display,
            measuredWidth,
            measuredHeight,
            compactX,
            compactY,
            collapsed = true,
        )
    }

    /** True when the whole pill rectangle lies inside the visible frame. */
    fun fullyVisible(display: OverlayDisplay, layout: PillLayout): Boolean {
        val frame = frame(display)
        return layout.widthPx > 0 &&
            layout.heightPx > 0 &&
            layout.x >= frame.left &&
            layout.y >= frame.top &&
            layout.x + layout.widthPx <= frame.right &&
            layout.y + layout.heightPx <= frame.bottom
    }

    private fun clamp(display: OverlayDisplay, width: Int, height: Int, x: Int, y: Int): PillLayout {
        val frame = frame(display)
        val maxX = (frame.right - width).coerceAtLeast(frame.left)
        val maxY = (frame.bottom - height).coerceAtLeast(frame.top)
        return PillLayout(
            widthPx = width,
            heightPx = height,
            x = x.coerceIn(frame.left, maxX),
            y = y.coerceIn(frame.top, maxY),
        )
    }

    private data class Frame(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun frame(display: OverlayDisplay): Frame {
        val left = display.cutoutLeftPx.coerceAtLeast(0).coerceAtMost((display.widthPx - 1).coerceAtLeast(0))
        val rightInset = display.cutoutRightPx.coerceAtLeast(0)
        val right = (display.widthPx - rightInset).coerceAtLeast(left + 1)
        val top = maxOf(display.statusBarPx, display.cutoutTopPx, 0).coerceAtMost((display.heightPx - 1).coerceAtLeast(0))
        val bottomInset = maxOf(display.navigationBarPx, display.cutoutBottomPx, 0)
        val bottom = (display.heightPx - bottomInset).coerceAtLeast(top + 1)
        return Frame(left, top, right, bottom)
    }

    private fun dp(display: OverlayDisplay, value: Int): Int {
        val density = if (display.density <= 0f) 1f else display.density
        return (value * density).toInt()
    }
}

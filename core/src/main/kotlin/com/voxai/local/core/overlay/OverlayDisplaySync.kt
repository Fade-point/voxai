package com.voxai.local.core.overlay

/** How the overlay should react to a display or configuration callback. */
enum class OverlaySyncAction {
    /** Bounds and insets are unchanged. Leave the windows alone. */
    IGNORE,
    /** Same display, same pixel size. Move the pill if insets changed. */
    REPOSITION,
    /** Pixel size or display identity changed. Drop the windows and add them again. */
    REBIND,
}

/**
 * Decides whether a display callback is a real fold or just a noisy refresh.
 *
 * Samsung foldables fire [android.hardware.display.DisplayManager.DisplayListener]
 * for brightness, refresh rate, and HDR. Those must not remove and re-add the
 * pill. A cover-to-inner size change must.
 */
object OverlayDisplaySync {
    fun decide(
        previous: OverlayDisplay?,
        next: OverlayDisplay,
        previousDisplayId: Int,
        nextDisplayId: Int,
    ): OverlaySyncAction {
        if (previous == null) return OverlaySyncAction.REPOSITION
        if (previousDisplayId != nextDisplayId) return OverlaySyncAction.REBIND
        if (previous.widthPx != next.widthPx || previous.heightPx != next.heightPx) {
            return OverlaySyncAction.REBIND
        }
        if (previous.density != next.density) return OverlaySyncAction.REPOSITION
        if (previous.statusBarPx != next.statusBarPx) return OverlaySyncAction.REPOSITION
        if (previous.cutoutTopPx != next.cutoutTopPx) return OverlaySyncAction.REPOSITION
        if (previous.cutoutLeftPx != next.cutoutLeftPx) return OverlaySyncAction.REPOSITION
        if (previous.cutoutRightPx != next.cutoutRightPx) return OverlaySyncAction.REPOSITION
        if (previous.cutoutBottomPx != next.cutoutBottomPx) return OverlaySyncAction.REPOSITION
        if (previous.navigationBarPx != next.navigationBarPx) return OverlaySyncAction.REPOSITION
        return OverlaySyncAction.IGNORE
    }

    /** True when [updateViewLayout] would actually move or resize the pill. */
    fun layoutChanged(
        currentX: Int,
        currentY: Int,
        currentWidth: Int,
        currentHeight: Int,
        nextX: Int,
        nextY: Int,
        nextWidth: Int,
        nextHeight: Int,
    ): Boolean {
        return currentX != nextX ||
            currentY != nextY ||
            currentWidth != nextWidth ||
            currentHeight != nextHeight
    }
}

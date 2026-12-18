package com.voxai.local.overlay

/** The accessibility service, when it is connected, owns the accessibility overlay. */
interface OverlayHost {
    /** Add the pill, retrying if the window token is not ready yet. */
    fun ensureOverlay()

    /** Reattach after a fold or a display change. */
    fun refreshOverlay()
}

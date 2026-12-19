package com.voxai.local.overlay

import com.voxai.local.ui.VoxUiState

/** The accessibility service, when it is connected, owns the accessibility overlay. */
interface OverlayHost {
    /** Add the pill, retrying if the window token is not ready yet. */
    fun ensureOverlay()

    /** Reposition or rebind after a fold or a display change. */
    fun refreshOverlay()

    /** Remove the windows. Does not by itself stop listening. */
    fun hideOverlay()

    /** Push the latest session state into the pill, including after Stop. */
    fun renderOverlay(state: VoxUiState)
}

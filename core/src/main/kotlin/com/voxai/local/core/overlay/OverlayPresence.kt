package com.voxai.local.core.overlay

/**
 * Whether the pill may be on screen.
 *
 * Close and Hide mark the overlay dismissed. Attach retries, display
 * callbacks, and accessibility reconnects must not bring it back. Only an
 * explicit Show, Start Listening, or Quick Settings start clears that mark.
 */
class OverlayPresence {
    var dismissed: Boolean = false
        private set

    var attached: Boolean = false
        private set

    /** True when a host may add the windows. */
    fun mayAttach(): Boolean = !dismissed

    /** User asked to see the pill again. */
    fun requestShow() {
        dismissed = false
    }

    /**
     * User closed or hid the pill.
     * The windows must come down and stay down until [requestShow].
     */
    fun requestHide() {
        dismissed = true
        attached = false
    }

    /** Windows are on screen. Ignored while dismissed so a late attach cannot stick. */
    fun markAttached() {
        if (!dismissed) attached = true
    }

    /** Windows were removed. Does not clear a dismiss. */
    fun markDetached() {
        attached = false
    }
}

/** What a tap on the pill asks the runtime to do. */
enum class PillAction {
    START,
    STOP,
    CLOSE,
}

/** Result of [PillAction]. Close always stops capture and dismisses the overlay. */
data class PillCommand(
    val startListening: Boolean,
    val stopListening: Boolean,
    val dismissOverlay: Boolean,
)

/** Maps pill buttons onto start, stop, and dismiss. */
object PillActions {
    fun command(action: PillAction): PillCommand = when (action) {
        PillAction.START -> PillCommand(startListening = true, stopListening = false, dismissOverlay = false)
        PillAction.STOP -> PillCommand(startListening = false, stopListening = true, dismissOverlay = false)
        PillAction.CLOSE -> PillCommand(startListening = false, stopListening = true, dismissOverlay = true)
    }
}

package com.voxai.local.overlay

import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import com.voxai.local.core.overlay.OverlaySyncAction
import com.voxai.local.core.overlay.OverlayWindowKind
import com.voxai.local.ui.VoxUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Draw-over pill used when the accessibility window is not available.
 *
 * The window context is created for the display that is on, so a fold does
 * not leave the pill on the cover screen.
 */
class DrawOverlayPresenter(
    context: Context,
    private val scope: CoroutineScope,
    private val states: StateFlow<VoxUiState>,
    private val onStart: () -> Unit,
    private val onStop: () -> Unit,
    private val onClose: () -> Unit,
) {
    private val app = context.applicationContext
    private var controller: OverlayController? = null
    private var collecting = false

    /** Add the pill when draw-over is allowed. Returns false when it is not, or the add fails. */
    fun ensureShown(): Boolean {
        if (!Settings.canDrawOverlays(app)) return false
        val displayManager = app.getSystemService(DisplayManager::class.java)
        val display = displayManager?.displays?.firstOrNull { it.state == Display.STATE_ON }
            ?: displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return false
        val windowContext = app.createDisplayContext(display).createWindowContext(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            null,
        )
        val existing = controller
        if (existing == null || !existing.isAttached()) {
            existing?.release()
            val created = OverlayController(windowContext, OverlayWindowKind.APPLICATION)
            created.onStart = onStart
            created.onStop = onStop
            created.onClose = onClose
            controller = created
            if (!created.attachNow()) {
                created.release()
                controller = null
                return false
            }
            if (!collecting) {
                collecting = true
                scope.launch {
                    states.collect { snapshot -> controller?.render(snapshot) }
                }
            }
        }
        controller?.render(states.value)
        return true
    }

    fun onScreenChanged() {
        val current = controller ?: return
        if (!current.isAttached()) return
        if (current.syncToDisplay() == OverlaySyncAction.REBIND) {
            hide()
            ensureShown()
        }
    }

    fun hide() {
        controller?.release()
        controller = null
    }

    fun render(state: VoxUiState) {
        controller?.render(state)
    }
}

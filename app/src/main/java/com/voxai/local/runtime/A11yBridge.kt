package com.voxai.local.runtime

import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.UiNode

/** Screenshot outcome. [Secure] is a hard block and must not be sent to the model. */
sealed class CaptureResult {
    data class Image(val png: ByteArray) : CaptureResult()
    data object Secure : CaptureResult()
    data object Unavailable : CaptureResult()
}

/**
 * What [com.voxai.local.runtime.VoxRuntime] needs from the accessibility service.
 *
 * The service is the only implementation. [VoxRuntime.bridge] is null when the
 * service is not connected, and fast-path global actions then tell the user to turn it on.
 */
interface A11yBridge {
    /** `performGlobalAction`. [action] is an `AccessibilityService.GLOBAL_ACTION_*` value. */
    fun global(action: Int): Boolean
    /** Active window as [UiNode]s. Password text is already blanked. */
    fun tree(): List<UiNode>
    /** Click [node], or tap its center when the live node refuses `ACTION_CLICK`. */
    fun click(node: UiNode): Boolean
    /** Dispatch a short tap and draw the ripple. The gesture is marked synthetic so it does not self-cancel. */
    fun tap(x: Int, y: Int): Boolean
    /** Focus [node] and set its text. Password nodes return false and are not written. */
    fun setText(node: UiNode, text: String): Boolean
    /** Scroll the tree, or swipe if no scrollable node accepts the action. */
    fun scroll(direction: ScrollDirection): Boolean
    /** Draw the "where is" marker. Does not click. */
    fun annotate(bounds: RectI)
    /** Full-screen red flash. User stop does not call this. */
    fun flash()
    /** Package of the active window, or empty when there is no root. */
    fun currentPackage(): String
    /** True when a screenshot fails because the window is `FLAG_SECURE`. Cached per package until the window changes. */
    fun probeSecure(): Boolean
    /** PNG screenshot, a secure-window block, or unavailable. Waits at most 900 ms. */
    fun capture(): CaptureResult
    /** Display width and height in pixels, for mapping normalized coordinates. */
    fun screenSize(): Pair<Int, Int>
}

/** Foreground session that [com.voxai.local.runtime.VoxRuntime] can stop. */
interface SessionHost {
    /** Leave the foreground and stop the service. */
    fun shutdown()
}

package com.voxai.local.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.voxai.local.VoxApp
import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.overlay.OverlayWindowKind
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.UiNode
import com.voxai.local.overlay.OverlayController
import com.voxai.local.overlay.OverlayHost
import com.voxai.local.runtime.A11yBridge
import com.voxai.local.runtime.CaptureResult
import com.voxai.local.util.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Accessibility bridge, pill host, and screenshot source.
 *
 * Connects itself as [com.voxai.local.runtime.VoxRuntime.bridge] and clears that
 * pointer on unbind. Tree walks stop at 400 nodes or depth 30. Password text is
 * not copied. Screenshots that fail with the secure-window error are a hard block.
 * A night-mode change recolors the pill. The pill recenters only when the screen size changes.
 */
class VoxAccessibilityService : AccessibilityService(), A11yBridge, OverlayHost {
    private val runtime by lazy { (application as VoxApp).runtime }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val probeExecutor = Executors.newSingleThreadExecutor()
    private val secureByPackage = HashMap<String, Boolean>()
    private var overlays: OverlayController? = null
    private var tornDown = false
    private var lastWidthDp = -1
    private var lastHeightDp = -1
    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayAttempts = 0
    private var retryPosted = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        tornDown = false
        val overlay = OverlayController(this, OverlayWindowKind.ACCESSIBILITY)
        overlay.onStart = { runtime.startListening() }
        overlay.onStop = { runtime.stopListening() }
        overlay.onClose = { runtime.closeOverlay() }
        overlays = overlay
        lastWidthDp = resources.configuration.screenWidthDp
        lastHeightDp = resources.configuration.screenHeightDp
        runtime.bridge = this
        runtime.overlayHost = this
        runtime.onAccessibilityChanged(true)
        mainHandler.post {
            if (runtime.overlayMayAttach()) ensureOverlay()
        }
        scope.launch {
            runtime.state.collect { snapshot -> overlays?.render(snapshot) }
        }
        registerComponentCallbacks(callbacks)
        SafeLog.code("a11y.connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            synchronized(secureByPackage) { secureByPackage.clear() }
        }
        if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) {
            runtime.onUserTouch()
        }
    }

    override fun onInterrupt() {
        runtime.onUserTouch()
        SafeLog.code("a11y.interrupt")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    override fun global(action: Int): Boolean = performGlobalAction(action)

    override fun tree(): List<UiNode> {
        val root = rootInActiveWindow ?: return emptyList()
        return try {
            listOf(snapshot(root, depth = 0, budget = intArrayOf(MAX_NODES)))
        } finally {
            root.recycle()
        }
    }

    override fun click(node: UiNode): Boolean {
        runtime.noteSyntheticGesture()
        val root = rootInActiveWindow
        if (root != null) {
            val live = try {
                findMatching(root, node, clickable = true)
            } finally {
                root.recycle()
            }
            if (live != null) {
                try {
                    if (live.isPassword) return false
                    if (live.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        overlays?.showTap(node.bounds.centerX, node.bounds.centerY)
                        return true
                    }
                } finally {
                    live.recycle()
                }
            }
        }
        return tap(node.bounds.centerX, node.bounds.centerY)
    }

    override fun tap(x: Int, y: Int): Boolean {
        runtime.noteSyntheticGesture()
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        overlays?.showTap(x, y)
        return dispatchGesture(gesture, null, null)
    }

    override fun setText(node: UiNode, text: String): Boolean {
        runtime.noteSyntheticGesture()
        val root = rootInActiveWindow ?: return false
        val live = try {
            findMatching(root, node, clickable = false)
        } finally {
            root.recycle()
        } ?: return false
        return try {
            if (live.isPassword) return false
            live.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } finally {
            live.recycle()
        }
    }

    override fun scroll(direction: ScrollDirection): Boolean {
        runtime.noteSyntheticGesture()
        val action = if (direction == ScrollDirection.DOWN || direction == ScrollDirection.RIGHT) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val root = rootInActiveWindow
        val acted = if (root != null) {
            try {
                scrollNode(root, action)
            } finally {
                root.recycle()
            }
        } else {
            false
        }
        if (acted) return true
        return gestureScroll(direction)
    }

    override fun annotate(bounds: RectI) {
        overlays?.annotate(bounds)
    }

    override fun flash() {
        overlays?.flash()
    }

    override fun currentPackage(): String {
        val root = rootInActiveWindow ?: return ""
        return try {
            root.packageName?.toString().orEmpty()
        } finally {
            root.recycle()
        }
    }

    override fun probeSecure(): Boolean {
        val pkg = currentPackage()
        if (pkg.isEmpty()) return false
        synchronized(secureByPackage) { secureByPackage[pkg] }?.let { return it }
        val code = screenshotCode(readPixels = false).code
        val secure = code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
        if (code == 0 || secure) {
            synchronized(secureByPackage) { secureByPackage[pkg] = secure }
        }
        return secure
    }

    override fun capture(): CaptureResult {
        val shot = screenshotCode(readPixels = true)
        return when {
            shot.code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> CaptureResult.Secure
            shot.png != null -> CaptureResult.Image(shot.png)
            else -> CaptureResult.Unavailable
        }
    }

    override fun ensureOverlay() {
        val overlay = overlays ?: return
        if (!runtime.overlayMayAttach()) {
            hideOverlay()
            return
        }
        if (overlay.attachNow()) {
            overlayAttempts = 0
            retryPosted = false
            mainHandler.removeCallbacks(retryAttach)
            runtime.onOverlayShown(accessibility = true, detail = "accessibility-overlay")
            overlay.render(runtime.state.value)
            return
        }
        if (overlayAttempts >= 4) {
            runtime.onAccessibilityOverlayFailed(overlay.failureCode.ifBlank { "attach-rejected" })
            return
        }
        if (retryPosted) return
        retryPosted = true
        overlayAttempts += 1
        mainHandler.postDelayed(retryAttach, 200L * overlayAttempts)
    }

    override fun refreshOverlay() {
        if (!runtime.overlayMayAttach()) {
            hideOverlay()
            return
        }
        overlays?.syncToDisplay()
    }

    override fun hideOverlay() {
        overlayAttempts = 0
        retryPosted = false
        mainHandler.removeCallbacks(retryAttach)
        overlays?.detach()
        runtime.onOverlayHidden()
    }

    override fun renderOverlay(state: com.voxai.local.ui.VoxUiState) {
        overlays?.render(state)
    }

    private val retryAttach = Runnable {
        retryPosted = false
        if (!tornDown && runtime.overlayMayAttach()) ensureOverlay()
    }

    override fun screenSize(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun teardown() {
        if (tornDown) return
        tornDown = true
        if (runtime.bridge === this) {
            runtime.bridge = null
            runtime.onAccessibilityChanged(false)
        }
        if (runtime.overlayHost === this) runtime.overlayHost = null
        runCatching { unregisterComponentCallbacks(callbacks) }
        mainHandler.removeCallbacksAndMessages(null)
        overlays?.release()
        overlays = null
        scope.cancel()
        probeExecutor.shutdownNow()
        SafeLog.code("a11y.stopped")
    }

    private val callbacks = object : android.content.ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
            val sizeChanged = newConfig.screenWidthDp != lastWidthDp || newConfig.screenHeightDp != lastHeightDp
            lastWidthDp = newConfig.screenWidthDp
            lastHeightDp = newConfig.screenHeightDp
            if (sizeChanged && runtime.overlayMayAttach()) overlays?.syncToDisplay()
            overlays?.applyTheme(newConfig)
        }

        override fun onLowMemory() {
            runtime.onLowMemory()
        }
    }

    private fun snapshot(node: AccessibilityNodeInfo, depth: Int, budget: IntArray): UiNode {
        if (depth > 30 || budget[0] <= 0) return UiNode()
        budget[0]--
        val children = ArrayList<UiNode>(node.childCount)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                children += snapshot(child, depth + 1, budget)
            } finally {
                child.recycle()
            }
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val password = node.isPassword
        return UiNode(
            text = if (password) "" else node.text?.toString().orEmpty(),
            contentDescription = if (password) "" else node.contentDescription?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            password = password,
            enabled = node.isEnabled,
            focused = node.isFocused,
            bounds = RectI(bounds.left, bounds.top, bounds.right, bounds.bottom),
            children = children,
        )
    }

    private fun findMatching(node: AccessibilityNodeInfo, target: UiNode, clickable: Boolean): AccessibilityNodeInfo? {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val same = bounds.left == target.bounds.left &&
            bounds.top == target.bounds.top &&
            bounds.right == target.bounds.right &&
            bounds.bottom == target.bounds.bottom
        val kind = if (clickable) node.isClickable else node.isEditable
        if (same && kind) return AccessibilityNodeInfo.obtain(node)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                val found = findMatching(child, target, clickable)
                if (found != null) return found
            } finally {
                child.recycle()
            }
        }
        return null
    }

    private fun scrollNode(node: AccessibilityNodeInfo, action: Int): Boolean {
        if (node.isScrollable && node.performAction(action)) return true
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                if (scrollNode(child, action)) return true
            } finally {
                child.recycle()
            }
        }
        return false
    }

    private fun gestureScroll(direction: ScrollDirection): Boolean {
        val (width, height) = screenSize()
        if (width <= 0 || height <= 0) return false
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        when (direction) {
            ScrollDirection.DOWN -> {
                startX = width * 0.5f
                startY = height * 0.72f
                endX = width * 0.5f
                endY = height * 0.32f
            }
            ScrollDirection.UP -> {
                startX = width * 0.5f
                startY = height * 0.32f
                endX = width * 0.5f
                endY = height * 0.72f
            }
            ScrollDirection.LEFT -> {
                startX = width * 0.78f
                startY = height * 0.5f
                endX = width * 0.22f
                endY = height * 0.5f
            }
            ScrollDirection.RIGHT -> {
                startX = width * 0.22f
                startY = height * 0.5f
                endX = width * 0.78f
                endY = height * 0.5f
            }
        }
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun screenshotCode(readPixels: Boolean): Shot {
        val latch = CountDownLatch(1)
        val code = AtomicInteger(-1)
        var png: ByteArray? = null
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                probeExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            if (readPixels) png = encode(screenshot)
                            code.set(0)
                        } catch (_: Exception) {
                            code.set(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                        } finally {
                            runCatching { screenshot.hardwareBuffer.close() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        code.set(errorCode)
                        latch.countDown()
                    }
                },
            )
        } catch (_: Exception) {
            return Shot(-1, null)
        }
        if (!latch.await(900, TimeUnit.MILLISECONDS)) return Shot(-1, null)
        return Shot(code.get(), png)
    }

    private fun encode(screenshot: ScreenshotResult): ByteArray? {
        val hardware = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace) ?: return null
        val copy = hardware.copy(Bitmap.Config.ARGB_8888, false)
        hardware.recycle()
        if (copy == null) return null
        val stream = ByteArrayOutputStream()
        copy.compress(Bitmap.CompressFormat.PNG, 90, stream)
        copy.recycle()
        return stream.toByteArray()
    }

    private data class Shot(val code: Int, val png: ByteArray?)

    companion object {
        private const val MAX_NODES = 400
    }
}

package com.voxai.local.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import com.voxai.local.VoxApp
import com.voxai.local.core.command.ScrollDirection
import com.voxai.local.core.overlay.OverlayWindowKind
import com.voxai.local.core.safety.ActionGuards
import com.voxai.local.core.safety.GuardBlock
import com.voxai.local.core.safety.ScreenFingerprint
import com.voxai.local.core.safety.TypingCommit
import com.voxai.local.core.safety.TypePath
import com.voxai.local.core.settle.ScreenSettleDetector
import com.voxai.local.core.settle.UiChangeKind
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.TreeWalk
import com.voxai.local.core.tree.UiNode
import com.voxai.local.core.tree.WalkNode
import com.voxai.local.core.tree.WindowKind
import com.voxai.local.core.tree.WindowLayer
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Accessibility bridge, pill host, and screenshot source.
 *
 * Connects itself as [com.voxai.local.runtime.VoxRuntime.bridge] and clears that
 * pointer on unbind. Tree walks visit windows topmost-first, stop at depth 24
 * or 400 nodes, and skip occluded, tiny, invisible, password, and sensitive
 * content. Screenshots prefer `takeScreenshotOfWindow` on API 34+.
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
    private val settle = ScreenSettleDetector()
    private val generation = AtomicLong(0)
    private var identitySeq = 1
    private var restoreTouchabilityWatchdog = Runnable { }
    private val gestureTouchRestoreMs = 600L

    override fun onCreateInputMethod(): InputMethod = InputMethod(this)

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
        val now = SystemClock.elapsedRealtime()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                settle.onEvent(UiChangeKind.WINDOW_STATE, now)
                generation.incrementAndGet()
                synchronized(secureByPackage) { secureByPackage.clear() }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                settle.onEvent(UiChangeKind.WINDOW_CONTENT, now)
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> runtime.onUserTouch()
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
        identitySeq = 1
        val screen = screenRect()
        val layers = windowLayers()
        if (layers.isNotEmpty()) return TreeWalk.assemble(layers, screen)
        val root = rootInActiveWindow ?: return emptyList()
        return try {
            val walk = toWalk(root, depth = 0, budget = intArrayOf(TreeWalk.MAX_NODES), visited = HashSet())
            if (walk == null) emptyList()
            else TreeWalk.assemble(
                listOf(
                    WindowLayer(
                        id = root.windowId,
                        layer = 1,
                        kind = WindowKind.APPLICATION,
                        bounds = screen,
                        opaque = true,
                        packageName = root.packageName?.toString().orEmpty(),
                        root = walk,
                    ),
                ),
                screen,
            )
        } finally {
            root.recycle()
        }
    }

    override fun click(node: UiNode): Boolean {
        if (refuseNode(node)) return false
        runtime.noteSyntheticGesture()
        val live = findLive(node, clickable = true)
        if (live != null) {
            try {
                if (liveIsPrivate(live)) return false
                if (live.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    overlays?.showTap(node.bounds.centerX, node.bounds.centerY)
                    return true
                }
            } finally {
                live.recycle()
            }
        }
        return tap(node.bounds.centerX, node.bounds.centerY)
    }

    override fun tap(x: Int, y: Int): Boolean {
        if (ActionGuards.blockWindow(currentPackage(), keyguardLocked()) != GuardBlock.NONE) return false
        runtime.noteSyntheticGesture()
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        overlays?.showTap(x, y)
        return dispatchPassthrough(gesture)
    }

    override fun setText(node: UiNode, text: String): Boolean {
        if (refuseNode(node)) return false
        if (ActionGuards.blocksTypedSubmit(text, imeAction(), node, currentPackage(), keyguardLocked())) {
            return false
        }
        runtime.noteSyntheticGesture()
        val live = findLive(node, clickable = false) ?: return false
        return try {
            if (liveIsPrivate(live)) return false
            live.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            val setOk = live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            val setReadback = setOk && readback(live, text)
            val imeAvailable = inputConnection() != null
            when (TypingCommit.choose(setOk, setReadback, imeAvailable)) {
                TypePath.SET_TEXT -> true
                TypePath.INPUT_CONNECTION -> commitWithInputConnection(text)
                TypePath.FAILED -> false
            }
        } finally {
            live.recycle()
        }
    }

    override fun scroll(direction: ScrollDirection): Boolean {
        if (ActionGuards.blockWindow(currentPackage(), keyguardLocked()) != GuardBlock.NONE) return false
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

    override fun fingerprint(): String = ScreenFingerprint.of(currentPackage(), generation.get(), tree())

    override fun windowGeneration(): Long = generation.get()

    override fun keyguardLocked(): Boolean {
        val manager = getSystemService(KeyguardManager::class.java) ?: return false
        return manager.isKeyguardLocked
    }

    override fun awaitSettle() {
        val started = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val remaining = settle.remainingMs(now, started)
            if (remaining <= 0L) return
            try {
                Thread.sleep(remaining.coerceAtMost(50L))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    override fun imeAction(): Int {
        if (Build.VERSION.SDK_INT < 33) return 0
        val info = inputMethodOrNull()?.currentInputEditorInfo ?: return 0
        return info.imeOptions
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

    private fun refuseNode(node: UiNode): Boolean {
        return ActionGuards.blockNode(node, currentPackage(), keyguardLocked()) != GuardBlock.NONE
    }

    private fun liveIsPrivate(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        if (ActionGuards.isPrivateInputType(node.inputType)) return true
        if (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive) return true
        return false
    }

    private fun windowLayers(): List<WindowLayer> {
        val listed = windows ?: return emptyList()
        val screen = screenRect()
        return listed.mapNotNull { window ->
            try {
                layerOf(window, screen)
            } finally {
                window.recycle()
            }
        }
    }

    private fun layerOf(window: AccessibilityWindowInfo, screen: RectI): WindowLayer? {
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        val rect = RectI(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val kind = when (window.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.APPLICATION
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.INPUT_METHOD
            AccessibilityWindowInfo.TYPE_SYSTEM -> WindowKind.SYSTEM
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> WindowKind.ACCESSIBILITY_OVERLAY
            else -> WindowKind.OTHER
        }
        val root = window.root
        val walk = if (root != null) {
            try {
                toWalk(root, 0, intArrayOf(TreeWalk.MAX_NODES), HashSet())
            } finally {
                root.recycle()
            }
        } else {
            null
        }
        val pkg = rootPackage(window)
        val opaque = kind != WindowKind.ACCESSIBILITY_OVERLAY && rect.area > 0
        return WindowLayer(window.id, window.layer, kind, if (rect.area > 0) rect else screen, opaque, pkg, walk)
    }

    private fun rootPackage(window: AccessibilityWindowInfo): String {
        val root = window.root ?: return ""
        return try {
            root.packageName?.toString().orEmpty()
        } finally {
            root.recycle()
        }
    }

    private fun toWalk(
        node: AccessibilityNodeInfo,
        depth: Int,
        budget: IntArray,
        visited: MutableSet<Int>,
    ): WalkNode? {
        if (depth > TreeWalk.MAX_DEPTH || budget[0] <= 0) return null
        val identity = identitySeq++
        val cycleKey = System.identityHashCode(node)
        if (!visited.add(cycleKey)) return null
        budget[0]--
        val children = ArrayList<WalkNode>()
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                val walked = toWalk(child, depth + 1, budget, visited)
                if (walked != null) children += walked
            } finally {
                child.recycle()
            }
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val password = node.isPassword || ActionGuards.isPrivateInputType(node.inputType)
        val sensitive = Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive
        return WalkNode(
            identity = identity,
            text = node.text?.toString().orEmpty(),
            contentDescription = node.contentDescription?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            hintText = node.hintText?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            password = password,
            sensitive = sensitive,
            enabled = node.isEnabled,
            focused = node.isFocused,
            visible = node.isVisibleToUser,
            inputType = node.inputType,
            bounds = RectI(bounds.left, bounds.top, bounds.right, bounds.bottom),
            children = children,
        )
    }

    private fun findLive(target: UiNode, clickable: Boolean): AccessibilityNodeInfo? {
        val listed = windows
        if (!listed.isNullOrEmpty()) {
            try {
                for (window in listed.sortedByDescending { it.layer }) {
                    val root = window.root ?: continue
                    try {
                        val found = findMatching(root, target, clickable)
                        if (found != null) return found
                    } finally {
                        root.recycle()
                    }
                }
            } finally {
                listed.forEach { window -> runCatching { window.recycle() } }
            }
        }
        val root = rootInActiveWindow ?: return null
        return try {
            findMatching(root, target, clickable)
        } finally {
            root.recycle()
        }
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
        return dispatchPassthrough(gesture)
    }

    private fun dispatchPassthrough(gesture: GestureDescription): Boolean {
        overlays?.setPillTouchable(false)
        val restored = AtomicBoolean(false)
        fun restoreTouchability() {
            if (restored.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(restoreTouchabilityWatchdog)
                overlays?.setPillTouchable(true)
            }
        }
        restoreTouchabilityWatchdog = Runnable { restoreTouchability() }
        return try {
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        restoreTouchability()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        restoreTouchability()
                    }
                },
                mainHandler,
            )
            if (!accepted) {
                restoreTouchability()
            } else {
                mainHandler.postDelayed(restoreTouchabilityWatchdog, gestureTouchRestoreMs)
            }
            accepted
        } catch (_: Exception) {
            restoreTouchability()
            false
        }
    }

    private fun screenshotCode(readPixels: Boolean): Shot {
        val windowId = activeAppWindowId()
        if (Build.VERSION.SDK_INT >= 34 && windowId != null) {
            val windowShot = takeShot(readPixels) { callback ->
                takeScreenshotOfWindow(windowId, probeExecutor, callback)
            }
            if (windowShot.code == 0 || windowShot.code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                return windowShot
            }
        }
        hideOverlayForShot()
        return try {
            takeShot(readPixels) { callback ->
                takeScreenshot(Display.DEFAULT_DISPLAY, probeExecutor, callback)
            }
        } finally {
            restoreOverlayAfterShot()
        }
    }

    private fun takeShot(readPixels: Boolean, start: (TakeScreenshotCallback) -> Unit): Shot {
        val latch = CountDownLatch(1)
        val code = AtomicInteger(-1)
        var png: ByteArray? = null
        try {
            start(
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

    private fun activeAppWindowId(): Int? {
        val listed = windows ?: return rootInActiveWindow?.windowId
        try {
            val active = listed.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?: listed.firstOrNull { it.isActive }
                ?: listed.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            return active?.id ?: rootInActiveWindow?.windowId
        } finally {
            listed.forEach { runCatching { it.recycle() } }
        }
    }

    private fun hideOverlayForShot() {
        onMain {
            overlays?.hideForCapture()
        }
    }

    private fun restoreOverlayAfterShot() {
        onMain {
            overlays?.restoreAfterCapture()
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        latch.await(300, TimeUnit.MILLISECONDS)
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

    private fun readback(live: AccessibilityNodeInfo, expected: String): Boolean {
        live.refresh()
        val actual = live.text?.toString().orEmpty()
        return ActionGuards.readbackMatches(expected, actual)
    }

    private fun inputMethodOrNull(): InputMethod? {
        if (Build.VERSION.SDK_INT < 33) return null
        return try {
            getInputMethod()
        } catch (_: Exception) {
            null
        }
    }

    private fun inputConnection(): InputMethod.AccessibilityInputConnection? {
        val method = inputMethodOrNull() ?: return null
        if (!method.currentInputStarted) return null
        return method.currentInputConnection
    }

    private fun commitWithInputConnection(text: String): Boolean {
        val connection = inputConnection() ?: return false
        val editor = inputMethodOrNull()?.currentInputEditorInfo
        if (editor != null && (editor.inputType and EditorInfo.TYPE_MASK_VARIATION) != 0) {
            if (ActionGuards.isPrivateInputType(editor.inputType)) return false
        }
        if (ActionGuards.isPrivateInputType(editor?.inputType ?: 0)) return false
        return try {
            connection.commitText(text, 1, null)
            val surrounding = connection.getSurroundingText(text.length + 8, 8, 0)
            val actual = surrounding?.text?.toString().orEmpty()
            ActionGuards.readbackMatches(text, actual)
        } catch (_: Exception) {
            false
        }
    }

    private fun screenRect(): RectI {
        val (width, height) = screenSize()
        return RectI(0, 0, width.coerceAtLeast(0), height.coerceAtLeast(0))
    }

    private data class Shot(val code: Int, val png: ByteArray?)
}

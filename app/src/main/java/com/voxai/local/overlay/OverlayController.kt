package com.voxai.local.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.RippleDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.voxai.local.R
import com.voxai.local.core.overlay.OverlayDisplay
import com.voxai.local.core.overlay.MicLevel
import com.voxai.local.core.overlay.OverlayDisplaySync
import com.voxai.local.core.overlay.OverlayExpandMachine
import com.voxai.local.core.overlay.OverlayFlag
import com.voxai.local.core.overlay.OverlayPlacement
import com.voxai.local.core.overlay.OverlaySyncAction
import com.voxai.local.core.overlay.OverlayWindowKind
import com.voxai.local.core.overlay.OverlayTouch
import com.voxai.local.core.overlay.OverlayPillChrome
import com.voxai.local.core.overlay.OverlayWindows
import com.voxai.local.core.overlay.PillListenButton
import com.voxai.local.core.overlay.PillListenStyle
import com.voxai.local.core.theme.FeedbackMarks
import com.voxai.local.core.theme.VoxPalette
import com.voxai.local.core.theme.VoxPalettes
import com.voxai.local.core.theme.isSystemDark
import com.voxai.local.core.tree.RectI
import com.voxai.local.data.ThemeStore
import com.voxai.local.ui.VoxUiState
import com.voxai.local.util.SafeLog
import kotlin.math.abs
import kotlin.math.sin

/**
 * Pill and click-through feedback drawn in a system window.
 *
 * [kind] is an accessibility overlay when the service is the host, and a
 * draw-over window otherwise. The view root is a resumed lifecycle owner so
 * a Compose view in this window can draw. The pill is touchable and starts
 * centered under the status bar. Dragging the transcript past touch slop
 * pins it. The feedback window is not touchable.
 */
class OverlayController(
    private val context: Context,
    private val kind: OverlayWindowKind,
) {
    private var windowManager = context.getSystemService(WindowManager::class.java)
    private val pill = PillView(context)
    private val feedback = FeedbackView(context)
    private var scope = OverlayWindowScope()
    private val pillParams = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true)
    private val feedbackParams = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, touchable = false)
    private var attached = false
    private var listenersReady = false
    private var autoCenter = true
    private var compactAnchorX: Int? = null
    private var compactAnchorY: Int? = null
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var downRawX = 0f
    private var downRawY = 0f
    private var appliedDark: Boolean? = null
    private var lastState: VoxUiState? = null
    private var display = fallbackDisplay()
    private var lastDisplayId = Display.DEFAULT_DISPLAY
    private var displayListenerRegistered = false
    private var layoutListenerRegistered = false
    private var rebinding = false
    private var lastPillX = Int.MIN_VALUE
    private var lastPillY = Int.MIN_VALUE
    private var lastPillWidth = Int.MIN_VALUE
    private var lastPillHeight = Int.MIN_VALUE
    private var movedPastSlop = false
    private val expand = OverlayExpandMachine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val themeStore = ThemeStore(context)
    private var stopThemeListen: (() -> Unit)? = null
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) {
            if (attached) syncToDisplay()
        }
        override fun onDisplayChanged(displayId: Int) {
            if (attached && displayId == Display.DEFAULT_DISPLAY) syncToDisplay()
        }
    }
    /** Invoked by the pill Start button while idle. The service wires this to the runtime. */
    var onStart: (() -> Unit)? = null
    /** Invoked by the pill Stop button while listening. The service wires this to the runtime. */
    var onStop: (() -> Unit)? = null
    /** Invoked by the pill Close button. Stops listening and dismisses the overlay. */
    var onClose: (() -> Unit)? = null
    /** Last attach failure code, empty when the windows are up. */
    var failureCode: String = ""
        private set

    init {
        stopThemeListen = themeStore.listen { applyTheme() }
    }

    fun isAttached(): Boolean = attached

    /**
     * Add the feedback window, then the pill.
     * Returns false when the window token is not ready or the add is rejected.
     * Safe to call again after a failure. A second successful call is a no-op.
     */
    fun attachNow(): Boolean {
        if (attached) return true
        if (!listenersReady) {
            pill.onStart = { onStart?.invoke() }
            pill.onStop = { onStop?.invoke() }
            pill.onClose = { onClose?.invoke() }
            pill.onExpandChanged = { onExpandChanged() }
            pill.dragHandle.setOnTouchListener { _, event -> drag(event) }
            pill.waveformTouch.setOnTouchListener { _, event -> waveformGesture(event) }
            listenersReady = true
        }
        expand.onShow()
        pill.resetExpand()
        if (scope.isDestroyed()) scope = OverlayWindowScope()
        scope.attach(pill)
        scope.attach(feedback)
        pill.visibility = View.VISIBLE
        pill.alpha = 1f
        feedback.visibility = View.VISIBLE
        feedback.alpha = 1f
        applyTheme()
        refreshDisplay()
        val layout = OverlayPlacement.center(display, pill.width, pill.height, collapsed = !pill.expanded)
        pillParams.x = layout.x
        pillParams.y = layout.y
        pillParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        pillParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        rememberLayout()
        return try {
            windowManager.addView(feedback, feedbackParams)
            try {
                windowManager.addView(pill, pillParams)
            } catch (error: RuntimeException) {
                runCatching { windowManager.removeViewImmediate(feedback) }
                throw error
            }
            attached = true
            failureCode = ""
            pill.isClickable = true
            pill.isFocusable = false
            feedback.isClickable = false
            feedback.isFocusable = false
            feedback.isEnabled = false
            registerDisplayListener()
            registerLayoutListener()
            pill.post { centerIfNeeded() }
            lastState?.let { render(it) }
            true
        } catch (error: RuntimeException) {
            attached = false
            failureCode = if (error.javaClass.simpleName.contains("BadToken")) "bad-token" else "attach-rejected"
            SafeLog.code("overlay.attach.fail")
            false
        }
    }

    /** Remove both windows. The theme listener stays until [release]. */
    fun detach() {
        unregisterDisplayListener()
        unregisterLayoutListener()
        if (attached) {
            runCatching { windowManager.removeView(pill) }
            runCatching { windowManager.removeView(feedback) }
            attached = false
        }
        expand.onDismiss()
        pill.resetExpand()
        scope.destroy()
        lastPillX = Int.MIN_VALUE
        lastPillY = Int.MIN_VALUE
        lastPillWidth = Int.MIN_VALUE
        lastPillHeight = Int.MIN_VALUE
    }

    /** Stop the theme listener as well. Used when the host service is going away. */
    fun release() {
        stopThemeListen?.invoke()
        stopThemeListen = null
        detach()
    }

    /** Push listening, transcript, confirm, and answer state into the pill. */
    fun render(state: VoxUiState) {
        lastState = state
        if (!attached) return
        val apply = Runnable {
            if (!attached) return@Runnable
            try {
                val dark = themeStore.current().resolveDark(isSystemDark(context.resources.configuration.uiMode))
                if (appliedDark != dark) applyTheme()
                pill.render(state)
                if (state.flashToken != feedback.flashToken) {
                    feedback.flash(state.flashToken)
                }
            } catch (_: RuntimeException) {
                SafeLog.code("overlay.render.fail")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
    }

    /** Recolor the pill for the saved theme and this configuration. Does not move it. */
    fun applyTheme(config: Configuration = context.resources.configuration) {
        val dark = themeStore.current().resolveDark(isSystemDark(config.uiMode))
        appliedDark = dark
        pill.applyPalette(if (dark) VoxPalettes.dark else VoxPalettes.light)
        lastState?.let { pill.render(it) }
    }

    /** Blue fill and white ring at a tap, with a dark halo, fading over about half a second. */
    fun showTap(x: Int, y: Int) {
        if (attached) feedback.showTap(x, y)
    }

    /** Red circle and yellow arrow around [bounds] for about four seconds. Does not click. */
    fun annotate(bounds: RectI) {
        if (attached) feedback.annotate(bounds)
    }

    /** Full-screen red flash plus a brief red pill background. */
    fun flash() {
        if (!attached) return
        feedback.flash(feedback.flashToken + 1)
        pill.flash()
    }

    /** Hide the pill and ripples for a full-display screenshot fallback. */
    fun hideForCapture() {
        if (!attached) return
        pill.visibility = View.INVISIBLE
        feedback.visibility = View.INVISIBLE
    }

    /** Restore the pill and ripples after a full-display screenshot fallback. */
    fun restoreAfterCapture() {
        if (!attached) return
        pill.visibility = View.VISIBLE
        feedback.visibility = View.VISIBLE
        pill.alpha = 1f
        feedback.alpha = 1f
    }

    /**
     * Temporarily make the pill click-through so a synthetic gesture is not
     * swallowed. Restore touchability after the gesture.
     */
    fun setPillTouchable(touchable: Boolean) {
        if (!attached) return
        val apply = Runnable {
            if (!attached) return@Runnable
            pillParams.flags = if (touchable) {
                pillParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                pillParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            runCatching { windowManager.updateViewLayout(pill, pillParams) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
    }

    /**
     * Display or configuration callback.
     *
     * Noisy refresh-rate and brightness events are ignored. Inset changes move
     * the existing windows. A cover-to-inner size change rebinds once.
     */
    fun syncToDisplay(): OverlaySyncAction {
        if (rebinding) return OverlaySyncAction.IGNORE
        val previous = display
        val previousId = lastDisplayId
        refreshDisplay()
        val action = OverlayDisplaySync.decide(previous, display, previousId, lastDisplayId)
        when (action) {
            OverlaySyncAction.IGNORE -> Unit
            OverlaySyncAction.REPOSITION -> {
                if (attached) {
                    autoCenter = true
                    centerIfNeeded()
                }
            }
            OverlaySyncAction.REBIND -> onScreenChanged()
        }
        return action
    }

    /** Drop the windows and add them again on the display that is on now. */
    fun onScreenChanged() {
        if (rebinding) return
        rebinding = true
        try {
            autoCenter = true
            feedback.clear()
            if (!attached) return
            unregisterLayoutListener()
            unregisterDisplayListener()
            runCatching { windowManager.removeView(pill) }
            runCatching { windowManager.removeView(feedback) }
            attached = false
            windowManager = context.getSystemService(WindowManager::class.java)
            attachNow()
        } finally {
            rebinding = false
        }
    }

    private val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        val widthChanged = (right - left) != (oldRight - oldLeft)
        val heightChanged = (bottom - top) != (oldBottom - oldTop)
        if (autoCenter || widthChanged || heightChanged) centerIfNeeded()
    }

    private fun centerIfNeeded() {
        if (!attached || !autoCenter) return
        refreshDisplay()
        val measuredWidth = pill.width
        val measuredHeight = pill.height
        val layout = OverlayPlacement.center(display, measuredWidth, measuredHeight, collapsed = !pill.expanded)
        val unmeasured = measuredWidth <= 0 || measuredHeight <= 0
        val nextWidth = if (unmeasured) layout.widthPx else WindowManager.LayoutParams.WRAP_CONTENT
        val nextHeight = if (unmeasured) layout.heightPx else WindowManager.LayoutParams.WRAP_CONTENT
        if (!OverlayDisplaySync.layoutChanged(
                lastPillX,
                lastPillY,
                lastPillWidth,
                lastPillHeight,
                layout.x,
                layout.y,
                nextWidth,
                nextHeight,
            )
        ) {
            if (!unmeasured) autoCenter = false
            return
        }
        pillParams.width = nextWidth
        pillParams.height = nextHeight
        pillParams.x = layout.x
        pillParams.y = layout.y
        val updated = runCatching { windowManager.updateViewLayout(pill, pillParams) }.isSuccess
        if (updated) rememberLayout()
        if (updated && !unmeasured) autoCenter = false
    }

    private fun rememberLayout() {
        lastPillX = pillParams.x
        lastPillY = pillParams.y
        lastPillWidth = pillParams.width
        lastPillHeight = pillParams.height
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        displays?.registerDisplayListener(displayListener, pill.handler)
        displayListenerRegistered = displays != null
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        runCatching { displays?.unregisterDisplayListener(displayListener) }
        displayListenerRegistered = false
    }

    private fun registerLayoutListener() {
        if (layoutListenerRegistered) return
        pill.addOnLayoutChangeListener(layoutListener)
        layoutListenerRegistered = true
    }

    private fun unregisterLayoutListener() {
        if (!layoutListenerRegistered) return
        pill.removeOnLayoutChangeListener(layoutListener)
        layoutListenerRegistered = false
    }

    private fun waveformGesture(event: MotionEvent): Boolean {
        val handled = drag(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && !movedPastSlop) {
            pill.toggleExpand()
        }
        return handled || event.actionMasked == MotionEvent.ACTION_UP
    }

    private fun onExpandChanged() {
        if (!attached) return
        if (pill.expanded) {
            compactAnchorX = pillParams.x
            compactAnchorY = pillParams.y
            pill.post { placeExpandedCentered() }
        } else {
            pill.post { restoreCompactAnchor() }
        }
    }

    private fun placeExpandedCentered() {
        if (!attached || !pill.expanded) return
        refreshDisplay()
        pillParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        pillParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        val layout = OverlayPlacement.expandCentered(
            display,
            pill.width.coerceAtLeast(1),
            pill.height.coerceAtLeast(1),
            pillParams.y,
        )
        pillParams.x = layout.x
        pillParams.y = layout.y
        runCatching { windowManager.updateViewLayout(pill, pillParams) }
        rememberLayout()
        if (pill.width <= 1 || pill.height <= 1) {
            pill.post { placeExpandedCentered() }
        }
    }

    private fun restoreCompactAnchor() {
        if (!attached || pill.expanded) return
        refreshDisplay()
        pillParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        pillParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        val layout = OverlayPlacement.restoreCollapsed(
            display,
            compactX = compactAnchorX ?: pillParams.x,
            compactY = compactAnchorY ?: pillParams.y,
            measuredWidth = pill.width.coerceAtLeast(1),
            measuredHeight = pill.height.coerceAtLeast(1),
        )
        pillParams.x = layout.x
        pillParams.y = layout.y
        runCatching { windowManager.updateViewLayout(pill, pillParams) }
        rememberLayout()
        if (pill.width <= 1 || pill.height <= 1) {
            pill.post { restoreCompactAnchor() }
        }
    }

    private fun drag(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragOriginX = pillParams.x
                dragOriginY = pillParams.y
                movedPastSlop = false
                expand.onPointerDown()
                pill.markPointerDown()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).toInt()
                val dy = (event.rawY - downRawY).toInt()
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (abs(dx) > slop || abs(dy) > slop) {
                    autoCenter = false
                    movedPastSlop = true
                    expand.onDragPastSlop()
                    pill.markDragPastSlop()
                }
                refreshDisplay()
                val layout = OverlayPlacement.drag(
                    display,
                    pill.width,
                    pill.height,
                    dragOriginX + dx,
                    dragOriginY + dy,
                    collapsed = !pill.expanded,
                )
                pillParams.x = layout.x
                pillParams.y = layout.y
                if (OverlayDisplaySync.layoutChanged(
                        lastPillX,
                        lastPillY,
                        lastPillWidth,
                        lastPillHeight,
                        pillParams.x,
                        pillParams.y,
                        pillParams.width,
                        pillParams.height,
                    )
                ) {
                    runCatching { windowManager.updateViewLayout(pill, pillParams) }
                    rememberLayout()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                expand.onPointerUp()
                pill.markPointerUp()
                return true
            }
        }
        return false
    }

    private fun overlayParams(width: Int, height: Int, touchable: Boolean): WindowManager.LayoutParams {
        val named = if (touchable) OverlayWindows.pillFlags() else OverlayWindows.feedbackFlags()
        return WindowManager.LayoutParams(
            width,
            height,
            windowType(),
            flagBits(named),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 1f
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            setFitInsetsIgnoringVisibility(true)
        }
    }

    private fun windowType(): Int = when (kind) {
        OverlayWindowKind.ACCESSIBILITY -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        OverlayWindowKind.APPLICATION -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }

    private fun flagBits(flags: Set<OverlayFlag>): Int {
        var bits = 0
        if (OverlayFlag.NOT_FOCUSABLE in flags) bits = bits or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (OverlayFlag.LAYOUT_IN_SCREEN in flags) bits = bits or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (OverlayFlag.HARDWARE_ACCELERATED in flags) bits = bits or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (OverlayFlag.NOT_TOUCH_MODAL in flags) bits = bits or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (OverlayFlag.NOT_TOUCHABLE in flags) bits = bits or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return bits
    }

    private fun refreshDisplay() {
        display = readDisplay(windowManager, context)
        lastDisplayId = windowManager.defaultDisplay?.displayId ?: Display.DEFAULT_DISPLAY
    }

    private fun fallbackDisplay(): OverlayDisplay {
        val metrics = context.resources.displayMetrics
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val status = if (id > 0) context.resources.getDimensionPixelSize(id) else (24 * metrics.density).toInt()
        return OverlayDisplay(
            widthPx = metrics.widthPixels.coerceAtLeast(1),
            heightPx = metrics.heightPixels.coerceAtLeast(1),
            density = metrics.density,
            statusBarPx = status,
            cutoutTopPx = status,
            cutoutLeftPx = 0,
            cutoutRightPx = 0,
            cutoutBottomPx = 0,
            navigationBarPx = (24 * metrics.density).toInt(),
        )
    }
}

private fun readDisplay(windowManager: WindowManager, context: Context): OverlayDisplay {
    return try {
        val metrics = windowManager.currentWindowMetrics
        val bounds = metrics.bounds
        val status = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
        val cutout = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        val nav = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        OverlayDisplay(
            widthPx = bounds.width().coerceAtLeast(1),
            heightPx = bounds.height().coerceAtLeast(1),
            density = context.resources.displayMetrics.density,
            statusBarPx = status.top,
            cutoutTopPx = cutout.top,
            cutoutLeftPx = cutout.left,
            cutoutRightPx = cutout.right,
            cutoutBottomPx = cutout.bottom,
            navigationBarPx = nav.bottom,
        )
    } catch (_: RuntimeException) {
        val metrics = context.resources.displayMetrics
        OverlayDisplay(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.density, 0, 0, 0, 0, 0, 0)
    }
}

private class WaveformView(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }
    var idleColor: Int = VoxPalettes.dark.waveIdle
    var activeColor: Int = VoxPalettes.dark.waveActive
    var activeAltColor: Int = VoxPalettes.dark.waveActiveAlt
    var level: Float = 0f
        set(value) {
            field = MicLevel.smooth(field, value)
            if (!animator.isStarted) invalidate()
        }
    var listening: Boolean = false
        set(value) {
            field = value
            if (value) {
                if (!animator.isStarted) animator.start()
            } else {
                animator.cancel()
                level = 0f
                invalidate()
            }
        }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val bars = 5
        val gap = width * 0.08f
        val barWidth = (width - gap * (bars + 1)) / bars
        for (index in 0 until bars) {
            val wave = sin((phase * Math.PI * 2.0) + index * 0.85).toFloat()
            val shape = 0.55f + 0.45f * ((wave + 1f) / 2f)
            val amp = if (!listening) {
                0.22f + 0.08f * shape
            } else {
                (0.18f + 0.82f * level.coerceIn(0f, 1f)) * shape
            }
            val barHeight = height * amp
            val left = gap + index * (barWidth + gap)
            val top = (height - barHeight) / 2f
            paint.color = if (!listening) idleColor else if (index % 2 == 0) activeColor else activeAltColor
            canvas.drawRoundRect(left, top, left + barWidth, top + barHeight, barWidth / 2f, barWidth / 2f, paint)
        }
    }
}

private class PillView(context: android.content.Context) : LinearLayout(context) {
    private val waveform = WaveformView(context)
    private val transcript = TextView(context)
    private val meta = TextView(context)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val answer = TextView(context)
    val dragHandle: LinearLayout
    val waveformTouch: View
        get() = waveform
    var onStart: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onExpandChanged: (() -> Unit)? = null
    private val expand = OverlayExpandMachine()
    val expanded: Boolean get() = expand.expanded
    private var seenFlash = 0
    private var palette: VoxPalette = VoxPalettes.dark
    private var listening = false
    private lateinit var stopButton: TextView
    private lateinit var closeButton: TextView

    init {
        orientation = VERTICAL
        background = context.getDrawable(R.drawable.bg_pill)
        elevation = 0f
        outlineProvider = null
        clipToOutline = false
        stateListAnimator = null
        val pad = dp(12)
        setPadding(pad, pad, pad, pad)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        waveform.layoutParams = LayoutParams(dp(52), dp(40))
        waveform.isClickable = true
        waveform.contentDescription = "VoxAI waveform"
        dragHandle = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }
        }
        transcript.setTextColor(context.getColor(R.color.pill_text))
        transcript.textSize = 15f
        transcript.maxLines = 2
        transcript.ellipsize = TextUtils.TruncateAt.END
        meta.setTextColor(context.getColor(R.color.pill_muted))
        meta.textSize = 12f
        meta.maxLines = 3
        progress.max = 1000
        progress.progressTintList = ColorStateList.valueOf(context.getColor(R.color.warn_yellow))
        progress.visibility = GONE
        dragHandle.addView(transcript)
        dragHandle.addView(meta)
        dragHandle.addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(6) })
        stopButton = TextView(context).apply {
            text = PillListenButton.START_LABEL
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(64)
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = PillListenButton.START_DESCRIPTION
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                if (listening) onStop?.invoke() else onStart?.invoke()
            }
            bindButtonTouch()
        }
        closeButton = TextView(context).apply {
            text = "✕"
            textSize = 18f
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            contentDescription = "Close VoxAI overlay"
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClose?.invoke() }
            bindButtonTouch()
        }
        row.addView(waveform)
        row.addView(dragHandle)
        row.addView(stopButton)
        row.addView(closeButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6)
        })
        addView(row)
        answer.setTextColor(context.getColor(R.color.pill_text))
        answer.textSize = 14f
        answer.maxLines = 8
        answer.ellipsize = TextUtils.TruncateAt.END
        answer.background = context.getDrawable(R.drawable.bg_answer)
        val answerPad = dp(12)
        answer.setPadding(answerPad, dp(10), answerPad, dp(10))
        answer.visibility = GONE
        addView(answer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        contentDescription = "VoxAI"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumWidth = dp(72)
        minimumHeight = dp(56)
        applyPalette(initialPalette())
        applyExpand()
    }

    fun resetExpand() {
        expand.onDismiss()
        applyExpand()
    }

    fun markPointerDown() {
        expand.onPointerDown()
    }

    fun markDragPastSlop() {
        expand.onDragPastSlop()
    }

    fun markPointerUp() {
        expand.onPointerUp()
    }

    fun toggleExpand(): Boolean {
        val changed = expand.onWaveformTap(movedPastSlop = expand.dragging)
        if (changed) {
            applyExpand()
            onExpandChanged?.invoke()
        }
        return changed
    }

    private fun applyExpand() {
        val show = expand.expanded
        dragHandle.visibility = if (show) VISIBLE else GONE
        stopButton.visibility = if (show) VISIBLE else GONE
        closeButton.visibility = if (show) VISIBLE else GONE
        if (!show) {
            answer.visibility = GONE
            progress.visibility = GONE
        }
        val pad = if (show) dp(12) else dp(8)
        setPadding(pad, pad, pad, pad)
        minimumWidth = if (show) dp(280) else dp(72)
        minimumHeight = if (show) dp(64) else dp(56)
        waveform.layoutParams = LayoutParams(if (show) dp(44) else dp(52), if (show) dp(36) else dp(40))
        waveform.alpha = OverlayPillChrome.WAVEFORM_ALPHA
        applyPillChrome()
        requestLayout()
    }

    private fun applyPillChrome() {
        background = pillBackground(expand.expanded)
        alpha = 1f
    }

    private fun pillBackground(expanded: Boolean): GradientDrawable {
        val fill = OverlayPillChrome.withAlpha(palette.pill, OverlayPillChrome.fillAlpha(expanded))
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(32).toFloat()
            val strokeAlpha = OverlayPillChrome.strokeAlpha(expanded)
            if (strokeAlpha > 0f) {
                setStroke(dp(1).coerceAtLeast(1), OverlayPillChrome.withAlpha(palette.outline, strokeAlpha))
            }
        }
    }

    fun applyPalette(next: VoxPalette) {
        palette = next
        applyPillChrome()
        transcript.setTextColor(next.onPill)
        meta.setTextColor(next.pillMuted)
        answer.setTextColor(next.onAnswer)
        answer.background = rounded(next.answer, 18)
        applyListenChrome()
        closeButton.setTextColor(next.onPill)
        closeButton.background = ripple(next.answer, next.onPill, 20)
        progress.progressTintList = ColorStateList.valueOf(next.warning)
        progress.progressBackgroundTintList = ColorStateList.valueOf(next.answer)
        waveform.idleColor = next.waveIdle
        waveform.activeColor = next.waveActive
        waveform.activeAltColor = next.waveActiveAlt
        waveform.alpha = OverlayPillChrome.WAVEFORM_ALPHA
        waveform.invalidate()
    }

    private fun initialPalette(): VoxPalette {
        val dark = ThemeStore(context).current().resolveDark(isSystemDark(context.resources.configuration.uiMode))
        return if (dark) VoxPalettes.dark else VoxPalettes.light
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun ripple(fill: Int, rippleColor: Int, radiusDp: Int): RippleDrawable {
        val mask = rounded(0xFFFFFFFF.toInt(), radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), rounded(fill, radiusDp), mask)
    }

    fun render(state: VoxUiState) {
        listening = state.listening
        applyListenChrome()
        if (state.confirming && expand.expandForConfirm()) {
            applyExpand()
            onExpandChanged?.invoke()
        }
        waveform.listening = state.listening && !state.confirming
        waveform.level = if (state.listening) state.micLevel else 0f
        transcript.text = when {
            state.partial.isNotBlank() -> state.partial
            state.transcript.isNotBlank() -> state.transcript
            state.listening -> "Listening"
            else -> "VoxAI"
        }
        meta.text = when {
            state.confirming -> state.confirmBanner
            state.engineCue.isNotBlank() -> state.engineCue
            state.latencyLabel.isNotBlank() -> state.latencyLabel
            else -> state.status
        }
        if (!expand.expanded) {
            progress.visibility = GONE
            answer.visibility = GONE
        } else {
            progress.visibility = if (state.confirming) VISIBLE else GONE
            progress.progress = (state.confirmFraction * 1000f).toInt().coerceIn(0, 1000)
            if (state.answer.isBlank()) {
                answer.visibility = GONE
            } else {
                answer.visibility = VISIBLE
                answer.text = state.answer
            }
        }
        if (state.flashToken != seenFlash) {
            seenFlash = state.flashToken
            flash()
        }
    }

    fun flash() {
        transcript.setTextColor(palette.onStop)
        meta.setTextColor(palette.onStop)
        background = rounded(palette.stop, 32)
        postDelayed({ applyPalette(palette) }, 180)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = (resources.displayMetrics.widthPixels * 0.92f).toInt()
        val incoming = MeasureSpec.getSize(widthMeasureSpec)
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val chosen = when {
            !expand.expanded -> incoming.coerceAtLeast(minimumWidth).coerceAtMost(max)
            mode == MeasureSpec.UNSPECIFIED -> max
            else -> incoming.coerceAtMost(max)
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(chosen, MeasureSpec.AT_MOST), heightMeasureSpec)
    }

    private fun applyListenChrome() {
        val chrome = PillListenButton.chrome(listening)
        stopButton.text = chrome.label
        stopButton.contentDescription = chrome.contentDescription
        if (chrome.style == PillListenStyle.STOP) {
            stopButton.setTextColor(palette.onStop)
            stopButton.background = ripple(palette.stop, palette.onStop, 20)
        } else {
            stopButton.setTextColor(palette.onPrimary)
            stopButton.background = ripple(palette.primary, palette.onPrimary, 20)
        }
    }

    /**
     * Keep the tap on this button so the pill drag handler cannot steal it.
     * Drive pressed state so [RippleDrawable] animates, and click only when
     * the finger lifts inside the button.
     */
    private fun View.bindButtonTouch() {
        var tracking = false
        setOnTouchListener { view, event ->
            val inside = event.x >= 0f && event.x < view.width && event.y >= 0f && event.y < view.height
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tracking = true
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    view.isPressed = OverlayTouch.buttonPressed(inside = true, cancelled = false)
                    view.drawableHotspotChanged(event.x, event.y)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (tracking) {
                        view.isPressed = OverlayTouch.buttonPressed(inside, cancelled = false)
                        if (inside) view.drawableHotspotChanged(event.x, event.y)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val click = tracking && OverlayTouch.buttonClickOnUp(inside, cancelled = false)
                    tracking = false
                    view.isPressed = false
                    if (click) view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    view.isPressed = OverlayTouch.buttonPressed(inside = false, cancelled = true)
                }
            }
            true
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private class FeedbackView(context: android.content.Context) : View(context) {
    private data class Ripple(val x: Float, val y: Float, val start: Long)
    private data class Note(val bounds: RectF, val start: Long)

    private val ripples = mutableListOf<Ripple>()
    private val notes = mutableListOf<Note>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arrow = Path()
    var flashToken: Int = 0
        private set
    private var flashUntil = 0L

    fun showTap(x: Int, y: Int) {
        ripples += Ripple(x.toFloat(), y.toFloat(), SystemClock.uptimeMillis())
        postInvalidateOnAnimation()
    }

    fun annotate(bounds: RectI) {
        notes += Note(
            RectF(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat()),
            SystemClock.uptimeMillis(),
        )
        postInvalidateOnAnimation()
    }

    fun flash(token: Int) {
        flashToken = token
        flashUntil = SystemClock.uptimeMillis() + 220
        postInvalidateOnAnimation()
    }

    fun clear() {
        ripples.clear()
        notes.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (now < flashUntil) {
            val alpha = ((flashUntil - now) / 220f).coerceIn(0f, 1f)
            fill.style = Paint.Style.FILL
            fill.color = fade(FeedbackMarks.LOCATE_RING, (alpha * 120).toInt())
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        }
        ripples.removeAll { now - it.start > 520 }
        for (ripple in ripples) {
            val t = ((now - ripple.start) / 520f).coerceIn(0f, 1f)
            val radius = dp(12) + dp(36) * t
            val alpha = ((1f - t) * 255).toInt()
            fill.style = Paint.Style.FILL
            fill.color = fade(FeedbackMarks.TAP_FILL, ((1f - t) * 90).toInt())
            canvas.drawCircle(ripple.x, ripple.y, radius, fill)
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = dp(5.5f)
            stroke.color = fade(FeedbackMarks.HALO, alpha)
            canvas.drawCircle(ripple.x, ripple.y, radius, stroke)
            stroke.strokeWidth = dp(2.5f)
            stroke.color = fade(FeedbackMarks.TAP_STROKE, alpha)
            canvas.drawCircle(ripple.x, ripple.y, radius, stroke)
        }
        notes.removeAll { now - it.start > 4000 }
        for (note in notes) {
            val rect = note.bounds
            val cx = rect.centerX()
            val cy = rect.centerY()
            val radius = maxOf(rect.width(), rect.height()) / 2f + dp(8)
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = dp(6.5f)
            stroke.color = FeedbackMarks.HALO
            canvas.drawCircle(cx, cy, radius, stroke)
            stroke.strokeWidth = dp(3.5f)
            stroke.color = FeedbackMarks.LOCATE_RING
            canvas.drawCircle(cx, cy, radius, stroke)
            drawArrow(canvas, cx, rect.top, radius)
        }
        if (ripples.isNotEmpty() || notes.isNotEmpty() || now < flashUntil) postInvalidateOnAnimation()
    }

    private fun drawArrow(canvas: Canvas, cx: Float, top: Float, radius: Float) {
        val placeAbove = top - radius > dp(48)
        val tipY = if (placeAbove) top - dp(10) else top + radius * 2 + dp(28)
        val baseY = if (placeAbove) tipY - dp(28) else tipY + dp(28)
        stroke.style = Paint.Style.STROKE
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = dp(7f)
        stroke.color = FeedbackMarks.HALO
        canvas.drawLine(cx, baseY, cx, tipY, stroke)
        stroke.strokeWidth = dp(3f)
        stroke.color = FeedbackMarks.ARROW
        canvas.drawLine(cx, baseY, cx, tipY, stroke)
        arrow.reset()
        if (placeAbove) {
            arrow.moveTo(cx, tipY)
            arrow.lineTo(cx - dp(8), tipY - dp(14))
            arrow.lineTo(cx + dp(8), tipY - dp(14))
        } else {
            arrow.moveTo(cx, tipY)
            arrow.lineTo(cx - dp(8), tipY + dp(14))
            arrow.lineTo(cx + dp(8), tipY + dp(14))
        }
        arrow.close()
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.strokeWidth = dp(4f)
        stroke.color = FeedbackMarks.HALO
        canvas.drawPath(arrow, stroke)
        fill.style = Paint.Style.FILL
        fill.color = FeedbackMarks.ARROW
        canvas.drawPath(arrow, fill)
    }

    private fun fade(color: Int, alpha: Int): Int {
        val channel = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (channel shl 24)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun dp(value: Int): Float = dp(value.toFloat())
}

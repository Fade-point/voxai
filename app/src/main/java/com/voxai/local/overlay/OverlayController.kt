package com.voxai.local.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.voxai.local.R
import com.voxai.local.core.tree.RectI
import com.voxai.local.ui.VoxUiState
import kotlin.math.abs
import kotlin.math.sin

/**
 * Pill and click-through feedback drawn as accessibility overlays.
 *
 * The pill is touchable and starts centered under the status bar. Dragging the
 * transcript past touch slop pins it. The feedback window is not touchable:
 * tap ripples and "where is" markers do not steal touches from the app below.
 */
class OverlayController(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val pill = PillView(service)
    private val feedback = FeedbackView(service)
    private val pillParams = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true)
    private val feedbackParams = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, touchable = false)
    private var attached = false
    private var autoCenter = true
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var downRawX = 0f
    private var downRawY = 0f
    /** Invoked by the pill Stop button. The service wires this to the runtime. */
    var onStop: (() -> Unit)? = null

    /** Add the feedback window, then the pill. Safe to call once. */
    fun attach() {
        if (attached) return
        pill.onStop = { onStop?.invoke() }
        pill.dragHandle.setOnTouchListener { _, event -> drag(event) }
        windowManager.addView(feedback, feedbackParams)
        windowManager.addView(pill, pillParams)
        attached = true
        pill.viewTreeObserver.addOnGlobalLayoutListener { centerIfNeeded() }
    }

    /** Remove both windows. */
    fun detach() {
        if (!attached) return
        runCatching { windowManager.removeView(pill) }
        runCatching { windowManager.removeView(feedback) }
        attached = false
    }

    /** Push listening, transcript, confirm, and answer state into the pill. */
    fun render(state: VoxUiState) {
        if (!attached) return
        pill.render(state)
        if (state.flashToken != feedback.flashToken) {
            feedback.flash(state.flashToken)
        }
    }

    /** Blue fill and white ring at a tap, fading over about half a second. */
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

    /** Recenter the pill and clear ripples after a fold or rotation. */
    fun onScreenChanged() {
        autoCenter = true
        feedback.clear()
        pill.requestLayout()
        centerIfNeeded()
    }

    private fun centerIfNeeded() {
        if (!attached || !autoCenter || pill.width == 0) return
        autoCenter = false
        val width = service.resources.displayMetrics.widthPixels
        pillParams.x = ((width - pill.width) / 2).coerceAtLeast(0)
        pillParams.y = statusBar() + dp(8)
        runCatching { windowManager.updateViewLayout(pill, pillParams) }
    }

    private fun drag(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragOriginX = pillParams.x
                dragOriginY = pillParams.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).toInt()
                val dy = (event.rawY - downRawY).toInt()
                val slop = ViewConfiguration.get(service).scaledTouchSlop
                if (abs(dx) > slop || abs(dy) > slop) autoCenter = false
                val width = service.resources.displayMetrics.widthPixels
                val height = service.resources.displayMetrics.heightPixels
                pillParams.x = (dragOriginX + dx).coerceIn(0, (width - pill.width).coerceAtLeast(0))
                pillParams.y = (dragOriginY + dy).coerceIn(0, (height - pill.height).coerceAtLeast(0))
                runCatching { windowManager.updateViewLayout(pill, pillParams) }
                return true
            }
        }
        return false
    }

    private fun overlayParams(width: Int, height: Int, touchable: Boolean): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (touchable) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun statusBar(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) service.resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun dp(value: Int): Int = (value * service.resources.displayMetrics.density).toInt()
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
    var listening: Boolean = false
        set(value) {
            field = value
            if (value) {
                if (!animator.isStarted) animator.start()
            } else {
                animator.cancel()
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
            val amp = if (!listening) {
                0.28f
            } else {
                val wave = sin((phase * Math.PI * 2.0) + index * 0.85).toFloat()
                0.25f + 0.75f * ((wave + 1f) / 2f)
            }
            val barHeight = height * amp
            val left = gap + index * (barWidth + gap)
            val top = (height - barHeight) / 2f
            paint.color = if (!listening) Color.parseColor("#8AA0B8") else if (index % 2 == 0) Color.parseColor("#3DDCFF") else Color.parseColor("#2F6BFF")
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
    var onStop: (() -> Unit)? = null
    private var seenFlash = 0

    init {
        orientation = VERTICAL
        background = context.getDrawable(R.drawable.bg_pill)
        elevation = dp(8).toFloat()
        val pad = dp(12)
        setPadding(pad, pad, pad, pad)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        waveform.layoutParams = LayoutParams(dp(44), dp(36))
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
        val stop = TextView(context).apply {
            text = "Stop"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = context.getDrawable(R.drawable.bg_stop)
            minWidth = dp(64)
            minHeight = dp(40)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = "Stop VoxAI"
            setOnClickListener { onStop?.invoke() }
        }
        row.addView(waveform)
        row.addView(dragHandle)
        row.addView(stop)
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
    }

    fun render(state: VoxUiState) {
        waveform.listening = state.listening && !state.confirming
        transcript.text = when {
            state.partial.isNotBlank() -> state.partial
            state.transcript.isNotBlank() -> state.transcript
            state.listening -> "Listening"
            else -> "VoxAI"
        }
        meta.text = when {
            state.confirming -> state.confirmBanner
            state.latencyLabel.isNotBlank() -> state.latencyLabel
            else -> state.status
        }
        progress.visibility = if (state.confirming) VISIBLE else GONE
        progress.progress = (state.confirmFraction * 1000f).toInt().coerceIn(0, 1000)
        if (state.answer.isBlank()) {
            answer.visibility = GONE
        } else {
            answer.visibility = VISIBLE
            answer.text = state.answer
        }
        if (state.flashToken != seenFlash) {
            seenFlash = state.flashToken
            flash()
        }
    }

    fun flash() {
        setBackgroundColor(context.getColor(R.color.stop_red))
        postDelayed({ background = context.getDrawable(R.drawable.bg_pill) }, 180)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = (resources.displayMetrics.widthPixels * 0.92f).toInt()
        val incoming = MeasureSpec.getSize(widthMeasureSpec)
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val chosen = when (mode) {
            MeasureSpec.UNSPECIFIED -> max
            else -> incoming.coerceAtMost(max)
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(chosen, MeasureSpec.AT_MOST), heightMeasureSpec)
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
            fill.color = Color.argb((alpha * 120).toInt(), 229, 72, 77)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        }
        ripples.removeAll { now - it.start > 520 }
        for (ripple in ripples) {
            val t = ((now - ripple.start) / 520f).coerceIn(0f, 1f)
            val radius = dp(12) + dp(36) * t
            fill.style = Paint.Style.FILL
            fill.color = Color.argb(((1f - t) * 90).toInt(), 47, 107, 255)
            canvas.drawCircle(ripple.x, ripple.y, radius, fill)
            stroke.strokeWidth = dp(2.5f)
            stroke.color = Color.argb(((1f - t) * 255).toInt(), 255, 255, 255)
            canvas.drawCircle(ripple.x, ripple.y, radius, stroke)
        }
        notes.removeAll { now - it.start > 4000 }
        for (note in notes) {
            val rect = note.bounds
            val cx = rect.centerX()
            val cy = rect.centerY()
            val radius = maxOf(rect.width(), rect.height()) / 2f + dp(8)
            stroke.strokeWidth = dp(3.5f)
            stroke.color = Color.parseColor("#FF2D2D")
            canvas.drawCircle(cx, cy, radius, stroke)
            drawArrow(canvas, cx, rect.top, radius)
        }
        if (ripples.isNotEmpty() || notes.isNotEmpty() || now < flashUntil) postInvalidateOnAnimation()
    }

    private fun drawArrow(canvas: Canvas, cx: Float, top: Float, radius: Float) {
        val placeAbove = top - radius > dp(48)
        val tipY = if (placeAbove) top - dp(10) else top + radius * 2 + dp(28)
        val baseY = if (placeAbove) tipY - dp(28) else tipY + dp(28)
        stroke.strokeWidth = dp(3f)
        stroke.color = Color.parseColor("#FFD84A")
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
        fill.style = Paint.Style.FILL
        fill.color = Color.parseColor("#FFD84A")
        canvas.drawPath(arrow, fill)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun dp(value: Int): Float = dp(value.toFloat())
}

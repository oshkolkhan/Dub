package com.darkdub.app.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.darkdub.app.R
import com.darkdub.app.core.LocaleFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

class BubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Mode { IDLE, CONNECTING, LIVE, SPEAKING, FINISHING }

    private val density: Float = context.resources.displayMetrics.density
    private val rawIdle: Bitmap? = try {
        BitmapFactory.decodeResource(context.resources, R.drawable.btn_dub_idle)
    } catch (e: Exception) {
        null
    }
    private val rawActive: Bitmap? = try {
        BitmapFactory.decodeResource(context.resources, R.drawable.btn_dub_active)
    } catch (e: Exception) {
        null
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = TEXT
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = TEXT
    }
    private val bounds = RectF()
    private val pillRect = RectF()
    private val ringMatrix = Matrix()
    private var ringShader: SweepGradient? = null
    private var frameStart: Long = System.currentTimeMillis()
    private var animating = false
    private var smoothedLevel = 0f
    private var scaledIdle: Bitmap? = null
    private var scaledActive: Bitmap? = null
    private var scaledTargetPx = 0

    var mode: Mode = Mode.IDLE
        private set
    var level: Float = 0f
        private set
    var elapsedMs: Long = 0L
        private set
    var showTimer: Boolean = true
        private set
    var scaleFactor: Float = 1f
        private set
    var locale: Locale = Locale.getDefault()
        private set
    var collapsed: Boolean = false
        private set
    var dockedLeft: Boolean = true
        private set

    private val frame = object : Runnable {
        override fun run() {
            if (animating) {
                invalidate()
                postDelayed(this, 33)
            }
        }
    }

    init {
        isClickable = true
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private fun dp(value: Float): Float = value * density

    private fun diameter(): Int = (dp(BASE_DP) * scaleFactor).toInt()

    private fun buildRingShader() {
        if (width > 0 && height > 0) {
            ringShader = SweepGradient(
                width / 2f,
                height / 2f,
                intArrayOf(GOLD_BRIGHT, GOLD_MID, GOLD_DEEP, GOLD_MID, GOLD_BRIGHT),
                floatArrayOf(0f, 0.25f, 0.55f, 0.82f, 1f)
            )
        }
    }

    private fun ensureScaledBitmaps() {
        var target = (min(width, height).toFloat() - dp(5f) * 2f).toInt()
        if (target < 16) target = 16
        if (target != scaledTargetPx || scaledIdle == null) {
            scaledTargetPx = target
            scaledIdle = rawIdle?.let { Bitmap.createScaledBitmap(it, target, target, true) }
            scaledActive = rawActive?.let { Bitmap.createScaledBitmap(it, target, target, true) }
        }
    }

    private fun syncAnimation() {
        val shouldAnimate = isAttachedToWindow && !collapsed && mode != Mode.IDLE
        if (shouldAnimate != animating) {
            animating = shouldAnimate
            removeCallbacks(frame)
            if (shouldAnimate) {
                post(frame)
            }
        }
    }

    private fun timeText(): String = LocaleFormat.duration(elapsedMs, locale.toLanguageTag())

    fun setMode(newMode: Mode) {
        if (mode != newMode) {
            mode = newMode
            if (newMode != Mode.SPEAKING) {
                smoothedLevel = 0f
            }
            syncAnimation()
            invalidate()
        }
    }

    fun setLevel(newLevel: Float) {
        level = newLevel.coerceIn(0f, 1f)
    }

    fun setElapsedMs(newElapsedMs: Long) {
        val secondChanged = newElapsedMs / 1000L != elapsedMs / 1000L
        elapsedMs = newElapsedMs
        if (secondChanged) {
            invalidate()
        }
    }

    fun setShowTimer(value: Boolean) {
        if (showTimer != value) {
            showTimer = value
            invalidate()
        }
    }

    fun setScaleFactor(value: Float) {
        val clamped = value.coerceIn(0.7f, 1.6f)
        if (scaleFactor != clamped) {
            scaleFactor = clamped
            requestLayout()
            invalidate()
        }
    }

    fun setLocale(value: Locale) {
        locale = value
    }

    fun setCollapsed(value: Boolean) {
        if (collapsed != value) {
            collapsed = value
            requestLayout()
            invalidate()
        }
    }

    fun setDockedLeft(value: Boolean) {
        if (dockedLeft != value) {
            dockedLeft = value
            invalidate()
        }
    }

    fun refresh() {
        if (!animating) {
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        animating = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!collapsed) {
            val size = diameter()
            setMeasuredDimension(size, size)
        } else {
            setMeasuredDimension(
                (dp(TAB_W_DP) * scaleFactor).toInt(),
                (dp(TAB_H_DP) * scaleFactor).toInt()
            )
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildRingShader()
        ensureScaledBitmaps()
    }

    private fun drawTab(canvas: Canvas) {
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        val radius = dp(11f)
        fill.color = GLASS
        fill.alpha = 240
        fill.setShadowLayer(dp(5.5f), 0f, dp(1.5f), SHADOW_SOFT)
        val left = if (dockedLeft) -radius else 0f
        val right = if (dockedLeft) viewWidth else viewWidth + radius
        bounds.set(left, 0f, right, viewHeight)
        canvas.drawRoundRect(bounds, radius, radius, fill)
        fill.clearShadowLayer()
        glyph.color = if (mode != Mode.IDLE) GOLD_BRIGHT else GOLD_MID
        glyph.alpha = 255
        val centerX = viewWidth / 2f + if (dockedLeft) dp(1f) else -dp(1f)
        val centerY = viewHeight / 2f
        val barWidth = dp(2.2f)
        val heights = floatArrayOf(dp(7f), dp(12f), dp(7f))
        var startX = centerX - ((2f * dp(2f) + 3f * barWidth) / 2f)
        for (index in heights.indices) {
            val half = heights[index] / 2f
            canvas.drawRoundRect(startX, centerY - half, startX + barWidth, centerY + half, barWidth, barWidth, glyph)
            startX += dp(2f) + barWidth
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (collapsed) {
            drawTab(canvas)
            return
        }
        val seconds = (System.currentTimeMillis() - frameStart) / 1000f
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = min(width, height) / 2f - dp(5f)
        val targetLevel = if (mode == Mode.SPEAKING) level else 0f
        smoothedLevel += (targetLevel - smoothedLevel) * 0.35f
        if (smoothedLevel <= 0.02f) {
            if (mode == Mode.CONNECTING) {
                val pulse = abs(sin(3.5 * seconds.toDouble())).toFloat() * 0.6f + 0.4f
                fill.color = GOLD_MID
                fill.alpha = (54f * pulse).toInt()
                canvas.drawCircle(centerX, centerY, dp(3f) + radius, fill)
            }
        } else {
            fill.color = GOLD_BRIGHT
            fill.alpha = (72f * smoothedLevel).toInt().coerceIn(0, 110)
            canvas.drawCircle(centerX, centerY, dp(4.5f) * smoothedLevel + (dp(2.5f) + radius), fill)
        }
        fill.color = GLASS
        fill.alpha = 235
        fill.setShadowLayer(dp(6f), 0f, dp(2f), SHADOW_DARK)
        canvas.drawCircle(centerX, centerY, radius, fill)
        fill.clearShadowLayer()
        ensureScaledBitmaps()
        val bitmap = if (mode != Mode.IDLE) scaledActive else scaledIdle
        if (bitmap != null) {
            bounds.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
            canvas.drawBitmap(bitmap, null, bounds, bitmapPaint)
        }
        if (mode != Mode.IDLE) {
            if (ringShader == null) {
                buildRingShader()
            }
            val speed = if (mode != Mode.FINISHING) 65f else 240f
            val rotation = (seconds * speed).toInt()
            ringMatrix.setRotate(rotation.toFloat(), centerX, centerY)
            ringShader?.setLocalMatrix(ringMatrix)
            ring.shader = ringShader
            ring.strokeWidth = dp(2.4f)
            ring.alpha = 240
            val expand = dp(1f)
            bounds.set(centerX - radius - expand, centerY - radius - expand, centerX + radius + expand, centerY + radius + expand)
            val isSpinning = mode == Mode.CONNECTING || mode == Mode.FINISHING
            val sweep = if (!isSpinning) {
                ((elapsedMs % 60000L).toFloat() / 60000f) * 360f
            } else {
                120f
            }
            if (!isSpinning) {
                arc.strokeWidth = dp(2.2f)
                arc.color = if (mode == Mode.SPEAKING) GOLD_BRIGHT else GOLD_MID
                arc.alpha = 225
                canvas.drawArc(bounds, -90f, sweep, false, arc)
            } else {
                canvas.drawArc(bounds, rotation.toFloat(), sweep, false, ring)
            }
            ring.shader = null
        }
        if (showTimer && mode != Mode.IDLE && mode != Mode.CONNECTING) {
            val text = timeText()
            label.textSize = dp(9.5f) * scaleFactor
            val pillWidth = label.measureText(text) + dp(10f)
            val pillHeight = dp(13.5f) * scaleFactor
            val pillTop = (centerY + radius) - 0.85f * pillHeight
            pillRect.set(centerX - pillWidth / 2f, pillTop, centerX + pillWidth / 2f, pillTop + pillHeight)
            fill.color = PILL_BG
            fill.alpha = 225
            val pillRadius = pillHeight / 2f
            canvas.drawRoundRect(pillRect, pillRadius, pillRadius, fill)
            label.color = if (mode == Mode.SPEAKING) GOLD_BRIGHT else TEXT
            val baseline = (pillTop + pillRadius) - (label.ascent() + label.descent()) / 2f
            canvas.drawText(text, centerX, baseline, label)
        }
    }

    companion object {
        const val BASE_DP = 68f
        const val TAB_W_DP = 20f
        const val TAB_H_DP = 46f
        const val GLASS = -183825906
        const val PILL_BG = -586479090
        const val GOLD_BRIGHT = -8067
        const val GOLD_MID = -1658059
        const val GOLD_DEEP = -4688364
        const val TEXT = -461590
        private const val SHADOW_SOFT = -2013265920
        private const val SHADOW_DARK = -1442840576
    }
}

package com.qwaicode.dobleparsi.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

enum class BubbleMode { IDLE, LIVE, SPEAKING }

class BubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var mode: BubbleMode = BubbleMode.IDLE
        set(value) {
            field = value
            invalidate()
        }
    var audioLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }
    var elapsedMs: Long = 0L
        set(value) {
            field = value
            invalidate()
        }
    var showTimer: Boolean = true

    private val goldPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = 0xFFFFC84B.toInt()
        alpha = 120
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF8F4EA.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = 0xFFFFE07D.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - 8f
        if (radius <= 0f) return

        val speakingPulse = if (mode == BubbleMode.SPEAKING) {
            1f + audioLevel * 0.10f
        } else {
            1f
        }
        val outerRadius = radius * speakingPulse

        val goldGradient = RadialGradient(
            cx, cy, outerRadius,
            intArrayOf(0xFFF5C84B.toInt(), 0xFFE6B335.toInt(), 0xFFC48216.toInt()),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        goldPaint.shader = goldGradient
        canvas.drawCircle(cx, cy, outerRadius, goldPaint)

        val innerRadius = outerRadius * 0.72f
        val darkGradient = LinearGradient(
            cx, cy - innerRadius, cx, cy + innerRadius,
            intArrayOf(0xFF2A2418.toInt(), 0xFF12100C.toInt()),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        darkPaint.shader = darkGradient
        canvas.drawCircle(cx, cy, innerRadius, darkPaint)

        ringPaint.alpha = (90 + (audioLevel * 140).roundToInt()).coerceIn(0, 230)
        canvas.drawCircle(cx, cy, innerRadius + 5f, ringPaint)

        // Level bars
        val bars = 5
        val barWidth = innerRadius * 0.10f
        val gap = barWidth * 0.55f
        val totalWidth = bars * barWidth + (bars - 1) * gap
        var startX = cx - totalWidth / 2f
        val baseY = cy + innerRadius * 0.34f
        val activeBars = (audioLevel * bars).roundToInt().coerceIn(0, bars)
        for (i in 0 until bars) {
            val h = innerRadius * (0.22f + i * 0.08f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (i < activeBars) 0xFFFFC84B.toInt() else 0xFF6B5B33.toInt()
            }
            val left = startX
            val right = startX + barWidth
            canvas.drawRoundRect(left, baseY - h, right, baseY, barWidth / 2f, barWidth / 2f, paint)
            startX += barWidth + gap
        }

        if (mode == BubbleMode.SPEAKING) {
            pulsePaint.alpha = (140 + (audioLevel * 100).roundToInt()).coerceIn(0, 255)
            canvas.drawCircle(cx, cy, outerRadius + 3f + audioLevel * 4f, pulsePaint)
        }

        if (showTimer && elapsedMs > 0L) {
            val seconds = (elapsedMs / 1000L).toInt()
            val text = String.format("%02d:%02d", seconds / 60, seconds % 60)
            textPaint.textSize = innerRadius * 0.34f
            canvas.drawText(text, cx, cy - innerRadius * 0.08f, textPaint)
        } else if (mode == BubbleMode.IDLE) {
            textPaint.textSize = innerRadius * 0.30f
            canvas.drawText("▶", cx, cy - innerRadius * 0.05f, textPaint)
        }
    }
}

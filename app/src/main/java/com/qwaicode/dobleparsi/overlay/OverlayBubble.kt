package com.qwaicode.dobleparsi.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.qwaicode.dobleparsi.core.Settings as AppSettings
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayBubble(private val context: Context) {
    companion object {
        const val ACTION_DISMISS_BUBBLE = "com.aistudio.aigoldenlivedub.DISMISS_BUBBLE"
        const val ACTION_QUICK_START = "com.aistudio.aigoldenlivedub.QUICK_START"
        const val ACTION_TOGGLE = "com.aistudio.aigoldenlivedub.BUBBLE_TOGGLE"
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubbleView: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var settings: AppSettings = AppSettings()
    var onTap: (() -> Unit)? = null

    val isShowing: Boolean get() = bubbleView?.isAttachedToWindow == true

    fun canShow(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun applySettings(newSettings: AppSettings) {
        val wasShowing = isShowing
        settings = newSettings
        bubbleView?.showTimer = newSettings.bubbleTimer
        if (newSettings.showBubble && canShow()) {
            if (!wasShowing) show()
            else updateSize()
        } else if (wasShowing) {
            hide()
        }
    }

    fun show() {
        if (!canShow() || isShowing) return
        val view = BubbleView(context.applicationContext)
        val scale = settings.bubbleScale.coerceIn(0.6f, 1.6f)
        val size = (72 * context.resources.displayMetrics.density * scale).roundToInt()
        val layoutParams = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * context.resources.displayMetrics.density).roundToInt()
            y = (120 * context.resources.displayMetrics.density).roundToInt()
        }
        view.showTimer = settings.bubbleTimer
        view.setOnTouchListener(DragTouchListener(layoutParams, view))
        bubbleView = view
        params = layoutParams
        try {
            windowManager.addView(view, layoutParams)
        } catch (e: Exception) {
            bubbleView = null
            params = null
        }
    }

    fun hide() {
        val view = bubbleView ?: return
        try { windowManager.removeView(view) } catch (e: Exception) { }
        bubbleView = null
        params = null
    }

    fun updateSize() {
        val view = bubbleView ?: return
        val p = params ?: return
        val scale = settings.bubbleScale.coerceIn(0.6f, 1.6f)
        val size = (72 * context.resources.displayMetrics.density * scale).roundToInt()
        p.width = size
        p.height = size
        try { windowManager.updateViewLayout(view, p) } catch (e: Exception) { }
    }

    fun setState(level: Float, elapsedMs: Long, speaking: Boolean, active: Boolean) {
        val view = bubbleView ?: return
        view.audioLevel = level
        view.elapsedMs = if (settings.bubbleTimer) elapsedMs else 0L
        view.mode = when {
            speaking -> BubbleMode.SPEAKING
            active -> BubbleMode.LIVE
            else -> BubbleMode.IDLE
        }
    }

    private inner class DragTouchListener(
        private val layoutParams: WindowManager.LayoutParams,
        private val view: View
    ) : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var downAt = 0L

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    downAt = System.currentTimeMillis()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).roundToInt()
                    val dy = (event.rawY - touchY).roundToInt()
                    layoutParams.x = initialX + dx
                    layoutParams.y = initialY + dy
                    try { windowManager.updateViewLayout(view, layoutParams) } catch (e: Exception) { }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - touchX) + abs(event.rawY - touchY)
                    val duration = System.currentTimeMillis() - downAt
                    if (moved < 24f && duration < 400L) {
                        onTap?.invoke()
                    } else if (settings.bubbleSnap) {
                        val screenWidth = context.resources.displayMetrics.widthPixels
                        layoutParams.x = if (layoutParams.x + layoutParams.width / 2 < screenWidth / 2) {
                            (10 * context.resources.displayMetrics.density).roundToInt()
                        } else {
                            screenWidth - layoutParams.width - (10 * context.resources.displayMetrics.density).roundToInt()
                        }
                        try { windowManager.updateViewLayout(view, layoutParams) } catch (e: Exception) { }
                    }
                    return true
                }
            }
            return false
        }
    }
}

object BubbleArm {
    fun canDrawOverlay(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
}

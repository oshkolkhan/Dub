package com.darkdub.app.overlay

import android.content.ComponentCallbacks
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.darkdub.app.core.Loc
import com.darkdub.app.core.Settings as AppSettings
import kotlin.math.abs
import kotlin.math.max

class OverlayBubble(
    context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit = {}
) {
    private val context: Context = context
    private val windowManager: WindowManager =
        context.getSystemService("window") as WindowManager
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val ui = Handler(Looper.getMainLooper())
    private val density: Float = context.resources.displayMetrics.density

    private var settings: AppSettings = AppSettings()
    private var lastMode: BubbleView.Mode = BubbleView.Mode.IDLE
    private var view: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var layoutWidth: Int = 0
    private var layoutHeight: Int = 0
    private var watchingScreen: Boolean = false

    private val idleAction = Runnable { relax() }

    private val screenWatcher = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            ui.post { onScreenChanged() }
        }

        override fun onLowMemory() {
        }
    }

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    fun isShowing(): Boolean = view != null

    private fun dp(value: Float): Float = value * density

    private fun onUi(block: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            ui.post(block)
        } else {
            block()
        }
    }

    private fun bubbleSizePx(): Int =
        if ((view?.width ?: 0) <= 0) (settings.bubbleScale * dp(66f)).toInt() else view!!.width

    private fun bubbleHeightPx(): Int =
        if ((view?.height ?: 0) <= 0) (settings.bubbleScale * dp(66f)).toInt() else view!!.height

    private fun screenWidth(): Int {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return windowManager.currentWindowMetrics.bounds.width()
            } catch (e: Exception) {
            }
        }
        return context.resources.displayMetrics.widthPixels
    }

    private fun screenHeight(): Int {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return windowManager.currentWindowMetrics.bounds.height()
            } catch (e: Exception) {
            }
        }
        return context.resources.displayMetrics.heightPixels
    }

    private fun clampY(y: Int): Int {
        val height = bubbleHeightPx()
        val topMargin = dp(24f).toInt()
        val bottomLimit = screenHeight() - height - dp(32f).toInt()
        return if (bottomLimit > topMargin) y.coerceIn(topMargin, bottomLimit) else topMargin
    }

    private fun applyLayout() {
        val currentView = view ?: return
        val currentParams = params ?: return
        try {
            windowManager.updateViewLayout(currentView, currentParams)
        } catch (e: Exception) {
        }
    }

    private fun savePosition() {
        val currentParams = params ?: return
        val width = max(1, screenWidth())
        val height = max(1, screenHeight())
        val bubbleWidth = bubbleSizePx()
        try {
            val dockRight = (currentParams.x + bubbleWidth / 2) >= (width / 2)
            prefs.edit()
                .putInt(KEY_X, currentParams.x)
                .putInt(KEY_Y, currentParams.y)
                .putFloat(KEY_Y_FRACTION, (currentParams.y.toFloat() / height.toFloat()).coerceIn(0f, 1f))
                .putBoolean(KEY_RIGHT, dockRight)
                .apply()
        } catch (e: Exception) {
        }
    }

    private fun animateX(targetX: Int) {
        val currentParams = params ?: return
        val startX = currentParams.x
        if (startX != targetX) {
            for (step in 1..10) {
                ui.postDelayed({
                    val liveParams = params ?: return@postDelayed
                    val fraction = step / 10f
                    val eased = 1f - (1f - fraction) * (1f - fraction)
                    liveParams.x = ((targetX - startX).toFloat() * eased + startX.toFloat()).toInt()
                    liveParams.y = clampY(liveParams.y)
                    applyLayout()
                    if (step == 10) {
                        savePosition()
                    }
                }, step * SNAP_STEP_MS)
            }
        } else {
            clampIntoScreen()
        }
    }

    private fun clampIntoScreen() {
        val currentView = view ?: return
        val currentParams = params ?: return
        val width = bubbleSizePx()
        val margin = dp(6f).toInt()
        val third = width / 3
        currentParams.x = currentParams.x.coerceIn(margin - third, screenWidth() - width + third - margin)
        currentParams.y = clampY(currentParams.y)
        applyLayout()
        savePosition()
    }

    private fun snapToEdge() {
        val currentView = view ?: return
        val currentParams = params ?: return
        val width = bubbleSizePx()
        val margin = dp(6f).toInt()
        val dockedLeft = (width / 2 + currentParams.x) < (screenWidth() / 2)
        currentView.setDockedLeft(dockedLeft)
        val targetX = if (!dockedLeft) screenWidth() - width - margin else margin
        animateX(targetX)
    }

    private fun collapse() {
        val currentView = view ?: return
        val currentParams = params ?: return
        if (!currentView.collapsed) {
            val dockedLeft = (currentView.width / 2 + currentParams.x) < (screenWidth() / 2)
            currentView.setDockedLeft(dockedLeft)
            currentView.setCollapsed(true)
            currentParams.x = if (!dockedLeft) {
                screenWidth() - (settings.bubbleScale * dp(20f)).toInt()
            } else {
                0
            }
            applyLayout()
        }
    }

    private fun expand() {
        val currentView = view ?: return
        val currentParams = params ?: return
        if (currentView.collapsed) {
            currentView.setCollapsed(false)
            val fullWidth = (settings.bubbleScale * dp(66f)).toInt()
            currentParams.x = if (!currentView.dockedLeft) {
                screenWidth() - fullWidth - dp(6f).toInt()
            } else {
                dp(6f).toInt()
            }
            applyLayout()
        }
    }

    private fun wake() {
        ui.removeCallbacks(idleAction)
        val currentView = view ?: return
        currentView.alpha = settings.bubbleOpacity
        if (currentView.collapsed) {
            expand()
        }
    }

    private fun relax() {
        val currentView = view ?: return
        if (lastMode == BubbleView.Mode.IDLE) {
            if (settings.bubbleFade) {
                currentView.alpha = (settings.bubbleOpacity * 0.6f).coerceAtLeast(0.15f)
            }
            if (settings.bubbleCollapse) {
                collapse()
            }
        }
    }

    private fun scheduleRelax() {
        ui.removeCallbacks(idleAction)
        if (settings.bubbleFade || settings.bubbleCollapse) {
            val delay = if (!settings.bubbleSmart) 8000L else 4000L
            ui.postDelayed(idleAction, delay)
        }
    }

    private fun watchScreen(watch: Boolean) {
        if (watch != watchingScreen) {
            watchingScreen = watch
            if (watch) {
                context.registerComponentCallbacks(screenWatcher)
            } else {
                context.unregisterComponentCallbacks(screenWatcher)
            }
        }
    }

    private fun onScreenChanged() {
        val currentView = view ?: return
        val currentParams = params ?: return
        val oldWidth = if (layoutWidth <= 0) screenWidth() else layoutWidth
        val oldHeight = if (layoutHeight <= 0) screenHeight() else layoutHeight
        val newWidth = screenWidth()
        val newHeight = screenHeight()
        if (newWidth == oldWidth && newHeight == oldHeight) return
        val bubbleWidth = bubbleSizePx()
        val dockRight = (bubbleWidth / 2 + currentParams.x) >= (oldWidth / 2)
        val heightDivisor = max(1, oldHeight)
        val yFraction = (currentParams.y.toFloat() / heightDivisor.toFloat()).coerceIn(0f, 1f)
        layoutWidth = newWidth
        layoutHeight = newHeight
        currentView.setDockedLeft(!dockRight)
        val targetX = when {
            !currentView.collapsed -> {
                if (!dockRight) dp(6f).toInt() else newWidth - bubbleWidth - dp(6f).toInt()
            }
            dockRight -> newWidth - (settings.bubbleScale * dp(20f)).toInt()
            else -> 0
        }
        currentParams.x = targetX
        currentParams.y = clampY((yFraction * newHeight).toInt())
        applyLayout()
        savePosition()
    }

    private fun attachTouch(target: BubbleView) {
        var startX = 0
        var startY = 0
        var rawStartX = 0f
        var rawStartY = 0f
        var moved = false
        var longPressed = false
        var downAt = 0L
        val longPressRunnable = Runnable {
            longPressed = true
            onLongPress()
        }
        val slopPx = dp(DRAG_SLOP_DP)
        target.setOnTouchListener { _, event ->
            val liveParams = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = liveParams.x
                    startY = liveParams.y
                    rawStartX = event.rawX
                    rawStartY = event.rawY
                    moved = false
                    longPressed = false
                    downAt = SystemClock.elapsedRealtime()
                    wake()
                    ui.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - rawStartX).toInt()
                    val dy = (event.rawY - rawStartY).toInt()
                    if (abs(dx).toFloat() > slopPx || abs(dy).toFloat() > slopPx) {
                        if (!moved) {
                            ui.removeCallbacks(longPressRunnable)
                        }
                        moved = true
                    }
                    if (moved) {
                        liveParams.x = startX + dx
                        liveParams.y = clampY(startY + dy)
                        applyLayout()
                    }
                    false
                }
                MotionEvent.ACTION_UP -> {
                    ui.removeCallbacks(longPressRunnable)
                    val quickTap = (SystemClock.elapsedRealtime() - downAt) < LONG_PRESS_MS
                    if (moved || longPressed || !quickTap) {
                        if (moved) {
                            savePosition()
                            if (!settings.bubbleSnap) {
                                clampIntoScreen()
                            } else {
                                snapToEdge()
                            }
                        }
                    } else {
                        onTap()
                    }
                    if (lastMode == BubbleView.Mode.IDLE) {
                        scheduleRelax()
                    }
                    quickTap
                }
                MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(longPressRunnable)
                    if (lastMode == BubbleView.Mode.IDLE) {
                        scheduleRelax()
                    }
                    false
                }
                else -> false
            }
        }
    }

    fun applySettings(newSettings: AppSettings) {
        onUi {
            settings = newSettings
            val currentView = view ?: return@onUi
            currentView.setShowTimer(newSettings.bubbleTimer)
            currentView.setScaleFactor(newSettings.bubbleScale)
            currentView.setLocale(Loc.locale(newSettings.uiLang))
            currentView.alpha = newSettings.bubbleOpacity
            if (!newSettings.bubbleCollapse && currentView.collapsed) {
                expand()
            }
            if (lastMode != BubbleView.Mode.IDLE) {
                wake()
            } else {
                scheduleRelax()
            }
        }
    }

    fun show() {
        onUi {
            if (view != null || !canShow()) return@onUi
            val layoutParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                android.graphics.PixelFormat.TRANSLUCENT
            )
            layoutParams.gravity = Gravity.TOP or Gravity.START
            val width = screenWidth()
            val height = screenHeight()
            val bubblePx = (settings.bubbleScale * dp(66f)).toInt()
            val margin = dp(6f).toInt()
            if (!prefs.contains(KEY_Y_FRACTION)) {
                layoutParams.x = prefs.getInt(KEY_X, margin).coerceIn(0, max(0, width - bubblePx))
                layoutParams.y = prefs.getInt(KEY_Y, (height * 0.42f).toInt())
            } else {
                var startX = margin
                if (prefs.getBoolean(KEY_RIGHT, false)) {
                    startX = width - bubblePx - margin
                }
                layoutParams.x = startX
                layoutParams.y = (prefs.getFloat(KEY_Y_FRACTION, 0.42f) * height).toInt()
            }
            layoutWidth = width
            layoutHeight = height
            params = layoutParams
            val bubbleView = BubbleView(context)
            bubbleView.setMode(lastMode)
            bubbleView.setShowTimer(settings.bubbleTimer)
            bubbleView.setScaleFactor(settings.bubbleScale)
            bubbleView.setLocale(Loc.locale(settings.uiLang))
            bubbleView.setDockedLeft(layoutParams.x >= width / 2 == false)
            attachTouch(bubbleView)
            try {
                windowManager.addView(bubbleView, layoutParams)
                view = bubbleView
                layoutParams.y = clampY(layoutParams.y)
                applyLayout()
                watchScreen(true)
                wake()
            } catch (e: Exception) {
                view = null
                params = null
            }
        }
    }

    fun hide() {
        onUi {
            val currentView = view ?: return@onUi
            ui.removeCallbacks(idleAction)
            watchScreen(false)
            savePosition()
            view = null
            params = null
            try {
                windowManager.removeView(currentView)
            } catch (e: Exception) {
            }
        }
    }

    fun setMode(newMode: BubbleView.Mode) {
        onUi {
            lastMode = newMode
            view?.setMode(newMode)
            if (newMode != BubbleView.Mode.IDLE) {
                wake()
            } else {
                scheduleRelax()
            }
        }
    }

    fun setLevel(newLevel: Float) {
        onUi {
            view?.setLevel(newLevel)
        }
    }

    fun setElapsed(elapsed: Long) {
        onUi {
            view?.setElapsedMs(elapsed)
        }
    }

    fun setSpeaking(speaking: Boolean) {
        onUi {
            if (lastMode != BubbleView.Mode.IDLE && lastMode != BubbleView.Mode.FINISHING) {
                val newMode = if (speaking) BubbleView.Mode.SPEAKING else BubbleView.Mode.LIVE
                lastMode = newMode
                view?.setMode(newMode)
            }
        }
    }

    companion object {
        const val PREFS = "darkdub_bubble"
        const val KEY_X = "x"
        const val KEY_Y = "y"
        const val KEY_Y_FRACTION = "yFraction"
        const val KEY_RIGHT = "dockRight"
        const val DRAG_SLOP_DP = 10f
        const val EDGE_MARGIN_DP = 6f
        const val LONG_PRESS_MS = 550L
        const val IDLE_DELAY_MS = 4000L
        const val SNAP_STEP_MS = 16L
    }
}

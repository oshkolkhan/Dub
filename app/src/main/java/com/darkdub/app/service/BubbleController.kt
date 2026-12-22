package com.darkdub.app.service

import android.content.Context
import android.content.Intent
import com.darkdub.app.MainActivity
import com.darkdub.app.core.Settings
import com.darkdub.app.overlay.BubbleArm
import com.darkdub.app.overlay.OverlayBubble

class BubbleController(
    private val context: Context,
    private val onTapAction: () -> Unit,
    private val onDismissedWhileIdle: () -> Unit
) {
    private var bubble: OverlayBubble? = null

    fun ensure(settings: Settings, live: Boolean) {
        if (!settings.showBubble) return
        val existing = bubble
        if (existing == null) {
            if (!BubbleArm.canDrawOverlay(context)) return
            val created = OverlayBubble(context, onTapAction) {
                BubbleArm.disarm(context)
                hide()
                onDismissedWhileIdle()
            }
            created.applySettings(settings)
            created.show()
            created.setState(level = 0f, elapsedMs = 0L, speaking = false, active = live)
            bubble = created
        } else {
            if (!existing.isShowing) existing.show()
            existing.applySettings(settings)
        }
    }

    fun applySettings(settings: Settings) {
        bubble?.applySettings(settings)
    }

    fun hide() {
        bubble?.hide()
        bubble = null
    }

    fun isShowing(): Boolean = bubble?.isShowing == true

    fun keepAlive(settings: Settings): Boolean =
        settings.showBubble && settings.keepBubble && BubbleArm.isArmed(context) && isShowing()

    fun resetToIdle(settings: Settings) {
        bubble?.applySettings(settings)
        bubble?.setState(level = 0f, elapsedMs = 0L, speaking = false, active = false)
    }

    fun requestQuickStart() {
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                putExtra(MainActivity.ACTION_QUICK_START, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) { }
    }

    fun onState(state: DubUiState) {
        val view = bubble ?: return
        view.setState(
            level = state.level,
            elapsedMs = state.elapsedMs,
            speaking = state.speaking,
            active = state.isActive
        )
    }
}

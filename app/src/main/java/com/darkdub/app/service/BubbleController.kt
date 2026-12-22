package com.darkdub.app.service

import android.content.Context
import android.content.Intent
import com.darkdub.app.MainActivity
import com.darkdub.app.core.Settings
import com.darkdub.app.overlay.BubbleArm
import com.darkdub.app.overlay.BubbleView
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
            val created = OverlayBubble(context, onTapAction) {
                BubbleArm.disarm(context)
                hide()
                onDismissedWhileIdle()
            }
            if (created.canShow()) {
                created.applySettings(settings)
                created.show()
                created.setMode(if (live) BubbleView.Mode.LIVE else BubbleView.Mode.IDLE)
                bubble = created
            }
        } else {
            if (!existing.isShowing()) {
                existing.show()
            }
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

    fun isShowing(): Boolean = bubble?.isShowing() == true

    fun keepAlive(settings: Settings): Boolean =
        settings.showBubble && settings.keepBubble &&
            BubbleArm.isArmed(context) && bubble?.isShowing() == true

    fun requestQuickStart() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            putExtra(EXTRA_QUICK_START, true)
            flags = 805437440
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
        }
    }

    fun resetToIdle(settings: Settings) {
        bubble?.applySettings(settings)
        bubble?.setLevel(0f)
        bubble?.setElapsed(0L)
        bubble?.setMode(BubbleView.Mode.IDLE)
    }

    fun setMode(mode: BubbleView.Mode) {
        bubble?.setMode(mode)
    }

    fun setLevel(level: Float) {
        bubble?.setLevel(level)
    }

    fun setElapsed(elapsedMs: Long) {
        bubble?.setElapsed(elapsedMs)
    }

    fun setSpeaking(speaking: Boolean) {
        bubble?.setSpeaking(speaking)
        if (!speaking) {
            bubble?.setLevel(0f)
        }
    }

    companion object {
        const val EXTRA_QUICK_START = "com.aistudio.aigoldenlivedub.QUICK_START"
    }
}

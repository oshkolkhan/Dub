package com.qwaicode.dobleparsi.service

import android.content.Context
import com.qwaicode.dobleparsi.core.Settings
import com.qwaicode.dobleparsi.overlay.OverlayBubble

class BubbleController(context: Context) {
    val bubble = OverlayBubble(context)
    private var settings: Settings = Settings()

    var onTap: (() -> Unit)? = null
        set(value) {
            field = value
            bubble.onTap = value
        }

    fun applySettings(newSettings: Settings) {
        settings = newSettings
        bubble.applySettings(newSettings)
    }

    fun onState(state: DubUiState) {
        if (!bubble.isShowing) return
        bubble.setState(
            level = state.level,
            elapsedMs = state.elapsedMs,
            speaking = state.speaking,
            active = state.isActive
        )
    }

    fun hide() = bubble.hide()
    fun show() {
        if (settings.showBubble) bubble.show()
    }
}

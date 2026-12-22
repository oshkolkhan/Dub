package com.qwaicode.dobleparsi.audio

import android.content.Context
import android.media.AudioManager
import com.qwaicode.dobleparsi.core.Settings
import kotlin.math.roundToInt

class DuckController(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var savedVolume: Int = -1
    @Volatile private var appliedDuck = false

    fun begin() {
        savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        appliedDuck = false
    }

    fun apply(settings: Settings, speaking: Boolean) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (speaking && settings.livePlayback) {
            val target = when {
                settings.originalMuted -> 0
                settings.originalVolume >= 0f -> (max * settings.originalVolume).roundToInt()
                else -> savedVolume.takeIf { it >= 0 } ?: audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            }
            if (target >= 0 && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
                try { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) } catch (e: Exception) { }
            }
            appliedDuck = true
        } else if (appliedDuck) {
            restore()
        }
    }

    fun refreshSaved() {
        if (!appliedDuck) {
            savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
    }

    fun restore() {
        if (savedVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
            } catch (e: Exception) { }
        }
        appliedDuck = false
    }

    fun release() = restore()
}

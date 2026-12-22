package com.darkdub.app.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock

/**
 * Listens for system volume changes on the music stream so physical
 * volume-key presses can drive the dub volume (instead of the original),
 * and external volume changes can be reverted by enforcement.
 */
class VolumeKeyBridge(
    context: Context,
    private val handler: Handler,
    private val onMusicChanged: (prev: Int, newValue: Int) -> Unit
) {
    private val appContext: Context = context.applicationContext
    @Volatile private var armedAt: Long = 0L
    @Volatile private var registered: Boolean = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            if (intent.action != ACTION_VOLUME_CHANGED) return
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream != AudioManager.STREAM_MUSIC) return
            if (SystemClock.elapsedRealtime() - armedAt < 400) return
            val value = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
            val prev = intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, -1)
            if (value >= 0) {
                onMusicChanged(prev, value)
            }
        }
    }

    fun start() {
        if (registered) return
        armedAt = SystemClock.elapsedRealtime()
        registered = try {
            val filter = IntentFilter(ACTION_VOLUME_CHANGED)
            if (Build.VERSION.SDK_INT >= 26) {
                appContext.registerReceiver(receiver, filter, null, handler)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(receiver, filter)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        try {
            appContext.unregisterReceiver(receiver)
        } catch (e: Exception) {
        }
    }

    companion object {
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREV_VOLUME_STREAM_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"

        fun isKeyPress(prev: Int, newValue: Int, expected: Int): Boolean {
            if (newValue < 0 || newValue == expected) return false
            val base = if (prev < 0) expected else prev
            if (base < 0) return false
            val diff = kotlin.math.abs(newValue - base)
            return diff in 1..2
        }
    }
}

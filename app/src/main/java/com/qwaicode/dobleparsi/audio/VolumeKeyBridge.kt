package com.qwaicode.dobleparsi.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager

class VolumeKeyBridge(
    private val context: Context,
    private val onVolumeChanged: (streamType: Int, volumeIndex: Int, maxVolume: Int) -> Unit
) {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra("android.media.VOLUME_STREAM_TYPE", -1)
            val volume = intent.getIntExtra("android.media.VOLUME_INDEX", -1)
            if (stream == AudioManager.STREAM_MUSIC && volume >= 0) {
                val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                onVolumeChanged(stream, volume, max)
            }
        }
    }

    fun register() {
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        try {
            context.applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } catch (e: Exception) {
            try { context.applicationContext.registerReceiver(receiver, filter) } catch (ignored: Exception) { }
        }
    }

    fun unregister() {
        try { context.applicationContext.unregisterReceiver(receiver) } catch (e: Exception) { }
    }
}

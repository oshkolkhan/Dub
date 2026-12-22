package com.qwaicode.dobleparsi.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager

object AudioRoute {
    const val SPEAKER = "speaker"
    const val WIRED = "wired"
    const val BLUETOOTH = "bluetooth"
    const val HEADSET_MIC = "headset_mic"

    fun current(context: Context): String {
        val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return try {
            val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            deviceKind(devices)
        } catch (e: Exception) {
            SPEAKER
        }
    }

    fun deviceKind(devices: Array<AudioDeviceInfo>): String {
        devices.forEach { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> return BLUETOOTH
            }
        }
        devices.forEach { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET -> return WIRED
            }
        }
        return SPEAKER
    }

    fun watch(context: Context, callback: (String) -> Unit): AudioDeviceCallback {
        val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                callback(current(context))
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                callback(current(context))
            }
        }
        try { manager.registerAudioDeviceCallback(deviceCallback, null) } catch (e: Exception) { }
        callback(current(context))
        return deviceCallback
    }

    fun unwatch(context: Context, callback: AudioDeviceCallback) {
        val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try { manager.unregisterAudioDeviceCallback(callback) } catch (e: Exception) { }
    }
}

package com.darkdub.app.audio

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

    fun deviceKind(devices: Array<out AudioDeviceInfo>): String {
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

    /** Priority rank of an output device type; lower is more "personal". */
    fun rank(type: Int): Int = when (type) {
        AudioDeviceInfo.TYPE_HEARING_AID -> 0 // 23
        AudioDeviceInfo.TYPE_BLE_HEADSET -> 1 // 26
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 2 // 8
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> 3 // 4
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 4 // 3
        AudioDeviceInfo.TYPE_USB_HEADSET -> 5 // 22
        AudioDeviceInfo.TYPE_USB_DEVICE -> 6 // 11
        else -> Int.MAX_VALUE
    }

    fun isPersonal(device: AudioDeviceInfo?): Boolean =
        device != null && rank(device.type) != Int.MAX_VALUE

    fun key(device: AudioDeviceInfo?): String = when (device?.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE -> "usb"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "a2dp"
        AudioDeviceInfo.TYPE_HEARING_AID -> "hearing"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble"
        else -> "speaker"
    }

    /** Best-ranked non-speaker output, or null when only the loudspeaker is present. */
    fun personalOutput(manager: AudioManager): AudioDeviceInfo? {
        val devices = try {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (e: Exception) {
            return null
        }
        var best: AudioDeviceInfo? = null
        var bestRank = Int.MAX_VALUE
        for (device in devices) {
            val r = rank(device.type)
            if (r < bestRank) {
                best = device
                bestRank = r
            }
        }
        return best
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

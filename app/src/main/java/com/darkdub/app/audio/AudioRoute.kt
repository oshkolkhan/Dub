package com.darkdub.app.audio

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler

object AudioRoute {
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

    fun watch(manager: AudioManager, handler: Handler, callback: () -> Unit): AudioDeviceCallback {
        val fire = Runnable { callback() }
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.isNotEmpty()) {
                    handler.removeCallbacks(fire)
                    handler.postDelayed(fire, 600)
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.isNotEmpty()) {
                    handler.removeCallbacks(fire)
                    handler.postDelayed(fire, 600)
                }
            }
        }
        manager.registerAudioDeviceCallback(deviceCallback, handler)
        return deviceCallback
    }
}

package com.darkdub.app.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlin.math.roundToInt

/**
 * Applies the user's "original audio" level by writing STREAM_MUSIC (and, on speakers,
 * STREAM_ALARM) volumes, remembering the pre-existing volumes per output route so they can
 * be restored on release. Mirrors the original app's OriginalVolume behaviour.
 */
class OriginalVolume(
    context: Context,
    private val onProblem: (VolumeProblem) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val saved = HashMap<String, VolumeLedgerEntry>()
    private var currentKey = "speaker"
    private var personal = false
    private var engaged = false
    private var lastMuted = false
    private var lastFraction = -1f
    private var expected = -1

    @Synchronized
    fun engage(device: AudioDeviceInfo?) {
        if (!engaged) {
            engaged = true
            saved.putAll(VolumeLedger.load(appContext))
            adopt(device)
        }
    }

    @Synchronized
    fun release() {
        if (engaged) {
            engaged = false
            expected = -1
            val entry = saved.remove(currentKey)
            if (entry != null) restore(entry)
            VolumeLedger.save(appContext, saved)
            saved.clear()
        }
    }

    @Synchronized
    fun apply(muted: Boolean, fraction: Float) {
        lastMuted = muted
        lastFraction = fraction
        if (engaged) applyLocked()
    }

    fun currentFraction(): Float {
        var max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max < 1) max = 1
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max.toFloat()
    }

    /** Stream the dub plays on: ALARM on speakers (so volume keys work), VOICE_CALL on headsets. */
    fun dubStream(): Int =
        if (!personal) AudioManager.STREAM_ALARM else AudioManager.STREAM_VOICE_CALL

    fun expectedMusic(): Int = expected

    @Synchronized
    fun enforce(): Boolean {
        if (engaged && expected >= 0) {
            val current = try {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            } catch (e: Exception) {
                expected
            }
            if (current != expected) {
                applyLocked()
                return true
            }
        }
        return false
    }

    @Synchronized
    fun onRouteChanged(device: AudioDeviceInfo?) {
        if (engaged) {
            adopt(device)
            applyLocked()
        }
    }

    @Synchronized
    fun stepDub(direction: Int) {
        if (engaged && direction != 0) {
            try {
                audioManager.adjustStreamVolume(
                    dubStream(),
                    if (direction < 0) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE,
                    1
                )
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    private fun adopt(device: AudioDeviceInfo?) {
        currentKey = AudioRoute.key(device)
        personal = AudioRoute.isPersonal(device)
        var entry = saved[currentKey]
        if (entry == null) {
            entry = VolumeLedgerEntry(music = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
            saved[currentKey] = entry
        }
        if (!personal) {
            if (entry.alarm < 0) {
                entry.alarm = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            }
            var target = (audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 0.8f).roundToInt()
            if (target < 1) target = 1
            if (audioManager.getStreamVolume(AudioManager.STREAM_ALARM) < target) {
                set(AudioManager.STREAM_ALARM, target, false)
            }
        } else {
            var voiceMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            if (voiceMax < 1) voiceMax = 1
            if (entry.voice < 0) {
                entry.voice = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            }
            var musicMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (musicMax < 1) musicMax = 1
            val scaled = (entry.music.toFloat() / musicMax.toFloat() * voiceMax.toFloat()).roundToInt()
            val minimum = maxOf(1, (0.3f * voiceMax.toFloat()).roundToInt())
            set(AudioManager.STREAM_VOICE_CALL, scaled.coerceIn(minimum, voiceMax), false)
        }
        VolumeLedger.save(appContext, saved)
    }

    private fun applyLocked() {
        var max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max < 1) max = 1
        val savedMusic = saved[currentKey]?.music ?: audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        var target = 0
        if (!lastMuted) {
            target = if (lastFraction >= 0f) {
                (lastFraction.coerceIn(0f, 1f) * max.toFloat()).roundToInt()
            } else {
                savedMusic.coerceIn(0, max)
            }
        }
        expected = target
        if (set(AudioManager.STREAM_MUSIC, target, lastMuted)) {
            expected = try {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            } catch (e: Exception) {
                target
            }
        }
    }

    private fun restore(entry: VolumeLedgerEntry) {
        if (entry.music >= 0) set(AudioManager.STREAM_MUSIC, entry.music, false)
        if (entry.alarm >= 0) set(AudioManager.STREAM_ALARM, entry.alarm, false)
        if (entry.voice >= 0) set(AudioManager.STREAM_VOICE_CALL, entry.voice, false)
    }

    private fun set(stream: Int, value: Int, notifyProblem: Boolean): Boolean {
        if (!audioManager.isVolumeFixed) {
            var min = try {
                audioManager.getStreamMinVolume(stream)
            } catch (e: Exception) {
                0
            }
            var max = try {
                audioManager.getStreamMaxVolume(stream)
            } catch (e: Exception) {
                value
            }
            if (max < min) max = min
            val clamped = value.coerceIn(min, max)
            var attempts = 0
            while (attempts < 2) {
                try {
                    audioManager.setStreamVolume(stream, clamped, 0)
                    val now = try {
                        audioManager.getStreamVolume(stream)
                    } catch (e: Exception) {
                        clamped
                    }
                    if (now == clamped) return true
                    attempts++
                } catch (e: SecurityException) {
                    if (notifyProblem) onProblem(VolumeProblem.NOT_ALLOWED)
                    return false
                } catch (e: Throwable) {
                    if (notifyProblem) onProblem(VolumeProblem.NOT_APPLIED)
                    return false
                }
            }
            if (notifyProblem) onProblem(VolumeProblem.NOT_APPLIED)
            return false
        }
        if (notifyProblem) onProblem(VolumeProblem.FIXED_VOLUME)
        return false
    }
}

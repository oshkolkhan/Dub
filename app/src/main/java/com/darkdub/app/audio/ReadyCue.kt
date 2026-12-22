package com.darkdub.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * "Ready" cue played when the model connection becomes live: a short studio chime,
 * plus (in screen-capture mode) a spoken confirmation via TTS.
 * Mirrors the original app's ReadyCue.
 */
class ReadyCue(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var released = false
    @Volatile private var ttsReady = false
    private var tts: TextToSpeech? = null

    fun warmUp() {
        if (!released && tts == null) {
            try {
                val created = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                    }
                }
                tts = created
            } catch (e: Exception) {
                // TTS unavailable; the chime still plays.
            }
        }
    }

    fun announce(uiLang: String, text: String, isMic: Boolean) {
        if (released) return
        Thread({
            playStudioChime()
            if (!released && !isMic) {
                val engine = tts
                if (ttsReady && engine != null && text.isNotBlank()) {
                    try {
                        val locale = try {
                            Locale.forLanguageTag(uiLang)
                        } catch (e: Exception) {
                            Locale.US
                        }
                        if (engine.isLanguageAvailable(locale) >= 0) {
                            engine.setLanguage(locale)
                            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "darkdub_ready")
                        }
                    } catch (e: Exception) {
                        // ignore cue failures
                    }
                }
            }
        }, "darkdub-ready-cue").apply {
            isDaemon = true
            start()
        }
    }

    fun release() {
        released = true
        ttsReady = false
        val engine = tts
        tts = null
        if (engine != null) {
            try {
                engine.stop()
                engine.shutdown()
            } catch (e: Exception) {
            }
        }
    }

    private fun cueAttributes(isMic: Boolean): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(11)
            .setContentType(
                if (!isMic) AudioAttributes.CONTENT_TYPE_SONIFICATION
                else AudioAttributes.CONTENT_TYPE_SPEECH
            )
            .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_POLICY_ALL)
            .build()

    private fun playStudioChime() {
        val rate = 24000
        val perTone = (0.18 * rate).toInt()
        if (perTone <= 0) return
        val frequencies = doubleArrayOf(880.0, 1174.66)
        val samples = ShortArray(perTone * 2)
        val factorA = java.lang.Float.intBitsToFloat(1049582633)
        val factorB = java.lang.Float.intBitsToFloat(1191181824)
        for (tone in frequencies.indices) {
            val freq = frequencies[tone]
            for (i in 0 until perTone) {
                val carrier = sin(2.0 * PI * freq * i.toDouble() / rate)
                val envelope = sin(PI * i.toDouble() / perTone.toDouble())
                val value = (carrier * envelope).toFloat() * factorA * factorB
                samples[tone * perTone + i] =
                    value.toInt().coerceIn(-32767, 32767).toShort()
            }
        }
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(cueAttributes(false))
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(perTone * 4)
                .build()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            track.write(samples, 0, samples.size)
            track.play()
            try {
                Thread.sleep(210)
            } catch (e: InterruptedException) {
            }
        } catch (e: Exception) {
            return
        }
        try {
            track.stop()
        } catch (e: Exception) {
        }
        try {
            track.release()
        } catch (e: Exception) {
        }
    }
}

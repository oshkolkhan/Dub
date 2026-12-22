package com.qwaicode.dobleparsi.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

object ReadyCue {
    fun playToneCue() {
        Thread {
            val rate = 24000
            val frequencies = doubleArrayOf(880.0, 1174.66)
            val durationsMs = intArrayOf(180, 240)
            val track = try {
                val minBuffer = AudioTrack.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, rate))
                    .build()
            } catch (e: Exception) {
                null
            } ?: return@Thread
            try {
                track.play()
                frequencies.forEachIndexed { index, freq ->
                    val frames = (rate * durationsMs[index] / 1000).coerceAtLeast(1)
                    val samples = ShortArray(frames)
                    for (i in 0 until frames) {
                        val t = i.toDouble() / rate
                        val envelope = sin(PI * i.toDouble() / frames)
                        val value = sin(2.0 * PI * freq * t) * envelope * 0.55
                        samples[i] = (value * 32767).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    val bytes = Pcm.shortsToBytes(samples)
                    track.write(bytes, 0, bytes.size)
                    if (index == 0) {
                        try { Thread.sleep(40) } catch (e: Exception) { }
                    }
                }
                try { Thread.sleep(210) } catch (e: Exception) { }
            } catch (e: Exception) {
                // ignore cue failures
            } finally {
                try { track.stop() } catch (e: Exception) { }
                try { track.release() } catch (e: Exception) { }
            }
        }.apply { isDaemon = true; name = "ReadyCue"; start() }
    }

    fun speakReady(context: android.content.Context, text: String) {
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                try {
                    tts?.language = Locale.US
                    tts?.setSpeechRate(1.05f)
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ready-cue")
                } catch (e: Exception) { }
            }
        }
    }
}

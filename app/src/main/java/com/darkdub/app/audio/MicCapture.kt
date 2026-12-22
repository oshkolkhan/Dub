package com.darkdub.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.max

class MicCapture {
    @Volatile var sampleRate: Int = 16000
        private set
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private fun build(source: Int, rate: Int): AudioRecord {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val minBuffer = AudioRecord.getMinBufferSize(rate, channel, AudioFormat.ENCODING_PCM_16BIT)
        val bufferSize = max(minBuffer * 4, (rate / 5) * 2)
        return AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(channel)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun start(onPcm16k: (ByteArray) -> Unit, onLevel: (Float) -> Unit = {}) {
        stop()
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        )
        val rates = intArrayOf(16000, 48000, 44100)
        var chosen: AudioRecord? = null
        var chosenRate = 16000
        outer@ for (source in sources) {
            for (rate in rates) {
                try {
                    val candidate = build(source, rate)
                    if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                        chosen = candidate
                        chosenRate = rate
                        break@outer
                    }
                    candidate.release()
                } catch (e: Exception) {
                    // try next combination
                }
            }
        }
        val recorder = chosen ?: throw IllegalStateException("Microphone unavailable")
        sampleRate = chosenRate
        record = recorder
        running = true
        thread = Thread {
            val resampler = if (chosenRate != 16000) SincResampler(chosenRate, 16000) else null
            val frames = max(1, chosenRate / 50)
            val buffer = ShortArray(frames)
            try { recorder.startRecording() } catch (e: Exception) { }
            while (running) {
                val read = try { recorder.read(buffer, 0, buffer.size) } catch (e: Exception) { -1 }
                if (read <= 0) {
                    try { Thread.sleep(10) } catch (e: Exception) { }
                    continue
                }
                val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)
                onLevel(Pcm.level(chunk))
                val converted = resampler?.process(chunk) ?: chunk
                onPcm16k(Pcm.shortsToBytes(converted))
            }
        }.apply { isDaemon = true; name = "MicCapture"; priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        try { record?.stop() } catch (e: Exception) { }
        try { record?.release() } catch (e: Exception) { }
        record = null
        thread = null
    }
}

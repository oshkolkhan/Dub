package com.darkdub.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process

class PlaybackCapture(private val projection: MediaProjection) {
    @Volatile var sampleRate: Int = 48000
        private set
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private fun build(rate: Int, channelMask: Int): AudioRecord {
        val config = android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(1)
            .addMatchingUsage(14)
            .addMatchingUsage(0)
            .excludeUid(Process.myUid())
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(rate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(channelMask)
            .build()
        return AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuffer * 4)
            .setAudioPlaybackCaptureConfig(config)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun start(onPcm16k: (ByteArray) -> Unit, onLevel: (Float) -> Unit = {}) {
        stop()
        val tries = listOf(
            48000 to AudioFormat.CHANNEL_IN_STEREO,
            48000 to AudioFormat.CHANNEL_IN_MONO,
            44100 to AudioFormat.CHANNEL_IN_STEREO,
            44100 to AudioFormat.CHANNEL_IN_MONO,
            16000 to AudioFormat.CHANNEL_IN_MONO
        )
        var chosen: AudioRecord? = null
        var chosenRate = 48000
        var chosenChannels = 2
        for ((rate, mask) in tries) {
            try {
                val candidate = build(rate, mask)
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    chosen = candidate
                    chosenRate = rate
                    chosenChannels = if (mask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
                    break
                }
                candidate.release()
            } catch (e: Exception) {
                // try next format
            }
        }
        val recorder = chosen ?: throw IllegalStateException("Playback capture unavailable")
        sampleRate = chosenRate
        record = recorder
        running = true
        thread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val resampler = if (chosenRate != 16000) SincResampler(chosenRate, 16000) else null
            val frames = maxOf(1, chosenRate / 50) * chosenChannels
            val buffer = ShortArray(frames)
            try { recorder.startRecording() } catch (e: Exception) { }
            while (running) {
                val read = try { recorder.read(buffer, 0, buffer.size) } catch (e: Exception) { -1 }
                if (read <= 0) {
                    try { Thread.sleep(10) } catch (e: Exception) { }
                    continue
                }
                onLevel(Pcm.level(buffer.copyOf(read)))
                val mono = if (chosenChannels == 2) {
                    val count = read / 2
                    ShortArray(count) { i -> ((buffer[i * 2].toInt() + buffer[i * 2 + 1].toInt()) / 2).toShort() }
                } else {
                    buffer.copyOf(read)
                }
                val converted = resampler?.process(mono) ?: mono
                onPcm16k(Pcm.shortsToBytes(converted))
            }
        }.apply { isDaemon = true; name = "PlaybackCapture"; start() }
    }

    fun stop() {
        running = false
        try { record?.stop() } catch (e: Exception) { }
        try { record?.release() } catch (e: Exception) { }
        record = null
        thread = null
    }
}

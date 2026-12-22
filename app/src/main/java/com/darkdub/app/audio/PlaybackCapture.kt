package com.darkdub.app.audio

import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log

class PlaybackCapture(private val projection: MediaProjection) {
    @Volatile var sampleRate: Int = 48000
        private set
    @Volatile var channels: Int = 1
        private set
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private fun build(rate: Int, channelMask: Int): AudioRecord? {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(1)
            .addMatchingUsage(14)
            .addMatchingUsage(0)
            .excludeUid(Process.myUid())
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(channelMask)
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(
            rate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val built = try {
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuffer * 4)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (e: Exception) {
            Log.w("PlaybackCapture", "build failed at $rate/$channelMask: ${e.message}")
            return null
        }
        if (built.state != AudioRecord.STATE_INITIALIZED) {
            built.release()
            return null
        }
        return built
    }

    fun start(onFloats: (FloatArray, Int) -> Unit): Boolean {
        if (running) return true
        val tries = listOf(
            48000 to AudioFormat.CHANNEL_IN_STEREO,
            48000 to AudioFormat.CHANNEL_IN_MONO,
            44100 to AudioFormat.CHANNEL_IN_STEREO,
            44100 to AudioFormat.CHANNEL_IN_MONO,
            16000 to AudioFormat.CHANNEL_IN_MONO
        )
        for ((rate, mask) in tries) {
            val candidate = build(rate, mask) ?: continue
            sampleRate = rate
            channels = if (mask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
            record = candidate
            running = true
            candidate.startRecording()
            val frames = sampleRate / 50
            val shorts = ShortArray(channels * frames)
            val floats = FloatArray(frames)
            thread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                try {
                    while (running) {
                        val read = candidate.read(shorts, 0, shorts.size)
                        if (read > 0) {
                            val frameCount = read / channels
                            if (channels != 1) {
                                var s = 0
                                for (i in 0 until frameCount) {
                                    floats[i] = ((shorts[s].toFloat() + shorts[s + 1].toFloat()) * 0.5f) / 32768f
                                    s += 2
                                }
                            } else {
                                for (i in 0 until frameCount) {
                                    floats[i] = shorts[i] / 32768f
                                }
                            }
                            onFloats(floats, frameCount)
                        } else if (read == AudioRecord.ERROR_DEAD_OBJECT ||
                            read == AudioRecord.ERROR_INVALID_OPERATION
                        ) {
                            break
                        }
                    }
                } catch (e: Exception) {
                }
            }, "playback-capture").apply {
                priority = 10
                start()
            }
            return true
        }
        return false
    }

    fun stop() {
        running = false
        try {
            thread?.join(500)
        } catch (e: InterruptedException) {
        }
        thread = null
        val current = record
        record = null
        try {
            current?.stop()
        } catch (e: Exception) {
        }
        try {
            current?.release()
        } catch (e: Exception) {
        }
    }
}

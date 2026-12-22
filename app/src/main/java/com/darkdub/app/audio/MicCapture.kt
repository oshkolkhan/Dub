package com.darkdub.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log

class MicCapture {
    @Volatile var sampleRate: Int = 0
        private set
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private fun build(source: Int, rate: Int): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val built = try {
            AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer * 4, (rate / 5) * 2))
                .build()
        } catch (e: Exception) {
            Log.w("MicCapture", "build failed ($source/$rate): ${e.message}")
            null
        }
        if (built == null || built.state != AudioRecord.STATE_INITIALIZED) {
            try {
                built?.release()
            } catch (e: Exception) {
            }
            return null
        }
        return built
    }

    @SuppressLint("MissingPermission")
    fun start(
        onFloats: (FloatArray, Int) -> Unit,
        onError: (() -> Unit)? = null
    ): Boolean {
        if (running) return true
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        )
        val rates = intArrayOf(16000, 48000, 44100)
        for (source in sources) {
            for (rate in rates) {
                val candidate = build(source, rate) ?: continue
                val started = try {
                    candidate.startRecording()
                    candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING
                } catch (e: Exception) {
                    Log.w("MicCapture", "startRecording failed ($source/$rate)")
                    try {
                        candidate.release()
                    } catch (ignored: Exception) {
                    }
                    false
                }
                if (!started) {
                    try {
                        candidate.release()
                    } catch (e: Exception) {
                    }
                    continue
                }
                sampleRate = rate
                record = candidate
                running = true
                val frames = maxOf(1, sampleRate / 50)
                val shorts = ShortArray(frames)
                val floats = FloatArray(frames)
                thread = Thread({
                    Process.setThreadPriority(PROCESS_PRIORITY_URGENT_AUDIO)
                    var retries = 0
                    while (running) {
                        val read = try {
                            candidate.read(shorts, 0, shorts.size)
                        } catch (e: Exception) {
                            if (running) onError?.invoke()
                            break
                        }
                        if (read > 0) {
                            retries = 0
                            for (i in 0 until read) {
                                floats[i] = shorts[i] / 32768f
                            }
                            onFloats(floats, read)
                        } else if (read == AudioRecord.ERROR_DEAD_OBJECT ||
                            read == AudioRecord.ERROR_INVALID_OPERATION
                        ) {
                            if (running) onError?.invoke()
                            break
                        } else {
                            retries++
                            if (retries < 20) {
                                try {
                                    Thread.sleep(10)
                                } catch (e: InterruptedException) {
                                }
                                while (!running) {
                                }
                            } else {
                                if (running) onError?.invoke()
                                break
                            }
                        }
                    }
                }, "mic-capture").apply {
                    priority = 10
                    start()
                }
                return true
            }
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

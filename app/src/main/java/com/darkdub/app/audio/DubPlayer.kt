package com.darkdub.app.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.min

/**
 * Float ring-buffer dub player (mirrors the original app's DubPlayer):
 * pushed float frames are written to an AudioTrack from a dedicated high-priority thread,
 * with an adaptive prebuffer, fade-in/out ramps and a soft limiter.
 *
 * On speakers in APP_AUDIO mode the caller passes speaker usage USAGE_ALARM (4) so the dub
 * follows the alarm stream volume; on headsets USAGE_VOICE_COMMUNICATION (2) is used.
 */
class DubPlayer(
    private val sampleRate: Int = 48000,
    prebufferMs: Int = 180,
    maxBufferMs: Int = 9000,
    fadeMs: Int = 2,
    private val speakerUsage: Int = AudioAttributes.USAGE_ALARM,
    private val headsetUsage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION,
    private val onActiveChanged: ((Boolean) -> Unit)? = null,
    private val onPlayed: ((FloatArray, Int) -> Unit)? = null
) {
    private val ring = FloatRingBuffer(524288)
    private val prebufferFrames = maxOf(64, prebufferMs * sampleRate / 1000)
    private val maxAdaptivePrebufferFrames = maxOf(prebufferFrames, sampleRate * 200 / 1000)
    private val adaptiveStepFrames = maxOf(64, sampleRate * 50 / 1000)
    @Volatile private var activePrebufferFrames = prebufferFrames
    private val maxFrames = minOf(524287, maxBufferMs * sampleRate / 1000)
    private val fadeFrames = maxOf(8, fadeMs * sampleRate / 1000)
    private val rampStep = 1f / fadeFrames.toFloat()
    private val blockFrames = maxOf(1, sampleRate / 50)

    private val trackLock = Any()
    @Volatile private var volume = 1f
    @Volatile private var running = false
    @Volatile private var streaming = false
    @Volatile private var draining = false
    @Volatile private var gain = 0f
    private var lastStarvedNs = 0L
    @Volatile private var active = false
    @Volatile private var track: AudioTrack? = null
    @Volatile private var route: AudioDeviceInfo? = null
    private var thread: Thread? = null

    @Volatile var droppedFrames: Long = 0
        private set
    @Volatile var totalPlayedFrames: Long = 0
        private set

    val isSpeaking: Boolean get() = active
    val isDrained: Boolean get() = ring.available() == 0 && !streaming

    fun bufferedMs(): Long =
        ring.available().toLong() * 1000L / maxOf(1, sampleRate).toLong()

    fun start(device: AudioDeviceInfo? = null) {
        if (running) return
        synchronized(trackLock) {
            route = device
            track = createTrack(device)
        }
        running = true
        thread = Thread({ loop() }, "dub-player").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        try {
            thread?.join(500)
        } catch (e: Exception) {
        }
        thread = null
        synchronized(trackLock) {
            releaseTrack(track)
            track = null
        }
        setActive(false)
    }

    fun release() = stop()

    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        synchronized(trackLock) {
            try {
                track?.setVolume(volume)
            } catch (e: Exception) {
            }
        }
    }

    fun setRoute(device: AudioDeviceInfo?) {
        synchronized(trackLock) {
            if (running) {
                val oldRoute = route
                val oldTrack = track
                val sameDevice = oldRoute?.id == device?.id &&
                    (oldRoute != null || device == null)
                if (!sameDevice || oldTrack == null) {
                    val created = try {
                        createTrack(device)
                    } catch (e: Exception) {
                        return
                    }
                    route = device
                    track = created
                    releaseTrack(oldTrack)
                }
            } else {
                route = device
            }
        }
    }

    fun push(samples: FloatArray, count: Int = samples.size) {
        droppedFrames += ring.write(samples, count, maxFrames).toLong()
    }

    fun pushSilence(ms: Int) {
        if (ms <= 0) return
        var frames = ms * sampleRate / 1000
        if (frames <= 0) return
        val chunkSize = min(frames, 32768)
        val zeros = FloatArray(chunkSize)
        while (frames > 0) {
            val n = min(frames, chunkSize)
            ring.write(zeros, n, maxFrames)
            frames -= n
        }
    }

    fun reset() {
        ring.clear()
        streaming = false
        gain = 0f
        activePrebufferFrames = prebufferFrames
        lastStarvedNs = 0L
    }

    fun flush() = reset()

    fun drain() {
        draining = true
    }

    private fun setActive(value: Boolean) {
        if (active != value) {
            active = value
            try {
                onActiveChanged?.invoke(value)
            } catch (e: Exception) {
            }
        }
    }

    private fun createTrack(device: AudioDeviceInfo?): AudioTrack {
        val personal = AudioRoute.isPersonal(device)
        val attributes = AudioAttributes.Builder()
            .setUsage(if (!personal) speakerUsage else headsetUsage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_POLICY_ALL)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val desired = maxOf(minBuffer, blockFrames * 8)
        val built = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(desired * 2, (sampleRate / 10) * 2))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (personal) {
            try {
                built.setPreferredDevice(device)
            } catch (e: Exception) {
            }
        }
        built.setVolume(volume)
        built.play()
        return built
    }

    private fun releaseTrack(t: AudioTrack?) {
        if (t == null) return
        try {
            t.pause()
        } catch (e: Exception) {
        }
        try {
            t.flush()
        } catch (e: Exception) {
        }
        try {
            t.stop()
        } catch (e: Exception) {
        }
        try {
            t.release()
        } catch (e: Exception) {
        }
    }

    private fun loop() {
        val floats = FloatArray(blockFrames)
        val shorts = ShortArray(blockFrames)
        while (running) {
            if (!streaming) {
                if (lastStarvedNs > 0 && !draining && ring.available() > 0) {
                    val starvedMs = (System.nanoTime() - lastStarvedNs) / 1_000_000L
                    if (starvedMs < 1 || starvedMs >= 501) {
                        if (starvedMs > 1800) activePrebufferFrames = prebufferFrames
                    } else {
                        activePrebufferFrames =
                            minOf(maxAdaptivePrebufferFrames, activePrebufferFrames + adaptiveStepFrames)
                    }
                    lastStarvedNs = 0L
                }
                if (ring.available() < activePrebufferFrames &&
                    (!draining || ring.available() <= 0)
                ) {
                    setActive(ring.available() > 0)
                    try {
                        Thread.sleep(5)
                    } catch (e: InterruptedException) {
                        break
                    }
                    continue
                } else {
                    streaming = true
                    gain = 0f
                }
            }
            val n = minOf(blockFrames, ring.available())
            if (n > 0) {
                ring.read(floats, n)
                val tailFade = n < blockFrames
                var i = 0
                while (i < n) {
                    var g = gain + rampStep
                    if (g > 1f) g = 1f
                    if (tailFade) {
                        val remaining = (n - i).toFloat() / fadeFrames.toFloat()
                        if (remaining < g) g = remaining
                    }
                    gain = g
                    floats[i] = floats[i] * g
                    i++
                }
                Pcm.softLimitInPlace(floats, n)
                try {
                    onPlayed?.invoke(floats, n)
                } catch (e: Exception) {
                }
                Pcm.floatToShort(floats, n, shorts)
                val current = synchronized(trackLock) { track }
                var written = -1
                try {
                    written = current?.write(shorts, 0, n) ?: -1
                } catch (e: Exception) {
                    written = -1
                }
                if (written >= 0) {
                    if (written > 0) totalPlayedFrames += n.toLong()
                    setActive(true)
                    if (tailFade) {
                        streaming = false
                        gain = 0f
                        lastStarvedNs = System.nanoTime()
                    }
                } else {
                    if (!running) break
                    try {
                        Thread.sleep(5)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
            } else {
                streaming = false
                gain = 0f
                lastStarvedNs = System.nanoTime()
                setActive(false)
            }
        }
    }
}

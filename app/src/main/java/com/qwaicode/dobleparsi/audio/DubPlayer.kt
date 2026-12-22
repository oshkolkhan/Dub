package com.qwaicode.dobleparsi.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class DubPlayer {
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    private data class Chunk(val pcm: ByteArray, val sampleRate: Int, val gain: Float, val dueAtMs: Long)

    private val queue = LinkedBlockingQueue<Chunk>()
    private var track: AudioTrack? = null
    private var trackRate: Int = 0
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile var lastWriteAtMs: Long = 0L
        private set
    @Volatile private var speakingState = false

    val isSpeaking: Boolean
        get() = System.currentTimeMillis() - lastWriteAtMs < 600L && lastWriteAtMs > 0L

    private fun ensureThread() {
        if (thread != null) return
        running = true
        thread = Thread {
            while (running) {
                val chunk = try {
                    queue.poll(100, TimeUnit.MILLISECONDS)
                } catch (e: Exception) {
                    null
                } ?: continue
                val wait = chunk.dueAtMs - System.currentTimeMillis()
                if (wait > 0) {
                    try { Thread.sleep(wait.coerceAtMost(2000L)) } catch (e: Exception) { }
                }
                val player = ensureTrack(chunk.sampleRate) ?: continue
                val shorts = Pcm.applyGain(Pcm.bytesToShorts(chunk.pcm), chunk.gain)
                val bytes = Pcm.shortsToBytes(shorts)
                var offset = 0
                while (offset < bytes.size && running) {
                    val written = try {
                        player.write(bytes, offset, bytes.size - offset)
                    } catch (e: Exception) {
                        -1
                    }
                    if (written <= 0) break
                    offset += written
                    lastWriteAtMs = System.currentTimeMillis()
                    if (!speakingState) {
                        speakingState = true
                        onSpeakingChanged?.invoke(true)
                    }
                }
            }
        }.apply { isDaemon = true; name = "DubPlayer"; start() }
    }

    private fun ensureTrack(rate: Int): AudioTrack? {
        val existing = track
        if (existing != null && trackRate == rate && existing.playState != AudioTrack.PLAYSTATE_STOPPED) {
            return existing
        }
        try { existing?.stop() } catch (e: Exception) { }
        try { existing?.release() } catch (e: Exception) { }
        val minBuffer = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val created = AudioTrack.Builder()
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
            .setBufferSizeInBytes(maxOf(minBuffer * 2, rate / 5))
            .build()
        created.play()
        track = created
        trackRate = rate
        return created
    }

    fun enqueue(pcm: ByteArray, sampleRate: Int, gain: Float, syncDelayMs: Int = 0) {
        if (pcm.isEmpty()) return
        ensureThread()
        val due = System.currentTimeMillis() + syncDelayMs.coerceAtLeast(0)
        queue.offer(Chunk(pcm, sampleRate, gain, due))
        if (!speakingState) {
            speakingState = true
            onSpeakingChanged?.invoke(true)
        }
    }

    fun flush() {
        queue.clear()
        try { track?.flush() } catch (e: Exception) { }
    }

    fun updateSpeakingWatchdog() {
        val nowSpeaking = isSpeaking
        if (nowSpeaking != speakingState) {
            speakingState = nowSpeaking
            onSpeakingChanged?.invoke(nowSpeaking)
        }
    }

    fun release() {
        running = false
        queue.clear()
        try { track?.stop() } catch (e: Exception) { }
        try { track?.release() } catch (e: Exception) { }
        track = null
        thread = null
        speakingState = false
    }
}

package com.qwaicode.dobleparsi.record

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AacRecorder(
    private val outputFile: File,
    sampleRate: Int = 24000
) {
    private val rate = if (sampleRate <= 0) 48000 else sampleRate
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private val inputQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    @Volatile private var finishing = false
    private var thread: Thread? = null
    private var startTimeUs = 0L

    fun start() {
        outputFile.parentFile?.mkdirs()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        codec = encoder
        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        running = true
        startTimeUs = System.nanoTime() / 1000L
        thread = Thread {
            val info = MediaCodec.BufferInfo()
            while (running || inputQueue.isNotEmpty() || finishing) {
                drainOutput(encoder, info, false)
                val inputIndex = try {
                    encoder.dequeueInputBuffer(8000)
                } catch (e: Exception) {
                    -1
                }
                if (inputIndex >= 0) {
                    val chunk = inputQueue.poll(10, TimeUnit.MILLISECONDS)
                    val inputBuffer: ByteBuffer = encoder.getInputBuffer(inputIndex)!!
                    inputBuffer.clear()
                    if (chunk != null) {
                        val toWrite = minOf(chunk.size, inputBuffer.remaining())
                        inputBuffer.put(chunk, 0, toWrite)
                        encoder.queueInputBuffer(inputIndex, 0, toWrite, System.nanoTime() / 1000L - startTimeUs, 0)
                    } else if (finishing) {
                        encoder.queueInputBuffer(inputIndex, 0, 0, System.nanoTime() / 1000L - startTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        encoder.queueInputBuffer(inputIndex, 0, 0, System.nanoTime() / 1000L - startTimeUs, 0)
                    }
                }
                drainOutput(encoder, info, finishing)
                if (finishing && inputQueue.isEmpty()) break
            }
        }.apply { isDaemon = true; name = "AacRecorder"; start() }
    }

    private fun drainOutput(encoder: MediaCodec, info: MediaCodec.BufferInfo, endOfStream: Boolean) {
        val mux = muxer ?: return
        while (true) {
            val index = try {
                encoder.dequeueOutputBuffer(info, 0)
            } catch (e: Exception) {
                break
            }
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted) {
                    trackIndex = mux.addTrack(encoder.outputFormat)
                    mux.start()
                    muxerStarted = true
                }
            } else if (index >= 0) {
                val outputBuffer = encoder.getOutputBuffer(index)!!
                if (info.size > 0 && muxerStarted) {
                    outputBuffer.position(info.offset)
                    outputBuffer.limit(info.offset + info.size)
                    try { mux.writeSampleData(trackIndex, outputBuffer, info) } catch (e: Exception) { }
                }
                encoder.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else {
                break
            }
        }
        if (endOfStream) {
            // final drain already attempted above
        }
    }

    fun feed(pcm16: ByteArray) {
        if (pcm16.isEmpty()) return
        inputQueue.offer(pcm16.copyOf())
    }

    fun finish(): File {
        finishing = true
        try { thread?.join(4000L) } catch (e: Exception) { }
        running = false
        try { codec?.stop() } catch (e: Exception) { }
        try { codec?.release() } catch (e: Exception) { }
        codec = null
        try {
            if (muxerStarted) muxer?.stop()
        } catch (e: Exception) { }
        try { muxer?.release() } catch (e: Exception) { }
        muxer = null
        return outputFile
    }
}

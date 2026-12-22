package com.darkdub.app.record

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

class AacRecorder(
    descriptor: FileDescriptor,
    private val sampleRate: Int = 48000,
    bitrate: Int = 128000
) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType("audio/mp4a-latm")
    private val muxer: MediaMuxer = MediaMuxer(descriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val bufferInfo = MediaCodec.BufferInfo()
    private var trackIndex = -1
    private var muxing = false
    private var closed = false
    private var failed = false
    private var reachedEos = false
    private var finishedCleanly = false
    private var totalFrames = 0L
    private var writtenSamples = 0L

    var droppedFrames = 0L
        private set

    val hasAudio: Boolean
        get() = totalFrames > 0

    init {
        val format = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.EncoderCapabilities.AACLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    private fun presentationUs(): Long = totalFrames * 1_000_000L / sampleRate

    private fun drain(endOfStream: Boolean) {
        val deadlineNanos = System.nanoTime() + 3_000_000_000L
        var emptyStreak = 0
        while (!endOfStream || System.nanoTime() <= deadlineNanos) {
            val timeoutUs = if (endOfStream) 10_000L else 0L
            val index = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (endOfStream) {
                        emptyStreak++
                        if (emptyStreak > 100 || System.nanoTime() > deadlineNanos) return
                    } else {
                        return
                    }
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxing) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    }
                }
                index >= 0 -> {
                    val outBuffer: ByteBuffer? = codec.getOutputBuffer(index)
                    if (outBuffer != null && muxing) {
                        if (bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuffer, bufferInfo)
                            writtenSamples++
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        reachedEos = true
                        return
                    }
                    emptyStreak = 0
                }
                else -> {
                    if (endOfStream && System.nanoTime() > deadlineNanos) return
                }
            }
        }
    }

    @Synchronized
    fun feed(samples: ShortArray, count: Int) {
        if (closed || failed || count <= 0) return
        var offset = 0
        var stalls = 0
        while (offset < count) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val inputBuffer = codec.getInputBuffer(index)
                if (inputBuffer != null) {
                    inputBuffer.clear()
                    val capacitySamples = inputBuffer.capacity() / 2
                    val remaining = count - offset
                    val toWrite = minOf(capacitySamples, remaining)
                    if (toWrite > 0) {
                        for (i in 0 until toWrite) {
                            inputBuffer.putShort(samples[offset + i])
                        }
                        codec.queueInputBuffer(index, 0, toWrite * 2, presentationUs(), 0)
                        totalFrames += toWrite
                        offset += toWrite
                        drain(false)
                        stalls = 0
                    } else {
                        codec.queueInputBuffer(index, 0, 0, presentationUs(), 0)
                        droppedFrames += remaining
                        return
                    }
                } else {
                    codec.queueInputBuffer(index, 0, 0, presentationUs(), 0)
                    stalls++
                    if (stalls > 50) {
                        droppedFrames += (count - offset)
                        return
                    }
                }
            } else {
                drain(false)
                stalls++
                if (stalls > 50) {
                    droppedFrames += (count - offset)
                    return
                }
            }
        }
    }

    @Synchronized
    fun finish(): Boolean {
        if (closed) return finishedCleanly
        closed = true
        if (!failed) {
            val index = codec.dequeueInputBuffer(20_000)
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drain(true)
        }
        codec.stop()
        try {
            codec.release()
        } catch (e: Exception) {
        }
        var muxedOk = false
        try {
            if (muxing) {
                muxer.stop()
                muxedOk = true
            }
        } catch (e: Exception) {
        }
        try {
            muxer.release()
        } catch (e: Exception) {
        }
        val ok = muxedOk && writtenSamples > 0
        finishedCleanly = ok
        return ok
    }
}

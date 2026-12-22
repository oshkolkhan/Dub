package com.darkdub.app.service

import android.content.Context
import android.net.Uri
import com.darkdub.app.audio.FloatRingBuffer
import com.darkdub.app.audio.Pcm
import com.darkdub.app.core.Output
import com.darkdub.app.core.PendingFile
import com.darkdub.app.core.Settings
import com.darkdub.app.record.AacRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class SessionRecorder(private val context: Context) {
    private var sessionRate: Int = 48000
    private var recorder: AacRecorder? = null
    private var pendingAudio: PendingFile? = null
    private var mixBuffer = FloatArray(0)
    private var dubBlock = FloatArray(0)
    private var mixShorts = ShortArray(0)
    private var tailBlock = FloatArray(0)
    private var tailShorts = ShortArray(0)

    fun prepare(settings: Settings, baseName: String, rate: Int) {
        sessionRate = rate
        if (!settings.saveAudio) return
        val pending = Output.createAudio(context, baseName) ?: return
        val created = try {
            AacRecorder(pending.descriptor.fileDescriptor, rate)
        } catch (e: Exception) {
            null
        }
        if (created == null) {
            try {
                pending.descriptor.close()
            } catch (e: Exception) {
            }
            Output.discard(context, pending.uri)
        } else {
            pendingAudio = pending
            recorder = created
        }
    }

    fun feedCaptured(captured: FloatArray, count: Int, dubFifo: FloatRingBuffer, settings: Settings) {
        val active = recorder ?: return
        if (mixBuffer.size < count) {
            mixBuffer = FloatArray(count)
            dubBlock = FloatArray(count)
            mixShorts = ShortArray(count)
        }
        dubFifo.read(dubBlock, count)
        val mixOriginal = settings.audioSource == "mix"
        val origLevel = settings.originalLevel.coerceIn(0f, 1f)
        for (i in 0 until count) {
            var value = dubBlock[i] * 0.92f
            if (mixOriginal) {
                value += captured[i] * origLevel
            }
            mixBuffer[i] = value
        }
        Pcm.softLimitInPlace(mixBuffer, count)
        Pcm.floatToShort(mixBuffer, count, mixShorts)
        active.feed(mixShorts, count)
    }

    fun pumpTail(dubFifo: FloatRingBuffer) {
        val active = recorder ?: return
        val blockSize = max(256, sessionRate / 50)
        if (tailBlock.size < blockSize) {
            tailBlock = FloatArray(blockSize)
            tailShorts = ShortArray(blockSize)
        }
        var iterations = 0
        while (iterations < 10000) {
            val available = dubFifo.available()
            if (available <= 0) return
            val toRead = min(available, blockSize)
            dubFifo.read(tailBlock, toRead)
            for (i in 0 until toRead) {
                tailBlock[i] = tailBlock[i] * 0.92f
            }
            Pcm.softLimitInPlace(tailBlock, toRead)
            Pcm.floatToShort(tailBlock, toRead, tailShorts)
            active.feed(tailShorts, toRead)
            iterations++
        }
    }

    private fun stopEncoder(active: AacRecorder): Boolean {
        val result = AtomicBoolean(false)
        val thread = Thread {
            val finished = try {
                active.finish()
            } catch (e: Exception) {
                false
            }
            result.set(finished)
        }
        thread.name = "dub-encoder-stop"
        thread.isDaemon = true
        thread.start()
        try {
            thread.join(5000)
        } catch (e: Exception) {
        }
        return !thread.isAlive && result.get()
    }

    fun discard() {
        val active = recorder
        val pending = pendingAudio
        recorder = null
        pendingAudio = null
        if (active != null) {
            try {
                stopEncoder(active)
            } catch (e: Exception) {
            }
        }
        if (pending != null) {
            try {
                pending.descriptor.close()
            } catch (e: Exception) {
            }
            Output.discard(context, pending.uri)
        }
    }

    private fun renameAudio(uri: Uri, name: String): Boolean =
        try {
            Output.rename(context, uri, name, "$name.m4a")
        } catch (e: Exception) {
            false
        }

    fun finalizeAndSave(sessionName: String, requestedName: String): Pair<String, List<String>> {
        val saved = ArrayList<String>()
        val active = recorder
        val pending = pendingAudio
        recorder = null
        pendingAudio = null
        var resultName = requestedName
        if (active == null || pending == null) {
            if (pending != null) {
                try {
                    pending.descriptor.close()
                } catch (e: Exception) {
                }
                Output.discard(context, pending.uri)
            }
        } else {
            val stoppedOk = stopEncoder(active)
            try {
                pending.descriptor.close()
            } catch (e: Exception) {
            }
            if (!stoppedOk || !active.hasAudio) {
                Output.discard(context, pending.uri)
            } else {
                var finalName = sessionName
                if (requestedName == sessionName || renameAudio(pending.uri, requestedName)) {
                    finalName = requestedName
                }
                if (!Output.publish(context, pending.uri)) {
                    Output.discard(context, pending.uri)
                } else {
                    saved.add("$finalName.m4a")
                }
                resultName = finalName
            }
        }
        return Pair(resultName, saved)
    }
}

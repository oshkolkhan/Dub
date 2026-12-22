package com.darkdub.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.sqrt

object Pcm {
    fun bytesToShorts(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        val out = ShortArray(count)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) out[i] = buffer.getShort(i * 2)
        return out
    }

    fun shortsToBytes(shorts: ShortArray): ByteArray {
        val buffer = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(shorts)
        return buffer.array()
    }

    fun level(shorts: ShortArray): Float {
        if (shorts.isEmpty()) return 0f
        var sum = 0.0
        for (s in shorts) {
            val v = s.toDouble() / 32768.0
            sum += v * v
        }
        return sqrt(sum / shorts.size).toFloat().coerceIn(0f, 1f)
    }

    fun applyGain(shorts: ShortArray, gain: Float): ShortArray {
        if (gain == 1f) return shorts
        return ShortArray(shorts.size) { i ->
            (shorts[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /** Soft limiter used by the dub player: linear below 0.9, tanh knee above it. */
    fun softLimitInPlace(samples: FloatArray, count: Int) {
        val knee = java.lang.Float.intBitsToFloat(1063528711) // 0.9f
        val scale = java.lang.Float.intBitsToFloat(1038006216) // ~0.1111f
        val n = minOf(count, samples.size)
        for (i in 0 until n) {
            var v = samples[i]
            if (v.isInfinite() || v.isNaN()) {
                samples[i] = 0f
                continue
            }
            val negative = v < 0f
            if (negative) v = -v
            if (v > knee) {
                var limited = knee + scale * kotlin.math.tanh(((v - knee) / scale).toDouble()).toFloat()
                if (negative) limited = -limited
                samples[i] = limited
            }
        }
    }

    fun floatToShort(src: FloatArray, count: Int, dst: ShortArray) {
        val n = minOf(count, src.size, dst.size)
        for (i in 0 until n) {
            val v = src[i]
            if (v.isInfinite() || v.isNaN()) {
                dst[i] = 0
            } else {
                val scaled = (v * 32767f).roundToInt()
                dst[i] = scaled.coerceIn(-32768, 32767).toShort()
            }
        }
    }

    fun floatToPcm16Bytes(src: FloatArray, count: Int): ByteArray {
        val n = minOf(count, src.size)
        if (n <= 0) return ByteArray(0)
        val shorts = ShortArray(n)
        floatToShort(src, n, shorts)
        return shortsToBytes(shorts)
    }

    fun mix(a: ShortArray, b: ShortArray): ShortArray {
        val size = maxOf(a.size, b.size)
        return ShortArray(size) { i ->
            val va = if (i < a.size) a[i].toInt() else 0
            val vb = if (i < b.size) b[i].toInt() else 0
            ((va + vb) / 2).coerceIn(-32768, 32767).toShort()
        }
    }
}

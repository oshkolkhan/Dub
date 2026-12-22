package com.darkdub.app.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Windowed-sinc resampler with a Kaiser window (beta 9) and a precomputed
 * 512-phase x 32-tap kernel table, cached per cutoff frequency.
 *
 * Keeps a 15-sample history so output positions can be evaluated with a
 * full 32-tap window centred on the current position.
 */
class SincResampler(
    private val inputRate: Int,
    private val outputRate: Int
) {
    private val ratio: Double = inputRate.toDouble() / outputRate.toDouble()
    private var history: FloatArray = FloatArray(HISTORY_SIZE)
    private var position: Double = HISTORY_SIZE.toDouble()
    val isPassthrough: Boolean = inputRate == outputRate
    private val kernel: FloatArray

    init {
        val baseCutoff = if (ratio > 1.0) 0.5 / ratio else 0.5
        kernel = Companion.buildKernel(baseCutoff * 0.92)
    }

    fun process(input: FloatArray, count: Int = input.size): FloatArray {
        if (count <= 0) return FloatArray(0)
        if (isPassthrough) return input.copyOf(count)
        val combined = FloatArray(history.size + count)
        System.arraycopy(history, 0, combined, 0, history.size)
        System.arraycopy(input, 0, combined, history.size, count)
        val size = combined.size
        val endPos = (size - 16).toDouble()
        val outCount = max(0, ceil((endPos - position) / ratio).toInt() + 1)
        if (outCount == 0) {
            history = combined
            return FloatArray(0)
        }
        val out = FloatArray(outCount)
        var written = 0
        while (position < endPos && written < outCount) {
            val base = floor(position).toInt()
            var phase = ((position - base) * 512.0).toInt()
            if (phase >= 512) phase = 511
            var sum = 0f
            val kernelBase = phase * 32
            val sampleBase = base - 15
            for (j in 0 until 32) {
                sum += kernel[kernelBase + j] * combined[sampleBase + j]
            }
            out[written] = sum
            written++
            position += ratio
        }
        val keepFrom = floor(position).toInt() - 15
        val clamped = keepFrom.coerceIn(0, size)
        history = combined.copyOfRange(clamped, size)
        position -= keepFrom
        return if (written != outCount) out.copyOf(written) else out
    }

    fun flush(): FloatArray =
        if (!isPassthrough) process(FloatArray(17)) else FloatArray(0)

    fun reset() {
        history = FloatArray(HISTORY_SIZE)
        position = HISTORY_SIZE.toDouble()
    }

    companion object {
        private const val HISTORY_SIZE = 15
        private val kernelCache = HashMap<String, FloatArray>()

        @Synchronized
        fun buildKernel(cutoff: Double): FloatArray {
            val key = String.format("%.6f", cutoff)
            kernelCache[key]?.let { return it }
            val table = FloatArray(16384)
            val beta = 9.0
            val i0Beta = besselI0(beta)
            for (phase in 0 until 512) {
                val frac = phase.toDouble() / 512.0
                val base = phase * 32
                var rowSum = 0.0
                for (j in 0 until 32) {
                    val x = (j - 15).toDouble() - frac
                    val t = x / 16.0
                    val window = if (t <= -1.0 || t >= 1.0) {
                        0.0
                    } else {
                        besselI0(sqrt(1.0 - t * t) * beta) / i0Beta
                    }
                    val scaled = 2.0 * cutoff
                    val value = scaled * sinc(x * scaled) * window
                    table[base + j] = value.toFloat()
                    rowSum += value
                }
                if (rowSum != 0.0) {
                    val gain = (1.0 / rowSum).toFloat()
                    for (j in 0 until 32) {
                        table[base + j] = table[base + j] * gain
                    }
                }
            }
            kernelCache[key] = table
            return table
        }

        fun sinc(x: Double): Double =
            if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

        fun besselI0(x: Double): Double {
            var term = 1.0
            var sum = 1.0
            var k = 1
            while (k < 32) {
                val half = x / 2.0 / k.toDouble()
                term *= half * half
                sum += term
                if (term < 1e-16 * sum) break
                k++
            }
            return sum
        }
    }
}

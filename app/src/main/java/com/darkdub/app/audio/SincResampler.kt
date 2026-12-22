package com.darkdub.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sin

class SincResampler(private val inputRate: Int, private val outputRate: Int) {
    private var history: ShortArray = ShortArray(0)
    private var floatHistory: FloatArray = FloatArray(0)
    private val ratio: Double = inputRate.toDouble() / outputRate.toDouble()

    fun processFloats(input: FloatArray, count: Int = input.size): FloatArray {
        if (inputRate == outputRate) {
            return if (count == input.size) input else input.copyOf(count)
        }
        val n = minOf(count, input.size)
        val combined = floatHistory + input.copyOf(n)
        val outCount = floor((combined.size - 1) / ratio).toInt().coerceAtLeast(0)
        val out = FloatArray(outCount)
        val cutoff = minOf(1.0, 1.0 / ratio)
        val lobes = 12
        val halfWindow = ceil(lobes / cutoff).toInt()
        for (o in 0 until outCount) {
            val center = o * ratio
            val start = maxOf(0, floor(center - halfWindow).toInt())
            val end = minOf(combined.size - 1, ceil(center + halfWindow).toInt())
            var acc = 0.0
            var weightSum = 0.0
            for (i in start..end) {
                val x = i - center
                val w = sincWindow(x, cutoff) * window(x, halfWindow, cutoff)
                acc += combined[i] * w
                weightSum += w
            }
            out[o] = if (weightSum != 0.0) (acc / weightSum).toFloat() else 0f
        }
        val keep = minOf(combined.size, halfWindow + 4)
        floatHistory = combined.copyOfRange(combined.size - keep, combined.size)
        return out
    }

    fun process(input: ShortArray): ShortArray {
        if (inputRate == outputRate) return input
        val combined = history + input
        val outCount = floor((combined.size - 1) / ratio).toInt().coerceAtLeast(0)
        val out = ShortArray(outCount)
        val cutoff = minOf(1.0, 1.0 / ratio)
        val lobes = 12
        val halfWindow = ceil(lobes / cutoff).toInt()
        for (o in 0 until outCount) {
            val center = o * ratio
            val start = maxOf(0, floor(center - halfWindow).toInt())
            val end = minOf(combined.size - 1, ceil(center + halfWindow).toInt())
            var acc = 0.0
            var weightSum = 0.0
            for (i in start..end) {
                val x = i - center
                val w = sincWindow(x, cutoff) * window(x, halfWindow, cutoff)
                acc += combined[i] * w
                weightSum += w
            }
            val value = if (weightSum != 0.0) acc / weightSum else 0.0
            out[o] = value.toInt().coerceIn(-32768, 32767).toShort()
        }
        // Keep the tail as history for the next chunk to avoid edge clicks.
        val keep = minOf(combined.size, halfWindow + 4)
        history = combined.copyOfRange(combined.size - keep, combined.size)
        return out
    }

    private fun sincWindow(x: Double, cutoff: Double): Double {
        if (abs(x) < 1e-9) return cutoff
        val px = PI * cutoff * x
        return sin(px) / (PI * x)
    }

    private fun window(x: Double, halfWindow: Int, cutoff: Double): Double {
        val scaled = x * cutoff / lobesFactor(halfWindow, cutoff)
        if (abs(scaled) >= 1.0) return 0.0
        val c = kotlin.math.cos(PI * 0.5 * scaled)
        return c * c
    }

    private fun lobesFactor(halfWindow: Int, cutoff: Double): Double = halfWindow.toDouble()

    companion object {
        fun resample(input: ShortArray, inputRate: Int, outputRate: Int): ShortArray {
            if (inputRate == outputRate) return input
            return SincResampler(inputRate, outputRate).process(input)
        }
    }
}

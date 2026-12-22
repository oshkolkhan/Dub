package com.darkdub.app.audio

/**
 * Streaming little-endian int16 -> float reader. A trailing odd byte from
 * one chunk is carried over and combined with the first byte of the next.
 */
class Int16StreamReader {
    private var carry: Int = -1

    fun push(bytes: ByteArray): FloatArray {
        if (bytes.isEmpty()) return FloatArray(0)
        val hasCarry = carry >= 0
        val total = bytes.size + if (hasCarry) 1 else 0
        val outCount = total shr 1
        val oddTail = total and 1
        val out = FloatArray(outCount)
        var srcIndex = 0
        var dstIndex = 0
        if (hasCarry && outCount > 0) {
            out[0] = (((carry and 0xFF) or ((bytes[0].toInt() and 0xFF) shl 8)) shl 16 shr 16) / 32768f
            srcIndex = 1
            dstIndex = 1
        }
        while (dstIndex < outCount) {
            val low = bytes[srcIndex].toInt() and 0xFF
            val high = bytes[srcIndex + 1].toInt()
            srcIndex += 2
            out[dstIndex] = (((low or ((high and 0xFF) shl 8)) shl 16) shr 16) / 32768f
            dstIndex++
        }
        carry = if (oddTail == 1) bytes[bytes.size - 1].toInt() and 0xFF else -1
        return out
    }

    fun reset() {
        carry = -1
    }
}

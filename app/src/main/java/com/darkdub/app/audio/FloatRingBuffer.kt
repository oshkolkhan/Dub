package com.darkdub.app.audio

import kotlin.math.min

/**
 * Fixed-size ring buffer of float audio frames (mirrors the original app's FloatRingBuffer).
 * [write] returns the number of dropped frames (frames that did not fit, either because the
 * ring is full or because writing them would exceed [limit] buffered frames).
 */
class FloatRingBuffer(private val capacity: Int) {
    private val buffer = FloatArray(capacity)
    private var head = 0
    private var tail = 0
    private var count = 0

    @Synchronized
    fun available(): Int = count

    @Synchronized
    fun write(src: FloatArray, countIn: Int, limit: Int = Int.MAX_VALUE): Int {
        val requested = minOf(countIn, src.size)
        if (requested <= 0) return 0
        val roomByLimit = if (limit == Int.MAX_VALUE) requested else maxOf(0, limit - count)
        val roomByCapacity = maxOf(0, capacity - 1 - count)
        val toWrite = minOf(requested, minOf(roomByLimit, roomByCapacity))
        if (toWrite > 0) {
            val first = minOf(toWrite, capacity - tail)
            System.arraycopy(src, 0, buffer, tail, first)
            if (toWrite > first) System.arraycopy(src, first, buffer, 0, toWrite - first)
            tail = (tail + toWrite) % capacity
            count += toWrite
        }
        return requested - toWrite
    }

    @Synchronized
    fun read(dst: FloatArray, countIn: Int): Int {
        val toRead = minOf(countIn, minOf(dst.size, count))
        if (toRead <= 0) return 0
        val first = minOf(toRead, capacity - head)
        System.arraycopy(buffer, head, dst, 0, first)
        if (toRead > first) System.arraycopy(buffer, 0, dst, first, toRead - first)
        head = (head + toRead) % capacity
        count -= toRead
        return toRead
    }

    @Synchronized
    fun clear() {
        head = 0
        tail = 0
        count = 0
    }
}

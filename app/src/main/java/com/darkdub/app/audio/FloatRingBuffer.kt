package com.darkdub.app.audio

/**
 * Fixed-size ring buffer of float audio frames.
 *
 * On overflow the *oldest* frames are dropped (read index advances) and the
 * number of dropped old frames is returned. Reads zero-fill any shortfall
 * up to the requested count.
 */
class FloatRingBuffer(capacity: Int) {
    private val ring = FloatArray(capacity)
    private var readIndex = 0
    private var writeIndex = 0
    private var count = 0

    @Synchronized
    fun available(): Int = count

    @Synchronized
    fun read(dst: FloatArray, countIn: Int): Int {
        val toRead = minOf(countIn, count)
        var copied = 0
        var remaining = toRead
        while (remaining > 0) {
            val chunk = minOf(remaining, ring.size - readIndex)
            System.arraycopy(ring, readIndex, dst, copied, chunk)
            readIndex = (readIndex + chunk) % ring.size
            copied += chunk
            remaining -= chunk
        }
        count -= toRead
        if (toRead < countIn) {
            java.util.Arrays.fill(dst, toRead, countIn, 0f)
        }
        return toRead
    }

    @Synchronized
    fun write(src: FloatArray, countIn: Int, limit: Int = ring.size - 1): Int {
        if (countIn <= 0) return 0
        var dropped = 0
        val overflow = count + countIn - limit
        if (overflow > 0) {
            dropped = minOf(overflow, count)
            readIndex = (readIndex + dropped) % ring.size
            count -= dropped
        }
        val toCopyTotal = minOf(countIn, ring.size)
        var copied = 0
        var remaining = toCopyTotal
        while (remaining > 0) {
            val chunk = minOf(remaining, ring.size - writeIndex)
            System.arraycopy(src, copied, ring, writeIndex, chunk)
            writeIndex = (writeIndex + chunk) % ring.size
            remaining -= chunk
            copied += chunk
        }
        count = minOf(count + toCopyTotal, ring.size)
        return dropped
    }

    @Synchronized
    fun clear() {
        readIndex = 0
        writeIndex = 0
        count = 0
    }
}

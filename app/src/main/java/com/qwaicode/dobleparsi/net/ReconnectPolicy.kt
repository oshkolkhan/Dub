package com.qwaicode.dobleparsi.net

object ReconnectPolicy {
    fun delayMs(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 10)
        return minOf(30000L, 1500L shl shift)
    }

    fun goAwayDelayMs(timeLeftMs: Long): Long = maxOf(0L, timeLeftMs - 2000L)

    fun quotaDelayMs(attempt: Int, serverRetryMs: Long?): Long {
        val shift = (attempt - 1).coerceIn(0, 10)
        val backoff = minOf(300000L, 30000L shl shift)
        val candidate = maxOf(backoff, serverRetryMs ?: 0L)
        return minOf(candidate, 300000L)
    }
}

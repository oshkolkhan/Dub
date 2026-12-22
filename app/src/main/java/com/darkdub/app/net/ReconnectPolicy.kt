package com.darkdub.app.net

object ReconnectPolicy {
    fun backoff(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 10)
        return minOf(1500L shl shift, 30000L)
    }

    fun goAwayDelay(timeLeftMs: Long?): Long =
        maxOf(0L, (timeLeftMs ?: 0L) - 2000L)

    fun quotaDelay(attempt: Int, serverRetryMs: Long): Long? {
        if (attempt > 4) return null
        val shift = (attempt - 1).coerceIn(0, 10)
        val backoff = minOf(30000L shl shift, 300000L)
        return minOf(maxOf(backoff, serverRetryMs), 300000L)
    }
}

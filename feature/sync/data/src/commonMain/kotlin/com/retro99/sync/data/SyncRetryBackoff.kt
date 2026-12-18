package com.retro99.sync.data

import kotlin.math.min

/**
 * Seconds before a rejected outbox row is tried again: the server's retry-after
 * (at least one second), else 1, 2, 4 ... 64 seconds by attempt.
 */
internal fun syncRetryDelaySeconds(attemptCount: Int, retryAfterMillis: Long?): Long =
    retryAfterMillis?.div(1000L)?.coerceAtLeast(1L)
        ?: (1L shl min(attemptCount.coerceAtLeast(0), MAX_BACKOFF_POWER))

private const val MAX_BACKOFF_POWER = 6

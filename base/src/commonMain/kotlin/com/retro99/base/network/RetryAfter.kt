package com.retro99.base.network

import io.ktor.http.fromHttpToGmtDate

/**
 * How many milliseconds a `Retry-After` header asks to wait: delta-seconds or an HTTP date
 * (RFC 9110 §10.2.3). A date already past is zero. Null when there is no header, it is neither
 * form, or it is negative or past what milliseconds fit; callers cap it.
 */
fun parseRetryAfterMillis(value: String?, nowMillis: Long): Long? {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    raw.toLongOrNull()?.let { return if (it in 0..Long.MAX_VALUE / 1000) it * 1000 else null }
    return try {
        (raw.fromHttpToGmtDate().timestamp - nowMillis).coerceAtLeast(0)
    } catch (_: Exception) {
        null
    }
}

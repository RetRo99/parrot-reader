package com.retro99.network.implementation

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.TimeSource

/**
 * One analytics event per kind of failure per server per minute. An emulator that lost its DNS fails
 * every request, and each failure was an event: a quarter of all PostHog traffic. The first failure of
 * a kind goes out at once; the rest of the minute are only counted, and the first one after the minute
 * says how many were held back (`suppressed_count`).
 */
class NetworkFailureThrottle internal constructor(
    private val windowMs: Long = WINDOW_MS,
    private val now: () -> Long = { clock.elapsedNow().inWholeMilliseconds },
) {
    constructor() : this(WINDOW_MS)

    private class Window(var startedAt: Long, var suppressed: Int)

    private val lock = SynchronizedObject()
    // Insertion order: the oldest kind goes first once [MAX_KINDS] are held, so servers and error types met once never pile up.
    private val windows = LinkedHashMap<String, Window>()

    /** Null when this failure is held back; otherwise how many failures of this [key] were held back since the last one sent. */
    internal fun admit(key: String): Int? = synchronized(lock) {
        val at = now()
        val window = windows[key]
        when {
            window == null -> {
                windows[key] = Window(at, 0)
                if (windows.size > MAX_KINDS) windows.remove(windows.keys.first())
                0
            }
            at - window.startedAt < windowMs -> {
                window.suppressed++
                null
            }
            else -> window.suppressed.also {
                window.startedAt = at
                window.suppressed = 0
            }
        }
    }

    companion object {
        private const val WINDOW_MS = 60_000L
        private const val MAX_KINDS = 64
        private val clock = TimeSource.Monotonic.markNow()

        /** What every client uses: an outage hits all of a server's clients at once, so they share the minute. */
        internal val shared = NetworkFailureThrottle()
    }
}

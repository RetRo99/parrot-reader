package com.retro99.reader.domain.pen

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How big the ink bitmap of a dense page may be, and when a failed build may be tried again. */
object PenBitmapPlan {
    const val MAX_BITMAPS = 4
    const val MAX_TOTAL_BYTES = 32L * 1024 * 1024
    const val MIN_WIDTH = 600
    const val MAX_WIDTH = 1600
    const val MAX_HEIGHT = 2400

    class Size(val width: Int, val height: Int) {
        val bytes: Long get() = width.toLong() * height * 4
    }

    /** Both sides and the bytes are capped, so [MAX_BITMAPS] of them stay under [MAX_TOTAL_BYTES]. [shrink]: how many times to halve both sides (after an out-of-memory). */
    fun size(pageWidthPx: Float, aspect: Float, shrink: Int = 0): Size {
        var w = pageWidthPx.toInt().coerceIn(MIN_WIDTH, MAX_WIDTH)
        var h = (w * aspect).roundToInt()
        if (h > MAX_HEIGHT) {
            w = (w.toLong() * MAX_HEIGHT / h).toInt()
            h = MAX_HEIGHT
        }
        val share = MAX_TOTAL_BYTES / MAX_BITMAPS
        val bytes = w.toLong() * h * 4
        if (bytes > share) {
            val f = sqrt(share.toDouble() / bytes)
            w = (w * f).toInt()
            h = (h * f).toInt()
        }
        repeat(min(shrink, 30)) {
            w /= 2
            h /= 2
        }
        return Size(max(1, w), max(1, h))
    }
}

/** Pages whose bitmap failed to build are drawn as vectors until a growing delay has passed. */
class BuildBackoff(private val baseMs: Long = 2_000L, private val maxMs: Long = 60_000L) {
    private val until = HashMap<Int, Long>()
    private val failures = HashMap<Int, Int>()
    private var oomStreak = 0

    fun blocked(page: Int, nowMs: Long): Boolean = (until[page] ?: Long.MIN_VALUE) > nowMs

    fun failed(page: Int, nowMs: Long, outOfMemory: Boolean) {
        val n = (failures[page] ?: 0) + 1
        failures[page] = n
        until[page] = nowMs + min(maxMs, baseMs shl min(n - 1, 20))
        if (outOfMemory) oomStreak = min(oomStreak + 1, MAX_SHRINK)
    }

    fun succeeded(page: Int) {
        until.remove(page)
        failures.remove(page)
        oomStreak = 0
    }

    /** How many times to halve the next bitmap: grows with out-of-memory failures, back to 0 after a success. */
    fun shrink(): Int = oomStreak

    private companion object {
        const val MAX_SHRINK = 3
    }
}

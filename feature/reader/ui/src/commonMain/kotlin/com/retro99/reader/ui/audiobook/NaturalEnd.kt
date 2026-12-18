package com.retro99.reader.ui.audiobook

import com.retro99.base.nowMillis

/**
 * Tells a book that played to its end from one the person skipped to the end of: the player says
 * "ended" for both, and only the first starts the next queued book.
 */
class NaturalEnd(private val now: () -> Long = ::nowMillis, private val windowMs: Long = SEEK_WINDOW_MS) {
    private var lastSeekAt: Long? = null
    private var lastSeekLeftToPlay = 0L

    /**
     * The person (or a lock screen, a headset) moved the position, leaving [remainingMs] of the
     * track to play (0 when unknown, which reads as a seek to the end).
     */
    fun onSeek(remainingMs: Long = 0L) {
        lastSeekAt = now()
        lastSeekLeftToPlay = remainingMs
    }

    /**
     * An end reported now: false when it follows a seek so closely that the seek caused it. A seek
     * that left something to play (a late seek, a very short last track) ends naturally.
     */
    fun isNatural(): Boolean =
        lastSeekAt?.let { lastSeekLeftToPlay > SEEK_TO_END_MS || now() - it !in 0 until windowMs } ?: true

    companion object {
        /** A seek leaves at most this much of the book to play; an end within it came from the seek. */
        const val SEEK_WINDOW_MS = 2_000L

        /** A seek that lands within this of the end is a seek to the end. */
        const val SEEK_TO_END_MS = 250L
    }
}

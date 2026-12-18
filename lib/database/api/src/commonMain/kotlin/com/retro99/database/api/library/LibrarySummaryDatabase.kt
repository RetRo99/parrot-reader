package com.retro99.database.api.library

import kotlinx.coroutines.flow.Flow

/**
 * How big the active profile's library is and which media it holds: the library (device and
 * Parrot Cloud) plus every server's cached catalogue. For analytics install traits, which send
 * only a bucket and a mix; no title or ID is read.
 */
data class LibrarySummary(
    val bookCount: Int,
    /** Media types present ('ebook', 'readaloud', 'audiobook', ...). */
    val mediaTypes: Set<String>,
)

interface LibrarySummaryDatabase {
    fun observeLibrarySummary(): Flow<LibrarySummary>
}

package com.retro99.books.domain

/**
 * A few free books Parrot ships with, put on a new profile's empty shelf so its first screen
 * holds books to open instead of a list of steps.
 */
interface StarterLibrary {
    /**
     * Imports them like picked files, except those named in [skip] (already added by an earlier try); [onAdded] is told
     * each file name and library book id as its book goes in. A book that cannot be added is skipped. True when every book not skipped is in.
     */
    suspend fun add(skip: Set<String> = emptySet(), onAdded: suspend (fileName: String, bookId: String) -> Unit = { _, _ -> }): Boolean
}

/** How far the starter books got: tries made, and the files already added. */
@kotlinx.serialization.Serializable
data class StarterLibraryProgress(val attempts: Int = 0, val added: List<String> = emptyList())

package com.retro99.books.domain

import kotlinx.coroutines.flow.Flow

/**
 * A copy's length as the reader measured it on this device, for "finished" ([BookFinish]):
 * [words] of an EPUB's reading order, of which [backMatterWords] come after the story (a Project
 * Gutenberg licence), or [pages] of a PDF or comic. [positions]: the reader's page count of a reflowable
 * book (what its "Page x of y" shows), for the book page. Null or 0: not known.
 */
data class BookLength(val words: Long? = null, val backMatterWords: Long = 0, val pages: Int? = null, val positions: Int? = null)

/** Counted lengths by book uuid, one per copy. Local to this device: never synced or sent. */
interface BookLengthsRepository {
    fun observeAll(): Flow<Map<String, BookLength>>

    /**
     * Replaces the copy's measured length. A words or pages measurement keeps the stored position count
     * unless the words changed. A positions-only measurement replaces the previous length.
     */
    suspend fun save(bookUuid: String, length: BookLength)

    /** Sets only the reader's page count; never touches the counted words. */
    suspend fun savePositions(bookUuid: String, positions: Int)

    /** Forgets the copy's length, so "finished" falls back to [BookFinish.PROGRESSION]. */
    suspend fun delete(bookUuid: String)
}

/**
 * Counts like the chapter line's script (ChapterWordCountCalculator): runs of non-whitespace.
 * In place, because a split would make one string per word. [checkCancelled] runs every 64K
 * characters, so a long chapter does not hold up a closing reader.
 */
fun countWords(text: String, checkCancelled: () -> Unit = {}): Int {
    var words = 0
    var inWord = false
    for ((index, c) in text.withIndex()) {
        if (index and 0xFFFF == 0) checkCancelled()
        if (c.isWhitespace()) inWord = false else if (!inWord) { inWord = true; words++ }
    }
    return words
}

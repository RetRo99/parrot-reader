package com.retro99.reader.ui.reader

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength

/**
 * The single book-progress percentage shown across the reader (strip, Contents, bookmarks).
 * Delegates to [BookFinish.shownPercent] (the story's share, floored), the same value the library,
 * book details, position cards and prompts show for the same book.
 */
internal fun bookPercent(totalProgression: Double?, length: BookLength? = null): Int =
    BookFinish.shownPercent(totalProgression, length)

/**
 * Whether reading [progression] completes the book for analytics: [BookFinish.reached] with the
 * copy's stored [length]. Null for a progression outside 0..1 or not a number, which says nothing.
 */
internal fun completionOf(progression: Double, length: BookLength?): Boolean? =
    progression.takeIf { it.isFinite() && it in 0.0..1.0 }?.let { BookFinish.reached(it, length) }

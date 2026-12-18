package com.retro99.reader.ui.reader

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The books that have a visible reader on screen. A visible reader counts its own reading time, so Home's Listen
 * (which counts the time its voice plays, QA-BUG-1021) stands aside for these books and nothing is counted twice.
 * shortcut: one process-wide object, not injected; make it a Koin single if a second consumer needs a fake.
 */
object VisibleReaders {
    private val open = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The books with at least one visible reader. */
    val books: Flow<Set<String>> = open.map { it.keys }.distinctUntilChanged()

    fun opened(bookUuid: String) = change(bookUuid, +1)

    fun closed(bookUuid: String) = change(bookUuid, -1)

    private fun change(bookUuid: String, by: Int) = open.update { counts ->
        val next = (counts[bookUuid] ?: 0) + by
        if (next <= 0) counts - bookUuid else counts + (bookUuid to next)
    }
}

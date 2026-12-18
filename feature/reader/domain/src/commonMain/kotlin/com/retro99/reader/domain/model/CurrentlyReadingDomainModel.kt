package com.retro99.reader.domain.model

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType

/**
 * Represents the currently reading book that qualifies for the "Continue Reading" feature.
 * A book qualifies when it has been read for at least the minimum required duration.
 */
data class CurrentlyReadingDomainModel(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String,
    val coverUrl: String?,
    val totalProgression: Double?,
    /** The copy's stored length, so the shown percent leaves its back matter out; null when not counted. */
    val length: BookLength? = null,
) {
    /** The percent Continue reading and the widgets show: the story's share, floored. */
    val shownPercent: Int get() = BookFinish.shownPercent(totalProgression, length)
}


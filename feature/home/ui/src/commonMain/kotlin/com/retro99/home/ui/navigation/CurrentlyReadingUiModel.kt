package com.retro99.home.ui.navigation

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel

/**
 * UI model for the currently reading book.
 * Used to display the floating "Continue Reading" button.
 */
data class CurrentlyReadingUiModel(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String,
    val coverUrl: String?,
    val totalProgression: Double?,
    /** The copy's stored length, so the shown percent leaves its back matter out. */
    val length: BookLength? = null,
) {
    /**
     * The shown percent ([BookFinish.shownPercent]), as every other surface shows it. Only shown
     * when the library has no progress info for the book yet.
     */
    val progressPercent: Int
        get() = BookFinish.shownPercent(totalProgression, length)
}

/**
 * Maps a domain model to a UI model.
 */
fun CurrentlyReadingDomainModel.toUiModel(): CurrentlyReadingUiModel {
    return CurrentlyReadingUiModel(
        serverId = serverId,
        bookUuid = bookUuid,
        bookType = bookType,
        bookTitle = bookTitle,
        coverUrl = coverUrl,
        totalProgression = totalProgression,
        length = length,
    )
}


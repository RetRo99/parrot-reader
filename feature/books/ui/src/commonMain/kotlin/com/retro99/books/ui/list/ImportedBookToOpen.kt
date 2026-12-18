package com.retro99.books.ui.list

import com.retro99.books.domain.model.BookType

/** The book a pick-and-open import just added, and which of its files opens (a narrated EPUB opens as read-along, QA-BUG-0321). */
data class ImportedBookToOpen(val bookId: String, val bookType: BookType)

internal fun importedBookTypeToOpen(mediaType: String): BookType = BookType.fromValue(mediaType)

package com.retro99.books.ui

import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.components.openBookLabel
import com.retro99.books.ui.list.smartMatchExplanation
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.shelves_smart_match_all_explain
import resources.translations.shelves_smart_match_any_explain
import resources.translations.web_library_open_audiobook
import resources.translations.web_library_open_book
import resources.translations.web_library_open_comic
import resources.translations.web_library_open_pdf

class LibraryLabelsTest {
    private fun media(type: BookType, kind: String? = null) = MediaResourceUiModel(
        mediaType = type.value,
        localPath = "/books/file",
        remoteAvailability = "None",
        size = 1_000,
        contentHash = null,
        contentHashAlgorithm = null,
        kind = kind,
    )

    private fun book(vararg media: MediaResourceUiModel) = BooksScreenshotTest.book.copy(mediaResources = media.toList())

    @Test
    fun `the open button names the book's kind`() {
        assertEquals(StringRes.web_library_open_book.key, openBookLabel(book(media(BookType.EBOOK, "epub"))).key)
        assertEquals(StringRes.web_library_open_pdf.key, openBookLabel(book(media(BookType.EBOOK, "pdf"))).key)
        assertEquals(StringRes.web_library_open_comic.key, openBookLabel(book(media(BookType.EBOOK, "cbz"))).key)
    }

    @Test
    fun `an audiobook with no ebook says audiobook, one with an ebook says the ebook's kind`() {
        assertEquals(StringRes.web_library_open_audiobook.key, openBookLabel(book(media(BookType.AUDIOBOOK))).key)
        assertEquals(StringRes.web_library_open_pdf.key, openBookLabel(book(media(BookType.EBOOK, "pdf"), media(BookType.AUDIOBOOK))).key)
    }

    @Test
    fun `the match explanation follows the choice`() {
        assertEquals(StringRes.shelves_smart_match_all_explain.key, smartMatchExplanation(matchAll = true).key)
        assertEquals(StringRes.shelves_smart_match_any_explain.key, smartMatchExplanation(matchAll = false).key)
    }
}

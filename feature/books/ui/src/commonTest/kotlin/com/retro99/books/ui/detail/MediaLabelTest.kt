package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.book_detail_audiobook
import resources.translations.books_media_comic
import resources.translations.books_media_ebook
import resources.translations.books_media_pdf

class MediaLabelTest {
    @Test
    fun `a comic and a PDF name their ebook format`() {
        assertEquals(StringRes.books_media_comic, mediaLabelRes(BookType.EBOOK, BookKind.COMIC))
        assertEquals(StringRes.books_media_pdf, mediaLabelRes(BookType.EBOOK, BookKind.PDF))
        assertEquals(StringRes.books_media_ebook, mediaLabelRes(BookType.EBOOK, BookKind.EPUB))
    }

    @Test
    fun `the kind does not rename audio formats`() {
        assertEquals(StringRes.book_detail_audiobook, mediaLabelRes(BookType.AUDIOBOOK, BookKind.COMIC))
    }
}

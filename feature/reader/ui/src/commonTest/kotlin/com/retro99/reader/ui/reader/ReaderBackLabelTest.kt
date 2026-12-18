package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import resources.translations.books_library_title
import resources.translations.general_back
import resources.translations.reader_back_to_book
import resources.translations.reader_back_to_book_description
import kotlin.test.Test
import kotlin.test.assertEquals

// The wide top bar's back button names where Back goes (04-reader.md P2 "← Library").
class ReaderBackLabelTest {
    @Test
    fun theLabelNamesThePlaceTheReaderWasOpenedFrom() {
        assertEquals(StringRes.books_library_title, readerBackLabel(ReaderBackPlace.LIBRARY))
        assertEquals(StringRes.reader_back_to_book, readerBackLabel(ReaderBackPlace.BOOK))
        assertEquals(StringRes.general_back, readerBackLabel(ReaderBackPlace.OTHER))
    }

    @Test
    fun theBookButtonIsSpokenAsWhatItDoes() {
        assertEquals(StringRes.reader_back_to_book_description, readerBackDescription(ReaderBackPlace.BOOK))
        assertEquals(null, readerBackDescription(ReaderBackPlace.LIBRARY))
        assertEquals(null, readerBackDescription(ReaderBackPlace.OTHER))
    }
}

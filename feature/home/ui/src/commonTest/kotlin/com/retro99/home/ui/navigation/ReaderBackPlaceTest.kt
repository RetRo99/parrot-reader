package com.retro99.home.ui.navigation

import com.retro99.reader.ui.reader.ReaderBackPlace
import kotlin.test.Test
import kotlin.test.assertEquals

// The reader's back button is named after where Back goes: the screen under it on the back stack.
class ReaderBackPlaceTest {
    @Test
    fun theScreenUnderTheReaderIsThePlaceItsBackButtonNames() {
        assertEquals(ReaderBackPlace.LIBRARY, HomeDestination.BooksList.readerBackPlace())
        assertEquals(ReaderBackPlace.BOOK, HomeDestination.BookDetail("server", "book").readerBackPlace())
        assertEquals(ReaderBackPlace.OTHER, HomeDestination.Statistics.readerBackPlace())
        assertEquals(ReaderBackPlace.OTHER, null.readerBackPlace())
    }
}

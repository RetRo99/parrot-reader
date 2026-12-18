package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderBackTest {
    @Test
    fun `back closes an open Listening sheet and not the reader`() {
        assertTrue(systemBackClosesListenSheet(ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", listenPanel = ListenPanelState.Listen)))
    }

    @Test
    fun `back with no Listening sheet leaves the reader`() {
        assertFalse(systemBackClosesListenSheet(ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book")))
    }

    /** The reader's state and exits as ReaderViewModel.onSystemBack wires them: the sheet toggles the state, the reader counts. */
    private class Reader(var state: ReaderViewState) {
        var readerClosed = 0
        fun back() = systemBack(
            state,
            closeListenSheet = { state = state.copy(listenPanel = ListenPanelState.Closed) },
            closeBookPanel = { state = state.copy(isContentsVisible = false, isBookSearchVisible = false) },
            closeReader = { readerClosed++ },
        )
    }

    private fun state(listenSheet: Boolean = false, contents: Boolean = false) =
        ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", listenPanel = if (listenSheet) ListenPanelState.Listen else ListenPanelState.Closed, isContentsVisible = contents)

    @Test
    fun `back with the Listening sheet open closes only the sheet and the next back leaves`() {
        val reader = Reader(state(listenSheet = true))
        reader.back()
        assertFalse(reader.state.isListenSheetVisible)
        assertEquals(0, reader.readerClosed)
        reader.back()
        assertEquals(1, reader.readerClosed)
    }

    @Test
    fun `back with nothing open leaves the reader`() {
        val reader = Reader(state())
        reader.back()
        assertEquals(1, reader.readerClosed)
    }

    @Test
    fun `back with the Listening sheet and the Contents both open closes the sheet only`() {
        val reader = Reader(state(listenSheet = true, contents = true))
        reader.back()
        assertEquals(0, reader.readerClosed)
        assertTrue(reader.state.isContentsVisible)
        assertFalse(reader.state.isListenSheetVisible)
    }

    @Test
    fun `back with the Book panel open closes the panel first and the next back leaves`() {
        val reader = Reader(state(contents = true))
        reader.back()
        assertFalse(reader.state.isContentsVisible)
        assertEquals(0, reader.readerClosed)
        reader.back()
        assertEquals(1, reader.readerClosed)
    }
}

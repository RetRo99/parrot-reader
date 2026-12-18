package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListenPanelStateTest {
    @Test fun `open shows Listen`() {
        assertEquals(ListenPanelState.Listen, ListenPanelState.Closed.open())
    }
    @Test fun `Voice is a page of the open panel`() {
        assertEquals(ListenPanelState.Voice, ListenPanelState.Listen.voice())
        assertEquals(ListenPanelState.Voice, ListenPanelState.Closed.voice())
    }
    @Test fun `Back returns to Listen before closing`() {
        assertEquals(ListenPanelState.Listen, ListenPanelState.Voice.back())
        assertEquals(ListenPanelState.Closed, ListenPanelState.Listen.back())
        assertEquals(ListenPanelState.Closed, ListenPanelState.Closed.back())
    }
    @Test fun `reader retained state keeps Voice when the overlay reattaches after rotation`() {
        val retained = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", listenPanel = ListenPanelState.Voice)
        // Rotation reuses ReaderViewModel; publication updates must not reset its panel page either.
        assertEquals(ListenPanelState.Voice, retained.copy(bookTitle = "Rotated").listenPanel)
    }
    // QA-BUG-2453: the Voices page lists things and opens nearly full height (the approved AFTER leaves 60 of 800 dp); Listen stays half.
    @Test fun `Voices page opens nearly full height and Listen at half`() {
        assertEquals(0.5f, ListenPanelState.Listen.heightFraction)
        assertTrue(ListenPanelState.Voice.heightFraction >= 0.9f)
        assertTrue(ListenPanelState.Voice.heightFraction < 1f)
    }
    @Test fun `Close closes from either page`() {
        ListenPanelState.entries.forEach { assertEquals(ListenPanelState.Closed, it.close()) }
    }
    @Test fun `opening the Listen panel closes Contents and Search`() {
        val state = ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "book",
            isContentsVisible = true,
            isBookSearchVisible = true,
        )
        // The Contents and Search sheets would cover the in-place panel (and on the web only one
        // panel shows at a time), so opening the panel to either page closes them.
        listOf(ListenPanelState.Listen, ListenPanelState.Voice).forEach { page ->
            val opened = state.openingListenPanel(page)
            assertEquals(page, opened.listenPanel)
            assertFalse(opened.isContentsVisible)
            assertFalse(opened.isBookSearchVisible)
        }
    }

    @Test fun `opening Characters voices removes Listening in the same state update`() {
        val listening = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", listenPanel = ListenPanelState.Listen)
        val opened = listening.openingCastVoices(emptyList())
        assertTrue(opened.isCastVoicesVisible)
        assertFalse(opened.isListenSheetVisible)
    }
}

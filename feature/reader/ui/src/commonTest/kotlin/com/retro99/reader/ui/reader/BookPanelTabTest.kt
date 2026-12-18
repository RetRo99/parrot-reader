package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookPanelTabTest {
    private val closed = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book")

    @Test
    fun `a closed panel has no tab`() {
        assertNull(closed.bookTab)
    }

    @Test
    fun `the flags say which tab shows`() {
        assertEquals(BookTab.CONTENTS, closed.copy(isContentsVisible = true, contentsTab = ContentsTab.CHAPTERS).bookTab)
        assertEquals(BookTab.MARKS, closed.copy(isContentsVisible = true, contentsTab = ContentsTab.SAVED).bookTab)
        assertEquals(BookTab.SEARCH, closed.copy(isBookSearchVisible = true).bookTab)
    }

    @Test
    fun `a hidden Contents tab does not show though it is the remembered one`() {
        assertNull(closed.copy(contentsTab = ContentsTab.SAVED).bookTab)
    }

    @Test
    fun `selecting a tab opens the panel on it`() {
        assertEquals(BookTab.CONTENTS, closed.selectingBookTab(BookTab.CONTENTS).bookTab)
        assertEquals(BookTab.MARKS, closed.selectingBookTab(BookTab.MARKS).bookTab)
        assertEquals(BookTab.SEARCH, closed.selectingBookTab(BookTab.SEARCH).bookTab)
    }

    @Test
    fun `switching tabs leaves one tab on`() {
        BookTab.entries.forEach { from ->
            BookTab.entries.forEach { to ->
                val switched = closed.selectingBookTab(from).selectingBookTab(to)
                assertEquals(to, switched.bookTab, "$from to $to")
                // One panel: the Contents flag and the Search flag are never both on.
                assertFalse(switched.isContentsVisible && switched.isBookSearchVisible, "$from to $to")
            }
        }
    }

    @Test
    fun `Marks is the Saved tab of the Contents sheet`() {
        val marks = closed.selectingBookTab(BookTab.MARKS)
        assertTrue(marks.isContentsVisible)
        assertEquals(ContentsTab.SAVED, marks.contentsTab)
        assertEquals(ContentsTab.CHAPTERS, marks.selectingBookTab(BookTab.CONTENTS).contentsTab)
    }

    @Test
    fun `switching to Search keeps the search the reader had`() {
        val searching = closed.copy(bookSearchQuery = "wolf", selectedSearchIndex = 3, isBookSearchVisible = true)
        val back = searching.selectingBookTab(BookTab.CONTENTS).selectingBookTab(BookTab.SEARCH)
        assertEquals("wolf", back.bookSearchQuery)
        assertEquals(3, back.selectedSearchIndex)
    }

    @Test
    fun `opening Listen closes the Book panel from any tab`() {
        BookTab.entries.forEach { tab ->
            assertNull(closed.selectingBookTab(tab).openingListenPanel(ListenPanelState.Listen).bookTab, "$tab")
        }
    }

    @Test
    fun `the Book panel fills a phone and keeps today's height on wide windows`() {
        assertEquals(1f, bookPanelHeightFraction(compactWidth = true, docked = false))
        assertEquals(0.88f, bookPanelHeightFraction(compactWidth = false, docked = false))
        assertEquals(1f, bookPanelHeightFraction(compactWidth = false, docked = true))
    }
}

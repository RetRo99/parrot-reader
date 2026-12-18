package com.retro99.parrot.widget

import com.retro99.base.ui.compose.ThemeMode
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinueReadingSnapshotTest {

    private val book = CurrentlyReadingDomainModel(
        serverId = "local",
        bookUuid = "book-1",
        bookType = BookType.EBOOK,
        bookTitle = "Pride and Prejudice",
        coverUrl = "file:///covers/book-1.jpg",
        totalProgression = 0.426,
    )

    @Test
    fun `a book shows its title percent streak and reader link`() {
        assertEquals(
            ContinueReadingSnapshot(
                bookUuid = "book-1",
                title = "Pride and Prejudice",
                percent = 42,
                detail = "42% read · 3-day streak",
                url = "parrot://reader?serverId=local&bookUuid=book-1&bookType=ebook",
                coverUrl = "file:///covers/book-1.jpg",
                theme = "day",
            ),
            continueReadingSnapshot(book, streak = 3, themeMode = ThemeMode.Day, isEinkDevice = false),
        )
    }

    @Test
    fun `no streak leaves only the percent`() {
        assertEquals("42% read", snapshot(book, streak = 0).detail)
    }

    @Test
    fun `progress is kept between 0 and 100`() {
        assertEquals(0, snapshot(book.copy(totalProgression = null), 0).percent)
        assertEquals(100, snapshot(book.copy(totalProgression = 1.7), 0).percent)
    }

    @Test
    fun `the percent leaves the Gutenberg licence out`() {
        // 5115 words, the last 2908 the licence: the story's end is 43% raw.
        val magi = book.copy(totalProgression = 0.432, length = BookLength(words = 5115, backMatterWords = 2908))
        assertEquals(100, snapshot(magi, 0).percent)
        assertEquals(43, snapshot(magi.copy(length = null), 0).percent)
    }

    @Test
    fun `no book is the empty state with the streak`() {
        assertEquals(ContinueReadingSnapshot(null, null, 0, "1-day streak", null, null, "night"), snapshot(null, 1))
        assertEquals(null, snapshot(null, 0).detail)
    }

    @Test
    fun `the theme is the app mode and system only where the app follows it`() {
        assertEquals("night", snapshot(book, 0, themeMode = null).theme)
        assertEquals("night", snapshot(book, 0, themeMode = ThemeMode.Night).theme)
        assertEquals("day", snapshot(book, 0, themeMode = ThemeMode.Day).theme)
        assertEquals("eink", snapshot(null, 0, themeMode = ThemeMode.Eink).theme)
        assertEquals("system", snapshot(book, 0, themeMode = ThemeMode.System).theme)
        assertEquals("eink", continueReadingSnapshot(book, 0, ThemeMode.System, isEinkDevice = true).theme)
    }

    @Test
    fun `only parrot reader links open the widget book`() {
        assertTrue(isContinueReadingLink("parrot://reader?serverId=local&bookUuid=book-1&bookType=ebook"))
        assertTrue(isContinueReadingLink("parrot://reader"))
        assertFalse(isContinueReadingLink("parrot://readerX?bookUuid=book-1"))
        assertFalse(isContinueReadingLink("parrot://library"))
    }

    private fun snapshot(book: CurrentlyReadingDomainModel?, streak: Int, themeMode: ThemeMode? = null) =
        continueReadingSnapshot(book, streak, themeMode, isEinkDevice = false)
}

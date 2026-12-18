package com.retro99.reader.ui.reader.comic

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.epub.api.OpenComic
import com.retro99.reader.ui.model.ComicPosition
import com.retro99.reader.ui.model.LocatorState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fix round 2: a comic is finished whenever its last page is on screen, one page or two at a time. */
class ComicLastSpreadFinishTest {
    private val comic = object : OpenComic {
        override val pages = List(21) { "p${it + 1}.png" }
        override val rightToLeft = false
        override suspend fun page(index: Int): ByteArray? = null
        override fun close() = Unit
    }
    private val length = BookLength(pages = 21)

    private suspend fun saved(startPage: Int, twoPages: Boolean) =
        ComicBookController(comic, startPage).apply { twoPagesShown = twoPages }.currentLocator.first()

    private suspend fun finishedAt(startPage: Int, twoPages: Boolean) =
        BookFinish.reached(saved(startPage, twoPages).totalProgression, length)

    @Test
    fun `a 21-page comic two at a time is finished on its last spread and not on the one before`() = runTest {
        assertTrue(finishedAt(startPage = 19, twoPages = true))
        assertFalse(finishedAt(startPage = 17, twoPages = true))
    }

    @Test
    fun `one page at a time is finished on the last page only`() = runTest {
        assertFalse(finishedAt(startPage = 19, twoPages = false))
        assertTrue(finishedAt(startPage = 20, twoPages = false))
    }

    @Test
    fun `reopening at the last spread's saved place shows the last spread`() = runTest {
        val locator = saved(startPage = 19, twoPages = true)
        val start = ComicPosition.pageIndex(locator.href, locator.position, locator.totalProgression, comic.pages)
        val reopened = ComicBookController(comic, start).apply { twoPagesShown = true }
        assertEquals(listOf(19, 20), reopened.shownPages())
    }

    // Fix round 3: turning between one and two pages re-saves without a page turn.

    /** Collects what the controller saves, as the reader does while the comic is open. */
    private fun TestScope.saves(controller: ComicBookController): List<LocatorState> {
        val saved = mutableListOf<LocatorState>()
        backgroundScope.launch { controller.currentLocator.collect { saved += it } }
        runCurrent()
        return saved
    }

    @Test
    fun `a comic saved at index 19 and reopened two at a time saves index 20 without a turn`() = runTest {
        val controller = ComicBookController(comic, startPage = 19)
        val saved = saves(controller)
        controller.twoPagesShown = true // the view reports its pairing once it is laid out
        runCurrent()
        assertEquals(20, ComicPosition.pageIndex(saved.last().href, saved.last().position, saved.last().totalProgression, comic.pages))
        assertTrue(BookFinish.reached(saved.last().totalProgression, length))
    }

    @Test
    fun `one page on index 19 turned sideways into two pages saves index 20`() = runTest {
        val controller = ComicBookController(comic, startPage = 19)
        val saved = saves(controller)
        assertFalse(BookFinish.reached(saved.last().totalProgression, length))
        controller.twoPagesShown = true
        runCurrent()
        assertTrue(BookFinish.reached(saved.last().totalProgression, length))
        controller.twoPagesShown = true
        runCurrent()
        assertEquals(2, saved.size)
    }

    @Test
    fun `two pages on the last spread turned to one page saves the page shown`() = runTest {
        val controller = ComicBookController(comic, startPage = 19).apply { twoPagesShown = true }
        val saved = saves(controller)
        assertTrue(BookFinish.reached(saved.last().totalProgression, length))
        controller.twoPagesShown = false
        runCurrent()
        assertEquals(listOf(19), controller.shownPages())
        assertEquals(19, ComicPosition.pageIndex(saved.last().href, saved.last().position, saved.last().totalProgression, comic.pages))
        assertFalse(BookFinish.reached(saved.last().totalProgression, length))
    }
}

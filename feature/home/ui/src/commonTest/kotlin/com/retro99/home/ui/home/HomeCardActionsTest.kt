package com.retro99.home.ui.home

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0860: what the Home book card's actions do, by kind of book. */
class HomeCardActionsTest {
    @Test
    fun `an ebook's main action opens the book and a second one listens in the mini-player`() {
        val actions = homeCardActions(BookType.EBOOK)
        assertEquals(HomeCardAction.OpenBook, actions.main)
        assertEquals(HomeCardAction.ListenInMiniPlayer, actions.listen)
    }

    @Test
    fun `a narrated book has the same two actions`() {
        val actions = homeCardActions(BookType.READALOUD)
        assertEquals(HomeCardAction.OpenBook, actions.main)
        assertEquals(HomeCardAction.ListenInMiniPlayer, actions.listen)
    }

    @Test
    fun `an audiobook keeps one action that opens its player as before`() {
        val actions = homeCardActions(BookType.AUDIOBOOK)
        assertEquals(HomeCardAction.OpenBook, actions.main)
        assertNull(actions.listen)
    }
}

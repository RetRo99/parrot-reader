package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OriginFadeTest {
    private fun at(position: Int, href: String = "ch1.xhtml", progression: Double? = null) = PositionUiModel(
        createdAt = null, href = href, type = "text/html", title = null, progression = progression,
        position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    private val origin = at(10)

    private fun run(vararg places: PositionUiModel): OriginFade =
        places.fold(OriginFade()) { fade, place -> fade.next(origin, 1, place) }

    @Test
    fun `the jump's own landing does not count`() {
        val fade = run(at(40))
        assertEquals(0, fade.turns)
        assertFalse(fade.cleared)
    }

    @Test
    fun `swipe-like location changes clear after 3`() {
        assertFalse(run(at(40), at(41), at(42)).cleared)
        val fade = run(at(40), at(41), at(42), at(43))
        assertEquals(3, fade.turns)
        assertTrue(fade.cleared)
    }

    @Test
    fun `the same page again does not count`() {
        val fade = run(at(40), at(40), at(40))
        assertEquals(0, fade.turns)
    }

    @Test
    fun `scroll mode clears after about three pages of scrolling`() {
        val places = (0..12).map { at(40 + it) }.toTypedArray()
        assertTrue(run(*places).cleared)
        // A nudge inside one position (no new page) adds nothing.
        val nudges = (0..30).map { at(40, progression = 0.5 + it * 0.0001) }.toTypedArray()
        assertEquals(0, run(*nudges).turns)
    }

    @Test
    fun `coming back to the origin clears it after a change`() {
        assertTrue(run(at(40), at(41), at(10)).cleared)
    }

    @Test
    fun `a landing on the origin's own page keeps the pill`() {
        assertFalse(run(at(10)).cleared)
    }

    @Test
    fun `a new origin starts a new count`() {
        val first = run(at(40), at(41))
        val second = first.next(at(99), 2, at(60))
        assertEquals(0, second.turns)
        assertFalse(second.cleared)
    }

    @Test
    fun `a chapter change counts and progression stands in when positions are missing`() {
        val noPos = { p: Double, href: String -> at(0, href, p).copy(position = null) }
        assertTrue(run(noPos(0.1, "a"), noPos(0.5, "a"), noPos(0.6, "a"), noPos(0.7, "b")).cleared)
    }

    @Test
    fun `dismissing the jump pill clears that origin and leaves the position`() {
        val state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", jumpOrigin = at(10), searchOrigin = at(5))
        val after = state.withoutOrigin(search = false)
        assertEquals(null, after.jumpOrigin)
        assertEquals(state.copy(jumpOrigin = null), after)
    }

    @Test
    fun `dismissing the search pill clears that origin and leaves the position`() {
        val state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", jumpOrigin = at(10), searchOrigin = at(5))
        val after = state.withoutOrigin(search = true)
        assertEquals(null, after.searchOrigin)
        assertEquals(state.copy(searchOrigin = null), after)
    }

    @Test
    fun `chapter pages count even when the position number does not move`() {
        // Device finding: a chapter page is smaller than one position, so three swipes could show only one new position.
        val landing = at(40)
        var fade = OriginFade().next(origin, 1, landing, chapterPage = 1)
        fade = fade.next(origin, 1, landing, chapterPage = 2)
        fade = fade.next(origin, 1, landing, chapterPage = 3)
        assertFalse(fade.cleared)
        fade = fade.next(origin, 1, landing, chapterPage = 4)
        assertTrue(fade.cleared)
    }

    @Test
    fun `scroll mode reports one chapter page and positions still count`() {
        var fade = OriginFade().next(origin, 1, at(40), chapterPage = 1)
        for (p in listOf(42, 44, 46)) fade = fade.next(origin, 1, at(p), chapterPage = 1)
        assertTrue(fade.cleared)
    }

    @Test
    fun `a new origin equal to the old one starts a new count`() {
        val first = run(at(40), at(41), at(42))
        assertEquals(2, first.turns)
        val again = first.next(origin, 2, at(70))
        assertEquals(0, again.turns)
        assertEquals(at(70), again.reference)
    }

    @Test
    fun `nothing counts until the jump lands`() {
        var fade = OriginFade().next(origin, 1, at(11), landed = false)
        fade = fade.next(origin, 1, at(12), landed = false)
        assertEquals(null, fade.reference)
        fade = fade.next(origin, 1, at(50), landed = true)
        assertEquals(at(50), fade.reference)
        assertEquals(0, fade.turns)
    }

    @Test
    fun `a rebase after a layout setting takes the next place as the base without counting`() {
        var fade = run(at(40)).rebased()
        fade = fade.next(origin, 1, at(60))
        assertEquals(0, fade.turns)
        fade = fade.next(origin, 1, at(61))
        assertEquals(1, fade.turns)
    }

    @Test
    fun `a chapter that repaginates is a new base`() {
        var fade = OriginFade().next(origin, 1, at(40), chapterPage = 4, chapterPages = 20)
        fade = fade.next(origin, 1, at(40), chapterPage = 7, chapterPages = 12)
        assertEquals(0, fade.turns)
        assertEquals(7, fade.referencePage)
        fade = fade.next(origin, 1, at(41), chapterPage = 8, chapterPages = 12)
        assertEquals(1, fade.turns)
    }

    @Test
    fun `a pdf counts its pages by position under one href`() {
        val page = { n: Int -> at(n, href = "pdf") }
        assertTrue(run(page(40), page(41), page(42), page(43)).cleared)
    }
}

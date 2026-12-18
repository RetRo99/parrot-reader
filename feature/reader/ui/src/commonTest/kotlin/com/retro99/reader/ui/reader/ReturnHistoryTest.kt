package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReturnHistoryTest {
    private fun at(position: Int, href: String = "ch1.xhtml", total: Double? = null) = PositionUiModel(
        createdAt = null, href = href, type = "text/html", title = null, progression = null,
        position = position, totalProgression = total, chapterIndex = null, totalChapters = null,
    )

    private val jumpKinds = JumpKind.entries.filter { it.leavesPoint }

    @Test
    fun `every jump kind but a search step leaves a return point`() {
        assertEquals(
            setOf(JumpKind.CONTENTS, JumpKind.MARK, JumpKind.SEARCH, JumpKind.LINK, JumpKind.SCRUB, JumpKind.PAGE, JumpKind.POSITION),
            jumpKinds.toSet(),
        )
        jumpKinds.forEach { kind ->
            val history = ReturnHistory().jumped(at(10), kind)
            assertEquals(listOf(ReturnPoint(at(10), kind)), history.back, "$kind")
            assertEquals(at(10), history.backTarget?.place)
        }
    }

    @Test
    fun `a search result jump leaves a return dot`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.SEARCH)
        assertEquals(at(10), history.backTarget?.place)
    }

    @Test
    fun `stepping to the next search result leaves no second point`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.SEARCH).jumped(at(55), JumpKind.SEARCH_STEP)
        assertEquals(listOf(at(10)), history.back.map { it.place })
    }

    @Test
    fun `separate search landings within one position bucket keep both places`() {
        val origin = at(10).copy(progression = 0.2)
        val firstLanding = at(10).copy(progression = 0.26)
        val secondLanding = at(10).copy(progression = 0.32)
        val history = ReturnHistory().jumped(origin, JumpKind.SEARCH).jumped(firstLanding, JumpKind.SEARCH)

        val firstBack = assertNotNull(history.goBack(secondLanding))
        assertEquals(firstLanding, firstBack.to.place)
        assertEquals(origin, firstBack.history.goBack(firstLanding)?.to?.place)
    }

    @Test
    fun `a jump with no place to leave from changes nothing`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS)
        assertEquals(history, history.jumped(null, JumpKind.CONTENTS))
    }

    @Test
    fun `a jump from the page already on top does not push a second copy`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS).jumped(at(10), JumpKind.SCRUB)
        assertEquals(1, history.back.size)
    }

    @Test
    fun `the same page number in another chapter is another place`() {
        val history = ReturnHistory().jumped(at(10, "a.xhtml"), JumpKind.CONTENTS).jumped(at(10, "b.xhtml"), JumpKind.CONTENTS)
        assertEquals(2, history.back.size)
    }

    @Test
    fun `back goes to the last place left and keeps the place it came from for forward`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS).jumped(at(40), JumpKind.SEARCH)
        val step = assertNotNull(history.goBack(at(90)))
        assertEquals(at(40), step.to.place)
        assertEquals(listOf(at(10)), step.history.back.map { it.place })
        assertEquals(listOf(at(90)), step.history.forward.map { it.place })
        assertEquals(at(90), step.history.forwardTarget?.place)
    }

    @Test
    fun `forward undoes back`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS)
        val back = assertNotNull(history.goBack(at(90)))
        val forward = assertNotNull(back.history.goForward(at(10)))
        assertEquals(at(90), forward.to.place)
        assertEquals(listOf(at(10)), forward.history.back.map { it.place })
        assertTrue(forward.history.forward.isEmpty())
    }

    @Test
    fun `back and forward with nothing to go to answer null`() {
        assertNull(ReturnHistory().goBack(at(1)))
        assertNull(ReturnHistory().goForward(at(1)))
        assertNull(ReturnHistory().jumped(at(10), JumpKind.CONTENTS).goForward(at(1)))
    }

    @Test
    fun `a new jump after a back drops the forward points`() {
        val back = assertNotNull(ReturnHistory().jumped(at(10), JumpKind.CONTENTS).goBack(at(90)))
        assertFalse(back.history.forward.isEmpty())
        val again = back.history.jumped(at(10), JumpKind.SEARCH)
        assertTrue(again.forward.isEmpty())
    }

    @Test
    fun `a search step after a back keeps the forward points`() {
        val back = assertNotNull(ReturnHistory().jumped(at(10), JumpKind.CONTENTS).goBack(at(90)))
        assertEquals(back.history, back.history.jumped(at(33), JumpKind.SEARCH_STEP))
    }

    @Test
    fun `the history is capped and the oldest place goes first`() {
        var history = ReturnHistory()
        repeat(RETURN_HISTORY_CAP + 5) { history = history.jumped(at(it * 10 + 1), JumpKind.CONTENTS) }
        assertEquals(RETURN_HISTORY_CAP, history.back.size)
        assertEquals(at(5 * 10 + 1), history.back.first().place)
        assertEquals(at((RETURN_HISTORY_CAP + 4) * 10 + 1), history.backTarget?.place)
    }

    @Test
    fun `forward is capped too`() {
        var history = ReturnHistory()
        repeat(RETURN_HISTORY_CAP) { history = history.jumped(at(it * 10 + 1), JumpKind.CONTENTS) }
        repeat(RETURN_HISTORY_CAP) { history = assertNotNull(history.goBack(at(500 + it))).history }
        assertTrue(history.forward.size <= RETURN_HISTORY_CAP)
        assertTrue(history.back.isEmpty())
    }

    @Test
    fun `going back by the pill uses up the points from there on and leaves a way forward`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS).jumped(at(40), JumpKind.SCRUB).jumped(at(70), JumpKind.SEARCH)
        val after = history.returnedTo(at(40), at(90))
        assertEquals(listOf(at(10)), after.back.map { it.place })
        assertEquals(listOf(at(90)), after.forward.map { it.place })
    }

    @Test
    fun `a pill uses the matching progression within its position bucket`() {
        val origin = at(10).copy(progression = 0.2)
        val later = at(10).copy(progression = 0.4)
        val here = at(10).copy(progression = 0.6)
        val history = ReturnHistory(back = listOf(ReturnPoint(origin, JumpKind.POSITION), ReturnPoint(later, JumpKind.POSITION)))

        val after = history.returnedTo(origin, here)

        assertTrue(after.back.isEmpty())
        assertEquals(here, after.forwardTarget?.place)
        assertEquals(history, history.returnedTo(at(10).copy(progression = 0.3), here))
    }

    @Test
    fun `a pill origin the history does not hold changes nothing`() {
        val history = ReturnHistory().jumped(at(10), JumpKind.CONTENTS)
        assertEquals(history, history.returnedTo(at(77), at(90)))
    }

    @Test
    fun `a new session starts empty`() {
        val state = ReaderViewState(bookType = com.retro99.books.domain.model.BookType.EBOOK, bookUuid = "book")
        assertEquals(ReturnHistory(), state.returnHistory)
        assertNull(state.returnHistory.backTarget)
    }

    @Test
    fun `the label is the page when the place has one`() {
        assertEquals(ReturnWhere.Page(83), returnWhere(at(83, total = 0.3)))
    }

    @Test
    fun `the label falls back to the book percent`() {
        assertEquals(ReturnWhere.Percent(34), returnWhere(at(0, total = 0.345).copy(position = null)))
    }

    @Test
    fun `the label has nothing to say with neither`() {
        assertEquals(ReturnWhere.Unknown, returnWhere(at(0).copy(position = null, totalProgression = null)))
    }

    private fun inChapter(href: String, progression: Double?) = at(1, href).copy(progression = progression)

    @Test
    fun `the dot sits on the track where the reader left a place in this chapter`() {
        val history = ReturnHistory().jumped(inChapter("ch2.xhtml#a", 0.25), JumpKind.SCRUB)
        assertEquals(0.25f, returnDotAt(history, "ch2.xhtml"))
    }

    @Test
    fun `no dot for a place in another chapter or with no history`() {
        val history = ReturnHistory().jumped(inChapter("ch1.xhtml", 0.25), JumpKind.CONTENTS)
        assertNull(returnDotAt(history, "ch2.xhtml"))
        assertNull(returnDotAt(ReturnHistory(), "ch2.xhtml"))
        assertNull(returnDotAt(history, null))
    }

    @Test
    fun `scrub steps close together are one run and a scrub long after is a new one`() {
        assertFalse(scrubContinuesRun(Long.MIN_VALUE, 5_000))
        assertTrue(scrubContinuesRun(1_000, 1_400))
        assertFalse(scrubContinuesRun(1_000, 1_000 + SCRUB_RUN_GAP_MS + 1))
    }
}

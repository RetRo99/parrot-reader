package com.retro99.reader.ui.navigator

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0165: a text size change deep in a long chapter went back to the place before the new
 * layout stood, and Readium then kept the page number: the reader showed other text.
 */
class LayoutSettleTest {

    /** A chapter that is laid out again [settlesAt] ms after the change; [go] lands by the layout of that moment. */
    private class Chapter(val settlesAt: Long, val now: () -> Long) {
        val pages get() = if (now() < settlesAt) 60 else 83
        var shownPage = 36 // Readium keeps the page number when it lays out again
        var goes = 0

        /** The words of page 36 of 60 are on page [pagesNew] of 83 once it has settled. */
        fun go() {
            goes++
            shownPage = if (pages == 83) 49 else 36
        }
    }

    @Test
    fun `the place is found again once a long chapter has been laid out again`() = runTest {
        val chapter = Chapter(settlesAt = 900) { currentTime }

        // the first go comes 300 ms after the change, before the layout stands
        kotlinx.coroutines.delay(300)
        keepPlaceAfterLayout(go = chapter::go, layout = { chapter.pages.toString() })

        assertEquals(49, chapter.shownPage)
    }

    @Test
    fun `a chapter that stands still is gone back to without waiting for ever`() = runTest {
        val chapter = Chapter(settlesAt = 0) { currentTime }
        keepPlaceAfterLayout(go = chapter::go, layout = { chapter.pages.toString() })

        assertEquals(49, chapter.shownPage)
        assertEquals(true, currentTime < 1_500, "waited $currentTime ms")
    }

    @Test
    fun `a layout that never stops changing is not waited for beyond the timeout`() = runTest {
        var size = 0
        keepPlaceAfterLayout(go = {}, layout = { (size++).toString() })

        assertEquals(true, currentTime <= 3_200, "waited $currentTime ms")
    }

    private class Reader(var relations: ArrayDeque<String?>, val edge: String = "mid") {
        var held = true
        var paginated = true
        val moves = mutableListOf<Boolean>()
        var relationReads = 0

        suspend fun nudge(afterMove: () -> Unit = {}) = nudgeToPlace(
            relation = { relationReads++; relations.removeFirstOrNull() },
            held = { held },
            paginated = { paginated },
            edge = { edge },
            move = { forward -> moves += forward; afterMove() },
        )
    }

    /** Readium's text search can land a page late where the place's words straddle a page break (seen on the Fold 3). */
    @Test
    fun `a page that is late for the place is moved back until the place is on it`() = runTest {
        val reader = Reader(ArrayDeque(listOf("before", "before", "on")))
        reader.nudge()
        assertEquals(listOf(false, false), reader.moves)
    }

    @Test
    fun `a page that is early for the place is moved forward`() = runTest {
        val reader = Reader(ArrayDeque(listOf("after", "on")))
        reader.nudge()
        assertEquals(listOf(true), reader.moves)
    }

    @Test
    fun `a place that is on the page or not found does not move it`() = runTest {
        val on = Reader(ArrayDeque(listOf("on")))
        on.nudge()
        val missing = Reader(ArrayDeque(listOf(null)))
        missing.nudge()
        assertEquals(emptyList(), on.moves + missing.moves)
    }

    @Test
    fun `the place is never chased for more than three pages`() = runTest {
        val reader = Reader(ArrayDeque(List(10) { "before" }))
        reader.nudge()
        assertEquals(3, reader.moves.size)
    }

    @Test
    fun `a turn by the reader in the middle of a nudge stops it`() = runTest {
        val reader = Reader(ArrayDeque(List(10) { "before" }))
        reader.nudge(afterMove = { reader.held = false }) // the person turns the page as the first step lands
        assertEquals(1, reader.moves.size)
    }

    @Test
    fun `a turn while the page script runs moves nothing`() = runTest {
        val reader = Reader(ArrayDeque(listOf("before")))
        val moves = mutableListOf<Boolean>()
        nudgeToPlace(
            relation = { reader.held = false; "before" }, // the reader touches the page while the script answers
            held = { reader.held },
            paginated = { true },
            edge = { "mid" },
            move = { moves += it },
        )
        assertEquals(emptyList(), moves)
    }

    @Test
    fun `scroll mode is not nudged`() = runTest {
        val reader = Reader(ArrayDeque(listOf("before", "after")))
        reader.paginated = false
        reader.nudge()
        assertEquals(0, reader.relationReads)
        assertEquals(emptyList(), reader.moves)
    }

    @Test
    fun `the first page of a chapter is not moved back and the last not forward`() = runTest {
        val first = Reader(ArrayDeque(listOf("before")), edge = "first")
        first.nudge()
        val last = Reader(ArrayDeque(listOf("after")), edge = "last")
        last.nudge()
        val only = Reader(ArrayDeque(listOf("before", "after")), edge = "only")
        only.nudge()
        assertEquals(emptyList(), first.moves + last.moves + only.moves)

        // the other way is allowed
        val firstForward = Reader(ArrayDeque(listOf("after", "on")), edge = "first")
        firstForward.nudge()
        assertEquals(listOf(true), firstForward.moves)
    }

    /**
     * A right-to-left book turns its pages to the left, but the words come later on later pages as
     * ever: "after" must go forward in reading order (Readium's goForward), whatever side that is.
     */
    @Test
    fun `a right to left book is stepped in reading order`() = runTest {
        val pageOfPlace = 5
        var page = 7 // reading order, shown late
        val physicalDirection = mutableListOf<String>()
        nudgeToPlace(
            relation = { if (page > pageOfPlace) "before" else if (page < pageOfPlace) "after" else "on" },
            held = { true },
            paginated = { true },
            edge = { "mid" },
            move = { forward ->
                page += if (forward) 1 else -1
                physicalDirection += if (forward) "left" else "right" // rtl: forward turns left
            },
        )
        assertEquals(5, page)
        assertEquals(listOf("right", "right"), physicalDirection)
    }
}

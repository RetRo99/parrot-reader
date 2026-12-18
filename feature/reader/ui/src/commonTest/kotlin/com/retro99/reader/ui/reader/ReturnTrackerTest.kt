package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** QA-BUG-0724 holds for the Book panel and the return dot: a jump from them moves the read-aloud start. */
class ReturnTrackerTest {
    private fun at(position: Int) = PositionUiModel(
        createdAt = null, href = "ch1.xhtml", type = "text/html", title = null, progression = null,
        position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    @Test
    fun `a jump from the Book panel is a deliberate jump for read aloud`() {
        listOf(JumpKind.CONTENTS, JumpKind.MARK, JumpKind.SEARCH, JumpKind.SEARCH_STEP, JumpKind.LINK, JumpKind.SCRUB).forEach { kind ->
            var deliberate = 0
            ReturnTracker { deliberate++ }.jumped(at(10), kind)
            assertEquals(1, deliberate, "$kind")
        }
    }

    @Test
    fun `a jump is deliberate even with no place to leave`() {
        var deliberate = 0
        val tracker = ReturnTracker { deliberate++ }
        tracker.jumped(null, JumpKind.CONTENTS)
        assertEquals(1, deliberate)
        assertNull(tracker.history.backTarget)
    }

    @Test
    fun `back and forward are deliberate jumps`() {
        var deliberate = 0
        val tracker = ReturnTracker { deliberate++ }
        tracker.jumped(at(10), JumpKind.CONTENTS)
        assertEquals(at(10), assertNotNull(tracker.back(at(90))).place)
        assertEquals(at(90), assertNotNull(tracker.forward(at(10))).place)
        assertEquals(3, deliberate)
    }

    @Test
    fun `back with nothing to go to is no jump`() {
        var deliberate = 0
        val tracker = ReturnTracker { deliberate++ }
        assertNull(tracker.back(at(1)))
        assertNull(tracker.forward(at(1)))
        assertEquals(0, deliberate)
    }

    @Test
    fun `the tracker keeps the history the jumps made`() {
        val tracker = ReturnTracker { }
        tracker.jumped(at(10), JumpKind.CONTENTS)
        tracker.jumped(at(40), JumpKind.SEARCH)
        assertEquals(listOf(at(10), at(40)), tracker.history.back.map { it.place })
        tracker.back(at(90))
        assertEquals(listOf(at(10)), tracker.history.back.map { it.place })
        assertEquals(listOf(at(90)), tracker.history.forward.map { it.place })
    }
}

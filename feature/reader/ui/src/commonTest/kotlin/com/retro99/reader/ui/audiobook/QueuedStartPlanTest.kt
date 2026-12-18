package com.retro99.reader.ui.audiobook

import com.retro99.books.domain.BookFinishMark
import com.retro99.reader.domain.audio.buildAudiobookPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueuedStartPlanTest {
    private val durations = listOf(100_000L, 100_000L)
    private fun at(track: Int, offsetMs: Long) = buildAudiobookPosition("b", "s", track, offsetMs, 2, durations, timestamp = 1)

    @Test
    fun `a book part way through resumes where it was and keeps no mark to clear`() {
        val saved = at(0, 50_000)
        assertEquals(QueuedStartPlan(saved, clearFinishMark = false), queuedStartPlan(saved, null))
    }

    @Test
    fun `a book with no saved place starts at the beginning`() {
        assertEquals(QueuedStartPlan(null, clearFinishMark = false), queuedStartPlan(null, null))
    }

    @Test
    fun `a book played to its end starts over and its finished mark goes`() {
        val plan = queuedStartPlan(at(1, 100_000), BookFinishMark(finished = true, atMillis = 5))
        assertNull(plan.resumeFrom)
        assertTrue(plan.clearFinishMark)
    }

    @Test
    fun `a book marked finished by hand starts over too`() {
        val plan = queuedStartPlan(at(0, 20_000), BookFinishMark(finished = true, atMillis = 5))
        assertNull(plan.resumeFrom)
        assertTrue(plan.clearFinishMark)
    }

    @Test
    fun `a book at its end with no mark starts over and has nothing to clear`() {
        val plan = queuedStartPlan(at(1, 100_000), null)
        assertNull(plan.resumeFrom)
        assertFalse(plan.clearFinishMark)
    }

    @Test
    fun `a book marked unread resumes where it was`() {
        val saved = at(0, 20_000)
        assertEquals(QueuedStartPlan(saved, clearFinishMark = false), queuedStartPlan(saved, BookFinishMark(finished = false, atMillis = 5)))
    }

    @Test
    fun `only a metered connection without a yes waits for the person`() {
        assertTrue(needsMobileDataAnswer(metered = true, allowed = false))
        assertFalse(needsMobileDataAnswer(metered = true, allowed = true))
        assertFalse(needsMobileDataAnswer(metered = false, allowed = false))
    }

    @Test
    fun `Listen on a book saved at its end starts it over`() {
        val plan = openStartPlan(at(1, 100_000), null)
        assertNull(plan.resumeFrom)
    }

    @Test
    fun `Listen on a book marked finished starts it over and its mark goes`() {
        val plan = openStartPlan(at(0, 20_000), BookFinishMark(finished = true, atMillis = 5))
        assertNull(plan.resumeFrom)
        assertTrue(plan.clearFinishMark)
    }

    @Test
    fun `Listen on a book part way through resumes where it was`() {
        val saved = at(0, 50_000)
        assertEquals(QueuedStartPlan(saved, clearFinishMark = false), openStartPlan(saved, null))
    }
}

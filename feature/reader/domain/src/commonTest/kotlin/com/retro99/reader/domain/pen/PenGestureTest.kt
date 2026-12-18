package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PenGestureTest {
    @Test
    fun `a pass through touch is not claimed`() {
        val g = PenGesture()
        assertFalse(g.down(PenAction.PassThrough, page = 1, boardReady = true))
        assertEquals(GestureState.Idle, g.state)
    }

    @Test
    fun `a touch with no page or no board is claimed and ignored`() {
        val noPage = PenGesture()
        assertTrue(noPage.down(PenAction.Draw, page = null, boardReady = true))
        assertEquals(GestureState.Ignoring, noPage.state)
        val noBoard = PenGesture()
        assertTrue(noBoard.down(PenAction.Draw, page = 2, boardReady = false))
        assertEquals(GestureState.Ignoring, noBoard.state)
    }

    @Test
    fun `lifting after drawing commits and a lone lift with no points discards`() {
        val g = PenGesture()
        g.down(PenAction.Draw, 3, true)
        assertEquals(3, g.page)
        assertEquals(GestureOutcome.Commit, g.up(points = 5, erased = 0))
        assertEquals(GestureState.Ignoring, g.state)
        g.reset()
        g.down(PenAction.Draw, 3, true)
        assertEquals(GestureOutcome.Discard, g.up(points = 0, erased = 0))
    }

    @Test
    fun `lifting after erasing commits only when something was touched`() {
        val g = PenGesture()
        g.down(PenAction.Erase, 1, true)
        assertEquals(GestureOutcome.Commit, g.up(points = 0, erased = 2))
        g.reset()
        g.down(PenAction.Erase, 1, true)
        assertEquals(GestureOutcome.Discard, g.up(points = 0, erased = 0))
    }

    @Test
    fun `a cancelled real stroke is kept and a cancelled touch that never became a stroke is not`() {
        val real = PenGesture()
        real.down(PenAction.Draw, 1, true)
        assertEquals(GestureOutcome.Commit, real.cancel(points = 12))
        assertEquals(GestureState.Idle, real.state)
        val dot = PenGesture()
        dot.down(PenAction.Draw, 1, true)
        assertEquals(GestureOutcome.Discard, dot.cancel(points = 1))
    }

    @Test
    fun `a cancelled erase is dropped`() {
        val g = PenGesture()
        g.down(PenAction.Erase, 1, true)
        assertEquals(GestureOutcome.Discard, g.cancel(points = 0))
    }
}

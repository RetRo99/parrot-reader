package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import com.retro99.base.ui.compose.GuideEvents
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0891: the middle tap's bars must not wait for the double-tap window; a page turn still does. */
class ZoneTapPlanTest {

    private val window = 300
    private val never = Long.MAX_VALUE / 2

    private fun plan(
        detect: Boolean = true,
        since: Long = never,
        undoable: Boolean = true,
        lastRanNow: Boolean = false,
    ) = planZoneTap(detect, since, window, undoable, lastRanNow)

    @Test
    fun `without double-tap detection every tap runs at once`() {
        assertEquals(ZoneTapStep.NOW, plan(detect = false, undoable = true))
        assertEquals(ZoneTapStep.NOW, plan(detect = false, undoable = false))
    }

    @Test
    fun `a first tap that only moves the bars runs at once and can be taken back`() {
        assertEquals(ZoneTapStep.NOW_UNDOABLE, plan(undoable = true))
    }

    @Test
    fun `a first tap that turns the page waits for the window`() {
        assertEquals(ZoneTapStep.AFTER_WINDOW, plan(undoable = false))
    }

    @Test
    fun `a second tap inside the window drops a held first tap`() {
        assertEquals(ZoneTapStep.DOUBLE, plan(since = 120, undoable = false, lastRanNow = false))
    }

    @Test
    fun `a second tap inside the window takes back a first tap that already ran`() {
        assertEquals(ZoneTapStep.DOUBLE_UNDO, plan(since = 120, undoable = true, lastRanNow = true))
    }

    @Test
    fun `a bars tap that follows a held page turn is the second tap of a double tap`() {
        assertEquals(ZoneTapStep.DOUBLE, plan(since = 200, undoable = true, lastRanNow = false))
    }

    @Test
    fun `a tap exactly one window after the last is a first tap again`() {
        assertEquals(ZoneTapStep.NOW_UNDOABLE, plan(since = 300, undoable = true, lastRanNow = true))
        assertEquals(ZoneTapStep.AFTER_WINDOW, plan(since = 300, undoable = false))
    }

    @Test
    fun `the last tap just inside the window still counts`() {
        assertEquals(ZoneTapStep.DOUBLE_UNDO, plan(since = 299, undoable = true, lastRanNow = true))
    }
}

/** Round 2, item 2: the take-back of a bars tap must not be seen on the double tap it speeds up. */
class BarsTapTest {
    @Test
    fun `a tap that only moves the bars runs at once on a normal screen`() {
        assertTrue(barsTapRunsAtOnce(onlyMovesBars = true, isEink = false, screenReaderOn = false))
    }

    @Test
    fun `a tap that does more than move the bars never runs at once`() {
        assertFalse(barsTapRunsAtOnce(onlyMovesBars = false, isEink = false, screenReaderOn = false))
    }

    @Test
    fun `e-ink keeps the old wait`() {
        assertFalse(barsTapRunsAtOnce(onlyMovesBars = true, isEink = true, screenReaderOn = false), "an e-ink screen would show the flash undrawn")
    }

    @Test
    fun `TalkBack keeps the old wait`() {
        assertFalse(barsTapRunsAtOnce(onlyMovesBars = true, isEink = false, screenReaderOn = true))
    }

    @Test
    fun `the bars fade starts late while double taps are told apart so a take-back is not seen`() {
        assertEquals(BARS_FADE_DELAY_MS, barsFadeDelayMs(detectDoubleTaps = true, isEink = false, screenReaderOn = false))
        assertTrue(BARS_FADE_DELAY_MS in 60..200)
    }

    @Test
    fun `the bars fade starts at once when nothing can be taken back or there is no fade`() {
        assertEquals(0, barsFadeDelayMs(detectDoubleTaps = false, isEink = false, screenReaderOn = false))
        assertEquals(0, barsFadeDelayMs(detectDoubleTaps = true, isEink = true, screenReaderOn = false))
    }

    @Test
    fun `TalkBack gets no fade delay on a show or a hide`() {
        assertEquals(0, barsFadeDelayMs(detectDoubleTaps = true, isEink = false, screenReaderOn = true), "TalkBack has no double tap to wait for")
    }

    @Test
    fun `the fade delay applies in exactly the modes where a bars tap runs at once and can be taken back`() {
        for (detect in listOf(false, true)) for (eink in listOf(false, true)) for (talkBack in listOf(false, true)) {
            val canBeTakenBack = detect && barsTapRunsAtOnce(onlyMovesBars = true, isEink = eink, screenReaderOn = talkBack)
            assertEquals(
                if (canBeTakenBack) BARS_FADE_DELAY_MS else 0,
                barsFadeDelayMs(detect, eink, talkBack),
                "doubleTaps=$detect eink=$eink talkBack=$talkBack",
            )
        }
    }

    @Test
    fun `a read-aloud start on its way does not bring hidden bars up`() {
        assertFalse(barsForcedUp(startPending = true, sleepPrompt = false), "a sentence double tap raised the bars while the voice loads")
    }

    @Test
    fun `the sleep timer prompt still brings the bars up`() {
        assertTrue(barsForcedUp(startPending = false, sleepPrompt = true))
        assertTrue(barsForcedUp(startPending = true, sleepPrompt = true))
    }

    @Test
    fun `nothing pending and no prompt leaves the bars alone`() {
        assertFalse(barsForcedUp(startPending = false, sleepPrompt = false))
    }
}

/** Round 3, item 4: the take-back of a bars tap puts back the bars AND the time they were last used (the auto-hide clock). */
class BarsTapUndoTest {
    @Test
    fun `the take-back gives back whether the bars were shown and when they were last used`() {
        val undo = BarsTapUndo()
        undo.ran(visible = false, lastInteractionMs = 1_234L)

        assertEquals(BarsBefore(visible = false, lastInteractionMs = 1_234L), undo.takeBack())
    }

    @Test
    fun `the take-back of bars that were shown restores the earlier time and not zero`() {
        val undo = BarsTapUndo()
        undo.ran(visible = true, lastInteractionMs = 9_000L)

        assertEquals(9_000L, undo.takeBack()?.lastInteractionMs)
    }

    @Test
    fun `a second take-back with no tap in between changes nothing`() {
        val undo = BarsTapUndo()
        undo.ran(visible = true, lastInteractionMs = 5L)
        undo.takeBack()

        assertNull(undo.takeBack())
    }

    @Test
    fun `a take-back with no tap before it changes nothing`() {
        assertNull(BarsTapUndo().takeBack())
    }

    @Test
    fun `the newest tap is the one taken back`() {
        val undo = BarsTapUndo()
        undo.ran(visible = true, lastInteractionMs = 1L)
        undo.ran(visible = false, lastInteractionMs = 2L)

        assertEquals(BarsBefore(false, 2L), undo.takeBack())
    }
}

/** QA-BUG-2710: a page tap that moves the bars dismisses the bars' tip, once the tap is final. */
@OptIn(ExperimentalCoroutinesApi::class)
class BarsTapTipTest {
    private class FakeGuide : GuideEvents {
        var taps = 0
        override fun event(name: String) = Unit
        override fun voiceReady(ready: Boolean) = Unit
        override fun willTeach(id: String) = false
        override fun tipTapped() { taps++ }
        @Composable override fun HintSlot(id: String) = Unit
    }

    private fun TestScope.setup() = FakeGuide().let { it to BarsTapTip(it, backgroundScope) }

    @Test
    fun `a bars tap that runs at once and is not taken back dismisses the tip after the window`() = runTest {
        val (guide, tip) = setup()
        tip.tapped(movesBars = true, undoable = true, windowMs = 300)
        runCurrent(); assertEquals(0, guide.taps)
        advanceTimeBy(301); runCurrent(); assertEquals(1, guide.taps)
    }

    @Test
    fun `a double tap that takes the bars tap back leaves the tip up`() = runTest {
        val (guide, tip) = setup()
        tip.tapped(movesBars = true, undoable = true, windowMs = 300)
        advanceTimeBy(100); tip.undone()
        advanceTimeBy(1000); runCurrent(); assertEquals(0, guide.taps)
    }

    @Test
    fun `a bars tap held for the window is final at once`() = runTest {
        val (guide, tip) = setup()
        tip.tapped(movesBars = true, undoable = false, windowMs = 300)
        assertEquals(1, guide.taps)
    }

    @Test
    fun `a tap that does not move the bars never dismisses`() = runTest {
        val (guide, tip) = setup()
        tip.tapped(movesBars = false, undoable = false, windowMs = 300)
        tip.tapped(movesBars = false, undoable = true, windowMs = 300)
        advanceTimeBy(1000); runCurrent(); assertEquals(0, guide.taps)
    }

    @Test
    fun `the find bar and pinned bars and an already hidden bar are not bars taps`() {
        assertTrue(tapMovesBars(PageTap.TOGGLE_BARS, searchActive = false, persistentControls = false, barsVisible = false))
        assertTrue(tapMovesBars(PageTap.HIDE_BARS, searchActive = false, persistentControls = false, barsVisible = true))
        assertFalse(tapMovesBars(PageTap.TOGGLE_BARS, searchActive = true, persistentControls = false, barsVisible = true))
        assertFalse(tapMovesBars(PageTap.TOGGLE_BARS, searchActive = false, persistentControls = true, barsVisible = true))
        assertFalse(tapMovesBars(PageTap.HIDE_BARS, searchActive = false, persistentControls = false, barsVisible = false))
        assertFalse(tapMovesBars(PageTap.NEXT, searchActive = false, persistentControls = false, barsVisible = true))
    }

    @Test
    fun `a showing tip holds the bars up and nothing else does`() {
        assertTrue(controlsHeld(false, false, false, false, false, tipShowing = true))
        assertFalse(controlsHeld(false, false, false, false, false, tipShowing = false))
    }
}

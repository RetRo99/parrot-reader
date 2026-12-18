package com.retro99.reader.ui.navigator

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Play starts from a position once; after that Pause and Play pause and resume. */
class PlayTapsTest {

    /** A start that ran at once inside launch: already complete when it is handed over. */
    private fun ranAtOnce() = Job().apply { complete() }

    /** Like the controller's Main.immediate scope: a launch runs at once until it suspends. A failed start is only logged. */
    private fun immediateScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    @Test
    fun `play pause play resumes instead of starting again`() {
        val taps = PlayTaps()
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
        taps.launched(ranAtOnce())
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
        assertEquals(PlayTap.Resume, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `a start that ran at once leaves nothing pending so Pause still works after a reset`() {
        // Review 2026-11-03: Play then Pause then a page report (reset) then Play; the finished start stayed pending and every tap waited.
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val first = ranAtOnce()
        taps.finished(first, played = true) // its finally runs inside launch, before launched()
        taps.launched(first)
        taps.started = false // resetPlaybackState while paused
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
        val second = ranAtOnce()
        taps.finished(second, played = true)
        taps.launched(second)
        assertFalse(taps.starting)
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
    }

    @Test
    fun `a second tap while the first start still waits neither cancels it nor resumes the old chapter`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val waiting = Job()
        taps.launched(waiting)
        assertEquals(PlayTap.Wait, taps.tap(isPlaying = false, chapterEndPause = false))
        assertEquals(PlayTap.Wait, taps.tap(isPlaying = false, chapterEndPause = false))
        assertTrue(waiting.isActive)
        waiting.complete()
        taps.finished(waiting, played = true)
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
    }

    @Test
    fun `cancelling a waiting start drops it and the next Play starts afresh`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val waiting = Job()
        taps.launched(waiting)
        taps.cancelPending()
        assertTrue(waiting.isCancelled)
        taps.finished(waiting, played = false)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `an old start finishing late does not clear a newer waiting start`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val old = Job()
        taps.launched(old)
        taps.cancelPending()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.launched(Job())
        taps.finished(old, played = false)
        assertEquals(PlayTap.Wait, taps.tap(isPlaying = false, chapterEndPause = false))
        assertTrue(taps.starting)
    }

    @Test
    fun `a chapter end pause plays from the chapter start and then resumes`() {
        val taps = PlayTaps()
        assertEquals(PlayTap.ChapterStart, taps.tap(isPlaying = false, chapterEndPause = true))
        assertEquals(PlayTap.Resume, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `a start that failed lets the next Play start again instead of resuming`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val failing = Job()
        taps.launched(failing)
        taps.finished(failing, played = false) // threw before playing; not cancelled
        assertFalse(taps.starting)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `a start that failed inside launch also lets the next Play start again`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        val failing = Job()
        taps.finished(failing, played = false) // its finally runs inside launch while the Job is still active
        failing.completeExceptionally(IllegalStateException("no player"))
        taps.launched(failing)
        assertFalse(taps.starting)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `start that plays at once inside launch leaves Pause working after a reset`() {
        val taps = PlayTaps()
        val scope = immediateScope()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.start(scope) {}
        assertFalse(taps.starting)
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
        taps.started = false // a page report while paused
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
        taps.start(scope) {}
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
    }

    @Test
    fun `start that waits makes taps wait until it plays`() {
        val taps = PlayTaps()
        val preparation = Job()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.start(immediateScope()) { preparation.join() }
        assertTrue(taps.starting)
        assertEquals(PlayTap.Wait, taps.tap(isPlaying = false, chapterEndPause = false))
        preparation.complete()
        assertFalse(taps.starting)
        assertEquals(PlayTap.Resume, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `start that throws at once lets the next Play start again`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.start(immediateScope()) { throw IllegalStateException("no player") }
        assertFalse(taps.starting)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `start that throws after waiting lets the next Play start again`() {
        val taps = PlayTaps()
        val preparation = Job()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.start(immediateScope()) { preparation.join(); throw IllegalStateException("no player") }
        preparation.complete()
        assertFalse(taps.starting)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `start cancelled by Pause lets the next Play start again`() {
        val taps = PlayTaps()
        taps.tap(isPlaying = false, chapterEndPause = false)
        taps.start(immediateScope()) { awaitCancellation() }
        taps.cancelPending()
        assertFalse(taps.starting)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }
}

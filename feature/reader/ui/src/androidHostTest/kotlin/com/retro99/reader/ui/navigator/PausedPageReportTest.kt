package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0106 through the controller's own classes: PageFollow.route, resetsStart and PlayTaps, in the order
 * onBookLocationChanged and togglePlayback use them. The same page reported again while paused must leave Play a resume.
 */
class PausedPageReportTest {
    private val follow = PageFollow()
    private val taps = PlayTaps()
    private var previous: String? = null

    private fun report(href: String, sentence: String?, playing: Boolean) {
        val change = follow.route(
            previousHref = previous,
            locator = LocatorState(href = href, type = "", title = null, progression = null, position = null, totalProgression = null, fragments = null),
            visibleSentenceId = sentence,
            follow = {},
            changeChapter = { _, _ -> },
        )
        previous = href
        // resetPlaybackState: only while paused and not starting
        if (resetsStart(change) && !playing && !taps.starting) taps.started = false
    }

    private fun startAndPause() {
        report("ch2.xhtml", "s1", playing = false)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
        taps.launched(Job().apply { complete() })
        assertEquals(PlayTap.Pause, taps.tap(isPlaying = true, chapterEndPause = false))
    }

    @Test
    fun `the same page reported while paused keeps Play a resume`() {
        startAndPause()
        report("ch2.xhtml", "s1", playing = false)
        report("ch2.xhtml", "s1", playing = false)
        assertEquals(PlayTap.Resume, taps.tap(isPlaying = false, chapterEndPause = false))
    }

    @Test
    fun `a turned page while paused makes Play start from it`() {
        startAndPause()
        report("ch2.xhtml", "s5", playing = false)
        assertEquals(PlayTap.Start, taps.tap(isPlaying = false, chapterEndPause = false))
    }
}

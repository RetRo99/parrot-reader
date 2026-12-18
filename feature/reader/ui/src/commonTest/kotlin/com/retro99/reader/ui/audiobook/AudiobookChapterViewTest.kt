package com.retro99.reader.ui.audiobook

import com.retro99.server.api.audio.AudioChapter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudiobookChapterViewTest {
    private val chapters = listOf(
        AudioChapter("Opening", 0, 600_000),
        AudioChapter("The sea", 600_000, 1_500_000),
        AudioChapter("Home", 1_500_000, 2_000_000),
    )

    private fun player(trackIndex: Int, positionMs: Long, speed: Float = 1f, trackCount: Int = 2) = AudioPlayerState(
        trackTitles = List(trackCount) { "0${it + 1}" },
        currentTrackIndex = trackIndex,
        trackCount = trackCount,
        currentPositionMs = positionMs,
        totalDurationMs = 1_000_000,
        playbackSpeed = speed,
        bookTimeLeftMs = 777,
    )

    private val durations = listOf(1_000_000L, 1_000_000L)

    @Test
    fun `without chapters the screen shows files and nothing changes`() {
        val state = player(0, 5)
        assertNull(activeChapterTimeline(emptyList(), durations, 2, 0, 5))
        assertEquals(state, state.byChapter(null))
        assertFalse(state.byChapter(null).byChapter)
    }

    @Test
    fun `with chapters the list the count the position and the length are the chapter's`() {
        // File 2 at 100 s is book time 1 100 s: inside "The sea", 500 s into it.
        val timeline = activeChapterTimeline(chapters, durations, 2, 1, 100_000)
        val view = player(1, 100_000).byChapter(timeline)
        assertTrue(view.byChapter)
        assertEquals(listOf("Opening", "The sea", "Home"), view.trackTitles)
        assertEquals(1, view.currentTrackIndex)
        assertEquals(3, view.trackCount)
        assertEquals(500_000, view.currentPositionMs)
        assertEquals(900_000, view.totalDurationMs)
        assertEquals(400_000, view.chapterTimeLeftMs)
        assertEquals(777L, view.bookTimeLeftMs)
    }

    @Test
    fun `the time left in the chapter follows the speed`() {
        val view = player(1, 100_000, speed = 2f).byChapter(activeChapterTimeline(chapters, durations, 2, 1, 100_000))
        assertEquals(200_000, view.chapterTimeLeftMs)
    }

    @Test
    fun `a single file needs no file lengths`() {
        val timeline = activeChapterTimeline(chapters, null, 1, 0, 1_600_000)
        assertNotNull(timeline)
        assertEquals(2, player(0, 1_600_000, trackCount = 1).byChapter(timeline).currentTrackIndex)
    }

    @Test
    fun `several files whose lengths are not known show the files`() {
        assertNull(activeChapterTimeline(chapters, null, 2, 1, 100_000))
    }
}

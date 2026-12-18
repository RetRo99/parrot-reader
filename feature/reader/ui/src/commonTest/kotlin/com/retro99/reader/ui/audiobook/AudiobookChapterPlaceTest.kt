package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.audio.audiobookResumeTarget
import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.ui.playback.SmartRewind
import com.retro99.server.api.audio.AudioChapter
import com.retro99.server.api.audio.ChapterTimeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class AudiobookChapterPlaceTest {
    // Two files of 20 min; chapters at 0, 8, 25 (inside the second file) and 33 minutes.
    private val min = 60_000L
    private val durations = listOf(20 * min, 20 * min)
    private val chapters = listOf(
        AudioChapter("One", 0, 8 * min),
        AudioChapter("Two", 8 * min, 25 * min),
        AudioChapter("Three", 25 * min, 33 * min),
        AudioChapter("Four", 33 * min, 40 * min),
    )
    private val timeline = ChapterTimeline(chapters, durations, 2)

    @Test
    fun `a position saved as a file and an offset restores to the same chapter`() {
        for ((track, offset, chapter) in listOf(Triple(0, 3 * min, 0), Triple(0, 19 * min, 1), Triple(1, 6 * min, 2), Triple(1, 15 * min, 3))) {
            val saved = buildAudiobookPosition("b", "s", track, offset, 2, durations, 1L)
            val (restoredTrack, restoredOffset) = assertNotNull(audiobookResumeTarget(saved, durations, 2))
            assertEquals(track to offset, restoredTrack to restoredOffset)
            assertEquals(chapter, timeline.indexAt(assertNotNull(timeline.bookTimeMs(restoredTrack, restoredOffset))))
        }
    }

    @Test
    fun `a position saved before chapters with only a file and an offset restores to the same time`() {
        val old = buildAudiobookPosition("b", "s", 1, 6 * min, 2, null, 1L)
        assertEquals(1 to 6 * min, audiobookResumeTarget(old, null, 2))
        assertEquals(1 to 6 * min, audiobookResumeTarget(old, durations, 2))
    }

    @Test
    fun `smart rewind at the start of a chapter lands in the end of the one before`() {
        // Paused at chapter Two's start (8 min, file 1); a long pause rewinds 15 s.
        val resumed = SmartRewind.resumePositionMs(8 * min + 2_000, 11 * min)
        assertEquals(8 * min + 2_000 - SmartRewind.LONG_REWIND_MS, resumed)
        assertEquals(0, timeline.indexAt(assertNotNull(timeline.bookTimeMs(0, resumed))))
    }

    @Test
    fun `the sleep timer's rewind across a chapter boundary lands in the right chapter`() {
        // Chapter Three starts 5 min into file 2; the timer stopped 3 s in and rewinds 15 s: back in Two, 12 s before the start.
        val stoppedAt = 5 * min + 3_000
        val back = (stoppedAt - SmartRewind.LONG_REWIND_MS).coerceAtLeast(0L)
        val time = assertNotNull(timeline.bookTimeMs(1, back))
        assertEquals(1, timeline.indexAt(time))
        assertEquals(25 * min - 12_000, time)
    }
}

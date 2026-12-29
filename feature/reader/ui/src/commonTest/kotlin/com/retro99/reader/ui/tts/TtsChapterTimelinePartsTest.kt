package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The chapter position a lock screen shows: pinned for a whole sentence, then for one made in parts (long-sentence-parts-phones). */
class TtsChapterTimelinePartsTest {
    private val timeline = TtsChapterTimeline.estimate(
        sentences = listOf(TtsSentence(0, "p0", "1234567890"), TtsSentence(1, "p1", "1234567890")), speechRate = 1f,
    ).withSentenceDuration(0, 10_000L).withSentenceDuration(1, 4_000L)

    @Test
    fun `a whole sentence gives the numbers it always gave`() {
        assertEquals(0L, timeline.chapterPositionMs(0, 0L, 8_000L))
        assertEquals(2_500L, timeline.chapterPositionMs(0, 2_000L, 8_000L))
        assertEquals(10_000L, timeline.chapterPositionMs(0, 9_000L, 8_000L))
        assertEquals(10_000L, timeline.chapterPositionMs(1, 0L, 0L))
        assertEquals(12_000L, timeline.chapterPositionMs(1, 1_000L, 2_000L))
    }

    @Test
    fun `no offset means the whole sentence whatever the speed`() {
        assertEquals(timeline.chapterPositionMs(0, 2_000L, 8_000L), timeline.chapterPositionMs(0, 2_000L, 8_000L, speed = 1.5f))
    }

    @Test
    fun `a later part continues from where the earlier parts ended and never goes back across the cut`() {
        val endOfPart1 = timeline.chapterPositionMs(0, 4_000L, 4_000L, partStartMs = 0L)
        val startOfPart2 = timeline.chapterPositionMs(0, 0L, 5_000L, partStartMs = 4_000L)
        assertEquals(4_000L, endOfPart1)
        assertEquals(4_000L, startOfPart2)
        assertTrue(timeline.chapterPositionMs(0, 1_000L, 5_000L, partStartMs = 4_000L) > startOfPart2)
    }

    @Test
    fun `the offset is raw speech so the speed turns it into heard time and the sentence is never passed`() {
        assertEquals(2_000L, timeline.chapterPositionMs(0, 0L, 5_000L, partStartMs = 3_000L, speed = 1.5f))
        assertEquals(10_000L, timeline.chapterPositionMs(0, 5_000L, 5_000L, partStartMs = 30_000L))
    }
}

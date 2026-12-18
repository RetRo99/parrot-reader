package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreparedPlaybackTimelineTest {

    @Test
    fun `sentence durations are scaled by the player speed for timeline position and seeking`() {
        assertEquals(6_666L, scaledPreparedDuration(10_000L, 1.5f))
        assertEquals(12_000L, scaledPreparedDuration(10_000L, 1f / 1.2f))

        val timeline = preparedPlaybackTimeline(listOf(10_000L, 20_000L), speed = 1.5f)
        assertEquals(19_999L, timeline.durationMs)
        val position = timeline.locate(10_000L)
        assertEquals(1, position.sentenceIndex)
        assertTrue(position.sentenceProgress in 0.24..0.26)
        assertEquals(13_332L, timeline.chapterPositionMs(1, 6_666L, 13_333L))
    }
}

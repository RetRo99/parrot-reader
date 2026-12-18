package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.audio.buildAudiobookPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairedCarPlaceTest {
    private val tracks = listOf(10_000L, 20_000L)
    private val audio = buildAudiobookPosition("book", "library", 1, 1500L, 2, tracks, 1L)
    private val merged = audio.copy(locatorHref = "ch2.xhtml", progression = .3)

    @Test fun `an ambiguous combined position cannot move or overwrite either recording`() {
        val ambiguous = merged.copy(bookTimeMs = null, totalDurationMs = null)
        val audioPlan = pairedAudiobookPlace(ambiguous, 2, tracks)
        assertNull(audioPlan.resumeFrom)
        assertFalse(audioPlan.maySave)
        val epubPlan = pairedNarrationPlace(ambiguous, null, false)
        assertNull(epubPlan.resumeFrom)
        assertFalse(epubPlan.maySave)
    }

    @Test fun `only a clock tied to the selected audiobook can restore it`() {
        assertEquals(audio, pairedAudiobookPlace(audio, 2, null).resumeFrom)
        assertEquals(merged, pairedAudiobookPlace(merged, 2, tracks).resumeFrom)
        assertFalse(pairedAudiobookPlace(merged, 2, listOf(8000, 10000)).maySave)
        assertFalse(pairedAudiobookPlace(audio.copy(chapterIndex = 5), 2, tracks).maySave)
        assertFalse(pairedAudiobookPlace(audio.copy(chapterIndex = null), 2, null).maySave)
    }

    @Test fun `a narrated chapter can restore the reading place without using or replacing another clock`() {
        val chapter = pairedNarrationPlace(merged, "ch2.xhtml", false)
        assertEquals("ch2.xhtml", chapter.resumeFrom?.locatorHref)
        assertEquals(.3, chapter.resumeFrom?.progression)
        assertNull(chapter.resumeFrom?.audioTimestampMs)
        assertFalse(chapter.maySave)
        val narration = merged.copy(bookTimeMs = null, totalDurationMs = null)
        val exact = pairedNarrationPlace(narration, "ch2.xhtml", true)
        assertEquals(1500L, exact.resumeFrom?.audioTimestampMs)
        assertTrue(exact.maySave)
        val reading = merged.copy(audioTimestampMs = null, chapterIndex = null, bookTimeMs = null, totalDurationMs = null)
        assertTrue(pairedNarrationPlace(reading, "ch2.xhtml", false).maySave)
    }

    @Test fun `both recordings can establish a first place if no previous place exists`() {
        assertEquals(PairedCarPlace(null, true), pairedAudiobookPlace(null, 2, tracks))
        assertEquals(PairedCarPlace(null, true), pairedNarrationPlace(null, null, false))
    }
}

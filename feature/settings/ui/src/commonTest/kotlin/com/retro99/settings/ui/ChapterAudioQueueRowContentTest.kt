package com.retro99.settings.ui

import com.retro99.reader.domain.tts.ChapterAudioQueueCounts
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import resources.translations.reader_tts_queue_empty_title
import resources.translations.settings_chapter_audio_queue_counts
import resources.translations.settings_chapter_audio_queue_counts_paused

/**
 * The Read aloud tab's "Chapter audio queue" row: the one way into the queue sheet from
 * outside the reader.
 *
 * The design gives the row's sub line as "<n> preparing · <m> waiting". It does not say what
 * an empty queue reads as, and "0 preparing · 0 waiting" would be a sentence no one wants to
 * read, so the row borrows the sheet's own empty title. The row itself stays — the sheet has
 * an empty state with copy of its own, which means it is meant to be reachable when there is
 * nothing in it.
 */
class ChapterAudioQueueRowContentTest {

    @Test
    fun aQueueWithWorkInItIsCounted() {
        val content = chapterAudioQueueRowContent(ChapterAudioQueueCounts(preparing = 1, waiting = 2))
        assertEquals(StringRes.settings_chapter_audio_queue_counts, content.sub)
        assertEquals(listOf(1, 2), content.subArgs)
        assertTrue(content.hasWork)
    }

    @Test
    fun oneChapterPreparingWithNothingBehindItStillCounts() {
        val content = chapterAudioQueueRowContent(ChapterAudioQueueCounts(preparing = 1, waiting = 0))
        assertEquals(StringRes.settings_chapter_audio_queue_counts, content.sub)
        assertEquals(listOf(1, 0), content.subArgs)
        assertTrue(content.hasWork)
    }

    @Test
    fun chaptersWaitingWithNoneClaimedYetStillCount() {
        // A queue read between one job finishing and the next being claimed.
        val content = chapterAudioQueueRowContent(ChapterAudioQueueCounts(preparing = 0, waiting = 3))
        assertEquals(StringRes.settings_chapter_audio_queue_counts, content.sub)
        assertEquals(listOf(0, 3), content.subArgs)
        assertTrue(content.hasWork)
    }

    @Test
    fun anEmptyQueueSaysSoRatherThanCountingToZero() {
        val content = chapterAudioQueueRowContent(ChapterAudioQueueCounts())
        assertEquals(StringRes.reader_tts_queue_empty_title, content.sub)
        assertEquals(emptyList(), content.subArgs)
        assertFalse(content.hasWork)
    }

    @Test
    fun aChapterIosPausedIsCountedAsPaused() {
        val content = chapterAudioQueueRowContent(ChapterAudioQueueCounts(waiting = 2, paused = 1))
        assertEquals(StringRes.settings_chapter_audio_queue_counts_paused, content.sub)
        assertEquals(listOf(1, 2), content.subArgs)
        assertTrue(content.hasWork)
    }
}

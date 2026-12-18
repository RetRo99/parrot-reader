package com.retro99.reader.ui.tts

import com.retro99.base.TimeLeft
import com.retro99.reader.ui.reader.PreparedChapterRowState
import com.retro99.reader.ui.reader.PreparedChapterVoice
import com.retro99.reader.ui.reader.derivePreparedChapterRow
import com.retro99.reader.ui.reader.preparedChapterRowUi
import com.retro99.reader.ui.reader.preparedTimeLeftLabel
import com.retro99.translations.StringRes
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_hours
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_short
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_plain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How long is left while a chapter is being prepared: the arithmetic, the steadiness, the words. */
class TtsPreparationTimeLeftTest {

    private fun steady(count: Int) = List(count) { TtsPreparationSample(workMs = 3_000, characters = 100) }
    private val minute = 60_000L

    @Test fun `the time left is the characters still to do at this run's speed`() {
        assertEquals(300_000L, preparationRemainingMs(steady(3), remainingCharacters = 10_000))
        assertEquals(0L, preparationRemainingMs(steady(3), remainingCharacters = 0))
    }

    @Test fun `there is no time left to say before three sentences have been generated`() {
        assertNull(preparationRemainingMs(emptyList(), remainingCharacters = 10_000))
        assertNull(preparationRemainingMs(steady(2), remainingCharacters = 10_000))
    }

    @Test fun `the first estimate is shown as it is`() {
        assertEquals(
            TtsPreparationTimeLeft(remainingMs = 14 * minute, shownAtMs = 1_000),
            nextPreparationTimeLeft(shown = null, estimateMs = 14 * minute, nowMs = 1_000),
        )
        assertNull(nextPreparationTimeLeft(shown = null, estimateMs = null, nowMs = 1_000))
    }

    @Test fun `a new value is not shown more often than every five seconds`() {
        val shown = TtsPreparationTimeLeft(remainingMs = 14 * minute, shownAtMs = 10_000)
        assertEquals(shown, nextPreparationTimeLeft(shown, estimateMs = 13 * minute, nowMs = 14_999))
        assertEquals(
            TtsPreparationTimeLeft(remainingMs = 13 * minute, shownAtMs = 15_000),
            nextPreparationTimeLeft(shown, estimateMs = 13 * minute, nowMs = 15_000),
        )
    }

    @Test fun `a slightly longer estimate does not make the time left go up`() {
        val shown = TtsPreparationTimeLeft(remainingMs = 10 * minute, shownAtMs = 0)
        assertEquals(shown, nextPreparationTimeLeft(shown, estimateMs = 11 * minute, nowMs = 60_000))
        assertEquals(shown, nextPreparationTimeLeft(shown, estimateMs = 12 * minute, nowMs = 60_000))
    }

    @Test fun `an estimate that was wrong by a lot is corrected upwards`() {
        val shown = TtsPreparationTimeLeft(remainingMs = 10 * minute, shownAtMs = 0)
        assertEquals(
            TtsPreparationTimeLeft(remainingMs = 20 * minute, shownAtMs = 60_000),
            nextPreparationTimeLeft(shown, estimateMs = 20 * minute, nowMs = 60_000),
        )
        // Near the end a few seconds more is a large share but not a large mistake.
        val nearEnd = TtsPreparationTimeLeft(remainingMs = 10_000, shownAtMs = 0)
        assertEquals(nearEnd, nextPreparationTimeLeft(nearEnd, estimateMs = 25_000, nowMs = 60_000))
    }

    @Test fun `a missing estimate keeps what is shown`() {
        val shown = TtsPreparationTimeLeft(remainingMs = 10 * minute, shownAtMs = 0)
        assertEquals(shown, nextPreparationTimeLeft(shown, estimateMs = null, nowMs = 60_000))
    }

    @Test fun `the time left is rounded as the estimate before the press is`() {
        assertNull(preparedTimeLeftLabel(null))
        assertEquals(TimeLeft.UnderMinute, preparedTimeLeftLabel(0))
        assertEquals(TimeLeft.UnderMinute, preparedTimeLeftLabel(44_000))
        assertEquals(TimeLeft.Minutes(1), preparedTimeLeftLabel(45_000))
        assertEquals(TimeLeft.Minutes(7), preparedTimeLeftLabel(7 * minute))
        assertEquals(TimeLeft.Minutes(15), preparedTimeLeftLabel(14 * minute))
        assertEquals(TimeLeft.Hours(1, 30), preparedTimeLeftLabel(88 * minute))
    }

    @Test fun `the running state's time left reaches the row`() {
        val row = derivePreparedChapterRow(
            isReadAloudAvailable = true,
            isNarrationSelected = false,
            chapterHref = "c1.xhtml",
            audio = TtsPreparedChapterAudio.NotPrepared,
            preparation = TtsChapterPreparationState.Running("c1.xhtml", 42, 369, remainingMs = 14 * minute),
            voice = PreparedChapterVoice.USABLE,
        )
        assertEquals(PreparedChapterRowState.Preparing(42, 369, remainingMs = 14 * minute), row)
    }

    @Test fun `while preparing the row says the count and how long is left`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(42, 369, remainingMs = 7 * minute))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to, ui.progressNote)
        assertEquals(listOf(42, 369, 7), ui.progressNoteArgs)
        assertEquals(42f / 369f, ui.progress)
    }

    @Test fun `the last stretch and a very long chapter are said in their own words`() {
        val short = preparedChapterRowUi(PreparedChapterRowState.Preparing(360, 369, remainingMs = 20_000))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_short, short.progressNote)
        assertEquals(listOf(360, 369), short.progressNoteArgs)
        val long = preparedChapterRowUi(PreparedChapterRowState.Preparing(5, 2_000, remainingMs = 88 * minute))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_hours, long.progressNote)
        assertEquals(listOf(5, 2_000, 1, 30), long.progressNoteArgs)
    }

    @Test fun `before there is a time left the row says the count alone`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(2, 369))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain, ui.progressNote)
        assertEquals(listOf(2, 369), ui.progressNoteArgs)
    }

    @Test fun `skipped sentences with nothing generated yet still say only the count`() {
        // A resumed chapter: five sentences are already on disk, so done climbs without a
        // single measurement being taken, and there is still nothing to say about time.
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(5, 9))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain, ui.progressNote)
        assertEquals(listOf(5, 9), ui.progressNoteArgs)
    }

    @Test fun `the time left appears the moment there is one`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(3, 369, remainingMs = 9 * minute))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to, ui.progressNote)
        assertEquals(listOf(3, 369, 9), ui.progressNoteArgs)
    }

    @Test fun `and it never disappears once a time has been shown`() {
        // The run keeps the value it last showed when a fresh estimate cannot be made, so
        // the row cannot fall back to the promise half way through a chapter.
        val shown = TtsPreparationTimeLeft(remainingMs = 9 * minute, shownAtMs = 1_000)
        assertEquals(shown, nextPreparationTimeLeft(shown, estimateMs = null, nowMs = 600_000))
    }
}

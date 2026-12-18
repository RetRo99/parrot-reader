package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import resources.translations.general_cancel
import resources.translations.reader_tts_prepared_chapter_from_here_filling
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_hours
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_plain
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_short
import resources.translations.reader_tts_prepared_chapter_from_here_sub
import resources.translations.reader_tts_prepared_chapter_from_here_title

/**
 * The `prep-fromHere` board: a chapter being prepared from the sentence the reader is on.
 *
 * Title "Preparing from here…", and two bar notes in turn — "Ready to sentence <n> of
 * <total> · about <time> left" while the job runs to the end of the chapter, then "Filling
 * in the beginning · <done> of <total>" once it has wrapped round.
 */
class PreparedChapterFromHereTest {

    private val chapter = "c6.xhtml"

    private fun row(
        done: Int,
        start: Int,
        total: Int = 300,
        remainingMs: Long? = null,
        isCancelling: Boolean = false,
    ) = derivePreparedChapterRow(
        isReadAloudAvailable = true,
        isNarrationSelected = false,
        chapterHref = chapter,
        audio = TtsPreparedChapterAudio.NotPrepared,
        preparation = TtsChapterPreparationState.Running(
            chapterHref = chapter,
            done = done,
            total = total,
            remainingMs = remainingMs,
            isCancelling = isCancelling,
            startSentenceIndex = start,
        ),
        voice = PreparedChapterVoice.USABLE,
    )

    // --- the state ------------------------------------------------------------------------

    @Test fun `a run from the middle is its own state - with both numbers`() {
        assertEquals(
            PreparedChapterRowState.PreparingFromHere(
                startSentenceIndex = 136,
                readyToIndex = 226,
                done = 90,
                total = 300,
                remainingMs = 7 * 60_000L,
            ),
            row(done = 90, start = 136, remainingMs = 7 * 60_000L),
        )
    }

    @Test fun `a run from the front is the plain preparing state - exactly as before`() {
        assertEquals(
            PreparedChapterRowState.Preparing(done = 90, total = 300),
            row(done = 90, start = 0),
        )
    }

    @Test fun `a cancel while preparing from here is the one stopping state`() {
        // "Stopping… / Sentences already done are kept." does not care where it started.
        assertEquals(
            PreparedChapterRowState.Cancelling(done = 90, total = 300),
            row(done = 90, start = 136, isCancelling = true),
        )
    }

    @Test fun `once it wraps the state says so`() {
        val state = row(done = 184, start = 136)
        assertEquals(
            PreparedChapterRowState.PreparingFromHere(
                startSentenceIndex = 136,
                readyToIndex = 300,
                done = 184,
                total = 300,
            ),
            state,
        )
    }

    // --- the words ------------------------------------------------------------------------

    private fun ui(state: PreparedChapterRowState?) = preparedChapterRowUi(requireNotNull(state))

    @Test fun `the title and the sub are the design's`() {
        val ui = ui(row(done = 90, start = 136))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_sub, ui.sub)
    }

    @Test fun `the forward note counts to the sentence it is ready to - with the time left`() {
        val ui = ui(row(done = 90, start = 136, remainingMs = 7 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready, ui.progressNote)
        assertEquals(listOf<Any>(137, 226, 300, 7), ui.progressNoteArgs)
    }

    @Test fun `before a time left is known the forward note is the count alone`() {
        // The owner's decision, as for every other progress line in this feature.
        val ui = ui(row(done = 90, start = 136, remainingMs = null))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready_plain, ui.progressNote)
        assertEquals(listOf<Any>(137, 226, 300), ui.progressNoteArgs)
    }

    @Test fun `under a minute and over an hour each have their own forward note`() {
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_parts_ready_short,
            ui(row(done = 90, start = 136, remainingMs = 20_000L)).progressNote,
        )
        val hours = ui(row(done = 90, start = 136, remainingMs = 90 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready_hours, hours.progressNote)
        assertEquals(listOf<Any>(137, 226, 300, 1, 30), hours.progressNoteArgs)
    }

    @Test fun `once it wraps the note becomes the beginning being filled in`() {
        val ui = ui(row(done = 184, start = 136, remainingMs = 3 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_filling, ui.progressNote)
        // The design's second note carries no time: it is the count of the whole chapter.
        assertEquals(listOf<Any>(184, 300), ui.progressNoteArgs)
    }

    @Test fun `the row's own bar is how much of the chapter is ready - from the left`() {
        // The design's left offset is about the *chapter* progress bar at the top of the
        // sheet, which says where in the chapter the audio is. The board draws this one
        // left-anchored: 90 of 300 parts ready is 30 % of the row's bar.
        assertEquals(90f / 300f, ui(row(done = 90, start = 136)).progress)
    }

    @Test fun `the one button is an outlined cancel`() {
        val ui = ui(row(done = 90, start = 136))
        assertEquals(1, ui.buttons.size)
        assertEquals(PreparedChapterAction.CANCEL, ui.buttons.single().action)
        assertEquals(StringRes.general_cancel, ui.buttons.single().label)
        assertEquals(PreparedChapterButtonStyle.OUTLINED, ui.buttons.single().style)
    }

    @Test fun `Parrot Cloud's line is not shown while this is running`() {
        // The owner's decision: the ready, partly and not-prepared states only.
        assertFalse(ui(row(done = 90, start = 136)).showsCloudLine)
    }
}

package com.retro99.reader.ui.tts

import com.retro99.reader.ui.reader.PreparedChapterRowState
import com.retro99.reader.ui.reader.preparedChapterRowUi
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_hours
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_plain
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_short
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_hours
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_plain
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_short
import resources.translations.reader_tts_prepared_chapter_from_here_filling
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_plain
import resources.translations.reader_tts_prepared_chapter_from_here_starting_at

/** QA-BUG-2471: "Ready up to part 63" must not claim parts 1 to 62 when the run started at part 58. */
class PreparationReadyWordingTest {
    private val href = "c.xhtml"

    private fun running(start: Int, readyTo: Int, done: Int, total: Int = 198, remainingMs: Long? = null) =
        TtsChapterPreparationState.Running(
            chapterHref = href, done = done, total = total, remainingMs = remainingMs,
            startSentenceIndex = start, readyToIndex = readyTo,
        )

    private fun sheet(running: TtsChapterPreparationState.Running) = preparedChapterRowUi(
        PreparedChapterRowState.PreparingFromHere(
            startSentenceIndex = running.startSentenceIndex, readyToIndex = running.readyToIndex,
            done = running.done, total = running.total, remainingMs = running.remainingMs,
        ),
    )

    // --- the pure choice of words -----------------------------------------------------------

    @Test fun `from part 1 it is ready up to the part`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.READY_TO, listOf(63, 198)),
            preparationReadyWording(startSentenceIndex = 0, readyToIndex = 63, total = 198),
        )
    }

    @Test fun `from the middle it names the parts that are ready`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.READY_PARTS, listOf(58, 63, 198)),
            preparationReadyWording(startSentenceIndex = 57, readyToIndex = 63, total = 198),
        )
    }

    @Test fun `from the middle with nothing ready yet it says where it starts`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.STARTING_AT, listOf(58, 198)),
            preparationReadyWording(startSentenceIndex = 57, readyToIndex = 57, total = 198),
        )
    }

    @Test fun `from the middle with one part ready it names that part as ready`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.READY_PART, listOf(58, 198)),
            preparationReadyWording(startSentenceIndex = 57, readyToIndex = 58, total = 198),
        )
    }

    @Test fun `from part 1 with nothing ready it says it is starting`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.STARTING_AT, listOf(1, 198)),
            preparationReadyWording(startSentenceIndex = 0, readyToIndex = 0, total = 198),
        )
    }

    @Test fun `from part 1 with one part ready it is ready up to part 1`() {
        assertEquals(
            PreparationProgressNote(PreparationProgressKind.READY_TO, listOf(1, 198)),
            preparationReadyWording(startSentenceIndex = 0, readyToIndex = 1, total = 198),
        )
    }

    // --- the sheet and the notification -------------------------------------------------------

    @Test fun `the sheet names the ready parts and the time left`() {
        val ui = sheet(running(start = 57, readyTo = 63, done = 6, remainingMs = 20 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready, ui.progressNote)
        assertEquals(listOf<Any>(58, 63, 198, 20), ui.progressNoteArgs)
    }

    @Test fun `the sheet has a form for no time and under a minute and hours`() {
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_parts_ready_plain,
            sheet(running(start = 57, readyTo = 63, done = 6)).progressNote,
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_parts_ready_short,
            sheet(running(start = 57, readyTo = 63, done = 6, remainingMs = 20_000L)).progressNote,
        )
        val hours = sheet(running(start = 57, readyTo = 63, done = 6, remainingMs = 90 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready_hours, hours.progressNote)
        assertEquals(listOf<Any>(58, 63, 198, 1, 30), hours.progressNoteArgs)
    }

    @Test fun `the sheet says where it starts before two parts are ready`() {
        val ui = sheet(running(start = 57, readyTo = 57, done = 0))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_starting_at, ui.progressNote)
        assertEquals(listOf<Any>(58, 198), ui.progressNoteArgs)
    }

    @Test fun `the sheet names one ready part with the time left`() {
        val ui = sheet(running(start = 57, readyTo = 58, done = 1, remainingMs = 20 * 60_000L))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_part_ready, ui.progressNote)
        assertEquals(listOf<Any>(58, 198, 20), ui.progressNoteArgs)
        assertEquals(1f / 198f, ui.progress)
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_part_ready_plain,
            sheet(running(start = 57, readyTo = 58, done = 1)).progressNote,
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_part_ready_short,
            sheet(running(start = 57, readyTo = 58, done = 1, remainingMs = 20_000L)).progressNote,
        )
        assertEquals(
            StringRes.reader_tts_prepared_chapter_from_here_part_ready_hours,
            sheet(running(start = 57, readyTo = 58, done = 1, remainingMs = 90 * 60_000L)).progressNote,
        )
    }

    @Test fun `the notification names one ready part`() {
        val left = chapterPreparationNotificationText(running(57, 58, 1, remainingMs = 20 * 60_000L))
        assertEquals(TtsChapterPreparationNotificationLine.PART_READY_LEFT, left.line)
        assertEquals(listOf<Any>(58, 198, 20), left.args)
        assertEquals(TtsChapterPreparationNotificationLine.PART_READY, chapterPreparationNotificationText(running(57, 58, 1)).line)
        assertEquals(
            TtsChapterPreparationNotificationLine.PART_READY_LEFT_SHORT,
            chapterPreparationNotificationText(running(57, 58, 1, remainingMs = 20_000L)).line,
        )
        assertEquals(
            TtsChapterPreparationNotificationLine.PART_READY_LEFT_HOURS,
            chapterPreparationNotificationText(running(57, 58, 1, remainingMs = 90 * 60_000L)).line,
        )
    }

    @Test fun `from part 1 the sheet keeps ready up to`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(done = 63, total = 198))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain, ui.progressNote)
        assertEquals(listOf<Any>(63, 198), ui.progressNoteArgs)
    }

    @Test fun `once it wrapped it fills in the beginning and when all is done it counts the whole chapter`() {
        val wrapped = sheet(running(start = 57, readyTo = 198, done = 150))
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_filling, wrapped.progressNote)
        assertEquals(listOf<Any>(150, 198), wrapped.progressNoteArgs)
        val all = sheet(running(start = 57, readyTo = 198, done = 198))
        assertEquals(listOf<Any>(198, 198), all.progressNoteArgs)
        assertEquals(PreparationProgressKind.FILLING_BEGINNING, preparationProgressNote(running(57, 198, 198)).kind)
    }

    @Test fun `the bar fills as far as the parts the words name`() {
        // 58 to 63 is six parts, wherever sentences made earlier sit in the chapter.
        assertEquals(6f / 198f, sheet(running(start = 57, readyTo = 63, done = 40)).progress)
    }

    @Test fun `the notification says the same as the sheet`() {
        val text = chapterPreparationNotificationText(running(start = 57, readyTo = 63, done = 6, remainingMs = 20 * 60_000L))
        assertEquals(TtsChapterPreparationNotificationLine.PARTS_READY_LEFT, text.line)
        assertEquals(listOf<Any>(58, 63, 198, 20), text.args)
        assertEquals(
            TtsChapterPreparationNotificationLine.PARTS_READY,
            chapterPreparationNotificationText(running(start = 57, readyTo = 63, done = 6)).line,
        )
        assertEquals(
            TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_SHORT,
            chapterPreparationNotificationText(running(57, 63, 6, remainingMs = 20_000L)).line,
        )
        val hours = chapterPreparationNotificationText(running(57, 63, 6, remainingMs = 90 * 60_000L))
        assertEquals(TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_HOURS, hours.line)
        assertEquals(listOf<Any>(58, 63, 198, 1, 30), hours.args)
        val starting = chapterPreparationNotificationText(running(57, 57, 0))
        assertEquals(TtsChapterPreparationNotificationLine.STARTING_AT, starting.line)
        assertEquals(listOf<Any>(58, 198), starting.args)
    }

    @Test fun `the notification from part 1 keeps ready up to`() {
        val text = chapterPreparationNotificationText(running(start = 0, readyTo = 63, done = 63))
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO, text.line)
        assertEquals(listOf<Any>(63, 198), text.args)
    }
}

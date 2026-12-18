package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import resources.translations.reader_tts_prepared_chapter_a11y_queue_add
import resources.translations.reader_tts_prepared_chapter_a11y_queue_add_plain
import resources.translations.reader_tts_prepared_chapter_a11y_queue_remove
import resources.translations.reader_tts_prepared_chapter_a11y_queue_remove_plain
import resources.translations.reader_tts_prepared_chapter_queue_add
import resources.translations.reader_tts_prepared_chapter_queue_full_sub
import resources.translations.reader_tts_prepared_chapter_queue_remove
import resources.translations.reader_tts_prepared_chapter_queue_see
import resources.translations.reader_tts_prepared_chapter_queued_sub
import resources.translations.reader_tts_prepared_chapter_queued_sub_plain
import resources.translations.reader_tts_prepared_chapter_queued_title_one
import resources.translations.reader_tts_prepared_chapter_queued_title_many

/**
 * The queue's three row states, from `prep-queued` and the design's phase B text: the row
 * offers **Add to queue** where it used to refuse ("Another chapter is preparing"), says
 * where a chapter sits once it is queued, and says so when the queue is full.
 */
class PreparedChapterQueueRowTest {

    private val chapter = "c6.xhtml"

    private fun row(
        audio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
        queue: PreparedChapterQueue = PreparedChapterQueue(),
    ) = derivePreparedChapterRow(
        isReadAloudAvailable = true,
        isNarrationSelected = false,
        chapterHref = chapter,
        audio = audio,
        preparation = preparation,
        voice = PreparedChapterVoice.USABLE,
        queue = queue,
    )

    private val anotherRunning = TtsChapterPreparationState.Running("c4.xhtml", done = 42, total = 100)

    // --- add to queue ---------------------------------------------------------------------

    @Test fun `another chapter running no longer locks this row out`() {
        // What replaced the old PreparingAnotherChapter lockout, which had no actions at
        // all. The row keeps saying what this chapter has and offers to queue it.
        assertEquals(
            PreparedChapterRowState.NotPrepared(canAddToQueue = true),
            row(preparation = anotherRunning, queue = PreparedChapterQueue(isBusy = true)),
        )
    }

    @Test fun `a ready chapter still says it is ready while another one prepares`() {
        // The investigation's point: do not hide what is on disk because a different job runs.
        assertEquals(
            PreparedChapterRowState.Ready(7_100_000),
            row(
                audio = TtsPreparedChapterAudio.Ready(7_100_000),
                preparation = anotherRunning,
                queue = PreparedChapterQueue(isBusy = true),
            ),
        )
    }

    @Test fun `a partly prepared chapter still offers Continue while another one prepares`() {
        assertEquals(
            PreparedChapterRowState.Partly(120, 300),
            row(
                audio = TtsPreparedChapterAudio.Partial(120, 300),
                preparation = anotherRunning,
                queue = PreparedChapterQueue(isBusy = true),
            ),
        )
    }

    @Test fun `the button says Add to queue - and reads as that for a screen reader`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(canAddToQueue = true),
            PreparedChapterRowInputs(chapterLabel = "6. The Long Table"),
        )
        val button = ui.buttons.single()
        assertEquals(PreparedChapterAction.ADD_TO_QUEUE, button.action)
        assertEquals(StringRes.reader_tts_prepared_chapter_queue_add, button.label)
        assertEquals(PreparedChapterButtonStyle.TONAL, button.style)
        assertEquals(listOf("6. The Long Table"), button.descriptionArgs)
    }

    @Test fun `with no chapter title the labels carry no argument - so nothing formats a hole`() {
        // Found by a fixture board, which has no contents to name the chapter from: a label
        // with "%1$s" in it and an empty argument list is a crash inside stringResource,
        // not a missing word.
        val add = preparedChapterRowUi(PreparedChapterRowState.NotPrepared(canAddToQueue = true))
            .buttons.single()
        assertEquals(emptyList(), add.descriptionArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_queue_add_plain, add.description)

        val remove = preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1)).buttons.first()
        assertEquals(emptyList(), remove.descriptionArgs)
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_queue_remove_plain, remove.description)
    }

    @Test fun `with a chapter title the labels name it`() {
        val inputs = PreparedChapterRowInputs(chapterLabel = "6. The Long Table")
        val add = preparedChapterRowUi(
            PreparedChapterRowState.NotPrepared(canAddToQueue = true),
            inputs,
        ).buttons.single()
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_queue_add, add.description)
        assertEquals(listOf("6. The Long Table"), add.descriptionArgs)

        val remove = preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1), inputs)
            .buttons.first()
        assertEquals(StringRes.reader_tts_prepared_chapter_a11y_queue_remove, remove.description)
        assertEquals(listOf("6. The Long Table"), remove.descriptionArgs)
    }

    @Test fun `Prepare is still Prepare when nothing else is running`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.NotPrepared())
        assertEquals(PreparedChapterAction.PREPARE, ui.buttons.single().action)
    }

    // --- queued ---------------------------------------------------------------------------

    @Test fun `a queued chapter says how many are ahead of it`() {
        assertEquals(
            PreparedChapterRowState.Queued(
                ahead = 1,
                aheadChapterNumber = 4,
                aheadBookTitle = "The Winter Kitchen",
                aheadRemainingMs = 4 * 60_000L,
            ),
            row(
                queue = PreparedChapterQueue(
                    position = PreparedChapterQueuePosition(
                        ahead = 1,
                        aheadChapterNumber = 4,
                        aheadBookTitle = "The Winter Kitchen",
                        aheadRemainingMs = 4 * 60_000L,
                    ),
                ),
            ),
        )
    }

    @Test fun `being queued beats what is on disk - because it is the newer fact`() {
        val state = row(
            audio = TtsPreparedChapterAudio.Partial(120, 300),
            queue = PreparedChapterQueue(position = PreparedChapterQueuePosition(ahead = 2)),
        )
        assertEquals(PreparedChapterRowState.Queued(ahead = 2), state)
    }

    @Test fun `one chapter ahead and two chapters ahead are different sentences`() {
        assertEquals(
            StringRes.reader_tts_prepared_chapter_queued_title_one,
            preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1)).title,
        )
        val many = preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 3))
        assertEquals(StringRes.reader_tts_prepared_chapter_queued_title_many, many.title)
        assertEquals(listOf<Any>(3), many.titleArgs)
    }

    @Test fun `the queued sub names the chapter and book it waits for - and how long`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.Queued(
                ahead = 1,
                aheadChapterNumber = 4,
                aheadBookTitle = "The Winter Kitchen",
                aheadRemainingMs = 4 * 60_000L,
            ),
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_queued_sub, ui.sub)
        assertEquals(listOf<Any>(4, "The Winter Kitchen", 4), ui.subArgs)
    }

    @Test fun `with nothing known about what is ahead the sub says only that it waits`() {
        // Design system rule 2: never a placeholder for unknown data.
        val ui = preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 2))
        assertEquals(StringRes.reader_tts_prepared_chapter_queued_sub_plain, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
    }

    @Test fun `a queued chapter offers Remove and See queue - and no bar`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1))
        assertEquals(
            listOf(PreparedChapterAction.REMOVE_FROM_QUEUE, PreparedChapterAction.SEE_QUEUE),
            ui.buttons.map { button -> button.action },
        )
        assertEquals(StringRes.reader_tts_prepared_chapter_queue_remove, ui.buttons[0].label)
        assertEquals(PreparedChapterButtonStyle.OUTLINED, ui.buttons[0].style)
        assertEquals(StringRes.reader_tts_prepared_chapter_queue_see, ui.buttons[1].label)
        assertEquals(PreparedChapterButtonStyle.TEXT, ui.buttons[1].style)
        assertEquals(null, ui.progress)
    }

    @Test fun `Parrot Cloud's line is not shown on the queued state`() {
        // The owner's decision: the ready, partly and not-prepared states only.
        assertFalse(preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1)).showsCloudLine)
    }

    @Test fun `the queued icon is the clock - as the board draws it`() {
        assertEquals(
            PreparedChapterIcon.CLOCK,
            preparedChapterRowUi(PreparedChapterRowState.Queued(ahead = 1)).icon,
        )
    }

    // --- queue full -----------------------------------------------------------------------

    @Test fun `a refused request because the queue is full says so`() {
        assertEquals(
            PreparedChapterRowState.QueueFull,
            row(queue = PreparedChapterQueue(isFull = true)),
        )
    }

    @Test fun `the queue-full row names the bound and offers only See queue`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.QueueFull)
        assertEquals(StringRes.reader_tts_prepared_chapter_queue_full_sub, ui.sub)
        assertEquals(listOf<Any>(10), ui.subArgs)
        assertEquals(listOf(PreparedChapterAction.SEE_QUEUE), ui.buttons.map { it.action })
        assertEquals(PreparedChapterButtonStyle.TEXT, ui.buttons.single().style)
    }

    @Test fun `a full queue does not hide a chapter that is already ready`() {
        assertEquals(
            PreparedChapterRowState.Ready(1_000),
            row(audio = TtsPreparedChapterAudio.Ready(1_000), queue = PreparedChapterQueue(isFull = true)),
        )
    }

    // --- what a press does ----------------------------------------------------------------

    @Test fun `the three queue answers need no extra feedback - because the row says them`() {
        assertEquals(
            PreparedChapterPressOutcome.NONE,
            preparedChapterPressOutcome(TtsChapterPreparationRequest.QUEUED),
        )
        assertEquals(
            PreparedChapterPressOutcome.NONE,
            preparedChapterPressOutcome(TtsChapterPreparationRequest.ALREADY_QUEUED),
        )
        assertEquals(
            PreparedChapterPressOutcome.NONE,
            preparedChapterPressOutcome(TtsChapterPreparationRequest.QUEUE_FULL),
        )
    }

    @Test fun `every request answer has an outcome`() {
        TtsChapterPreparationRequest.entries.forEach { request ->
            assertTrue(preparedChapterPressOutcome(request) in PreparedChapterPressOutcome.entries)
        }
    }
}

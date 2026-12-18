package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.translations.StringRes
import resources.translations.reader_tts_prepared_chapter_cancelling_sub
import resources.translations.reader_tts_prepared_chapter_cancelling_title
import kotlin.test.Test
import kotlin.test.assertEquals

/** Cancel answers at once: what the row shows between the press and the job really stopping. */
class PreparedChapterCancellingTest {

    private fun row(chapterHref: String, preparation: TtsChapterPreparationState) = derivePreparedChapterRow(
        isReadAloudAvailable = true,
        isNarrationSelected = false,
        chapterHref = chapterHref,
        audio = TtsPreparedChapterAudio.Partial(42, 369),
        preparation = preparation,
        voice = PreparedChapterVoice.USABLE,
    )

    @Test fun `a job that is cancelling shows cancelling for its chapter`() {
        val cancelling = TtsChapterPreparationState.Running("c1.xhtml", 42, 369, remainingMs = 600_000, isCancelling = true)
        assertEquals(PreparedChapterRowState.Cancelling(42, 369), row("c1.xhtml", cancelling))
    }

    @Test fun `another chapter still reads as busy while that job is cancelling`() {
        val cancelling = TtsChapterPreparationState.Running("c1.xhtml", 42, 369, isCancelling = true)
        assertEquals(
            PreparedChapterRowState.PreparingAnotherChapter(chapterNumber = null, done = 42, total = 369),
            row("c2.xhtml", cancelling),
        )
    }

    @Test fun `once the job has stopped the row is the partly prepared chapter again`() {
        assertEquals(
            PreparedChapterRowState.Partly(42, 369),
            row("c1.xhtml", TtsChapterPreparationState.Cancelled("c1.xhtml")),
        )
    }

    @Test fun `cancelling says so - keeps the bar - and offers nothing`() {
        // The design gives this state no buttons at all, where it used to show a Cancel
        // that could not be pressed: a dead button is worse than none.
        val ui = preparedChapterRowUi(PreparedChapterRowState.Cancelling(42, 369))
        assertEquals(StringRes.reader_tts_prepared_chapter_cancelling_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_cancelling_sub, ui.sub)
        assertEquals(emptyList(), ui.subArgs)
        assertEquals(42f / 369f, ui.progress)
        assertEquals(emptyList(), ui.buttons)
    }

    @Test fun `while preparing the cancel button can be pressed`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Preparing(42, 369))
        assertEquals(listOf(PreparedChapterAction.CANCEL), ui.buttons.map { it.action })
        assertEquals(true, ui.buttons.single().isEnabled)
    }
}

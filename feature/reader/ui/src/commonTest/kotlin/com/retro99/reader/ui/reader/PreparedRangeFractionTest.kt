package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Design decision 5: the chapter progress bar shows the prepared part as a lighter fill
 * under the read part. "Ready = full width; partial/preparing = sentences done / total."
 * It is the redesign's main passive cue, so it has to be right before anything else is.
 */
class PreparedRangeFractionTest {

    private val href = "c6.xhtml"

    private fun fraction(
        audio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
        chapterHref: String? = href,
    ) = preparedRangeFraction(chapterHref, audio, preparation)

    @Test fun `a ready chapter fills the whole bar`() {
        assertEquals(1f, fraction(audio = TtsPreparedChapterAudio.Ready(7_100_000)))
    }

    @Test fun `a partial fills its sentences over the total`() {
        assertEquals(0.4f, fraction(audio = TtsPreparedChapterAudio.Partial(done = 120, total = 300)))
    }

    @Test fun `a run in progress fills as it goes`() {
        assertEquals(
            136f / 300f,
            fraction(preparation = TtsChapterPreparationState.Running(href, done = 136, total = 300)),
        )
    }

    @Test fun `nothing prepared fills nothing`() {
        assertEquals(0f, fraction())
    }

    @Test fun `a run on another chapter fills nothing on this bar`() {
        // The bar belongs to the chapter on screen, and that chapter has nothing.
        assertEquals(
            0f,
            fraction(preparation = TtsChapterPreparationState.Running("c4.xhtml", done = 42, total = 100)),
        )
    }

    @Test fun `a run beats the store - because it is further along`() {
        assertEquals(
            0.5f,
            fraction(
                audio = TtsPreparedChapterAudio.Partial(done = 120, total = 300),
                preparation = TtsChapterPreparationState.Running(href, done = 150, total = 300),
            ),
        )
    }

    @Test fun `complete another-voice audio fills the bar`() {
        assertEquals(
            1f,
            fraction(audio = TtsPreparedChapterAudio.Ready(1_000, anotherVoiceId = "v")),
        )
    }

    @Test fun `a partial another-voice chapter fills nothing because it reads live`() {
        assertEquals(
            0f,
            fraction(audio = TtsPreparedChapterAudio.PartialAnotherVoice("v", 120, 300, true)),
        )
    }

    @Test fun `a cancelling run still shows what it has`() {
        assertEquals(
            0.2f,
            fraction(
                preparation = TtsChapterPreparationState.Running(
                    href,
                    done = 60,
                    total = 300,
                    isCancelling = true,
                ),
            ),
        )
    }

    @Test fun `a failed run leaves whatever the store kept`() {
        assertEquals(
            0.2f,
            fraction(
                audio = TtsPreparedChapterAudio.Partial(done = 60, total = 300),
                preparation = TtsChapterPreparationState.Failed(
                    href,
                    TtsChapterPreparationFailure.SENTENCE_FAILED,
                    done = 60,
                ),
            ),
        )
    }

    @Test fun `an empty chapter does not divide by zero`() {
        assertEquals(0f, fraction(audio = TtsPreparedChapterAudio.Partial(done = 0, total = 0)))
    }

    @Test fun `no chapter on screen fills nothing`() {
        assertEquals(0f, fraction(audio = TtsPreparedChapterAudio.Ready(1_000), chapterHref = null))
    }
}

package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The prepared part of the chapter progress bar, once it can start somewhere other than the
 * left edge. The design: "The chapter progress bar's prepared fill starts at the start
 * sentence (left offset), not at 0."
 *
 * One number cannot say that, so it becomes a list of ranges: one while the job runs
 * forward from the middle, two once it has wrapped round and is filling in the beginning.
 */
class PreparedRangesTest {

    private val href = "c6.xhtml"

    private fun ranges(
        audio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
        chapterHref: String? = href,
    ) = preparedRanges(chapterHref, audio, preparation)

    // --- what the single number used to say, unchanged ------------------------------------

    @Test fun `a ready chapter is one range over the whole bar`() {
        assertEquals(
            listOf(PreparedRange(0f, 1f)),
            ranges(audio = TtsPreparedChapterAudio.Ready(7_100_000)),
        )
    }

    @Test fun `a partial chapter is one range from the left edge`() {
        assertEquals(
            listOf(PreparedRange(0f, 0.4f)),
            ranges(audio = TtsPreparedChapterAudio.Partial(done = 120, total = 300)),
        )
    }

    @Test fun `nothing prepared is no range at all`() {
        assertEquals(emptyList(), ranges())
    }

    @Test fun `a run from the front is one range from the left edge`() {
        assertEquals(
            listOf(PreparedRange(0f, 136f / 300f)),
            ranges(preparation = running(done = 136, start = 0)),
        )
    }

    @Test fun `a run on another chapter marks nothing on this bar`() {
        assertEquals(
            emptyList(),
            ranges(preparation = TtsChapterPreparationState.Running("c4.xhtml", done = 42, total = 100)),
        )
    }

    @Test fun `a complete another-voice chapter fills the whole bar because it plays`() {
        assertEquals(
            listOf(PreparedRange(0f, 1f)),
            ranges(audio = TtsPreparedChapterAudio.Ready(1_000, anotherVoiceId = "v")),
        )
    }

    @Test fun `a partial another-voice chapter marks nothing because it reads live`() {
        assertEquals(
            emptyList(),
            ranges(audio = TtsPreparedChapterAudio.PartialAnotherVoice("v", done = 120, total = 300, canContinueWithSavedVoice = true)),
        )
    }

    // --- the new shape: a fill that starts where the reader is ----------------------------

    @Test fun `a run from the middle starts its fill at the start sentence`() {
        // The board: ready to sentence 226 of 300, having started at 136.
        assertEquals(
            listOf(PreparedRange(136f / 300f, 226f / 300f)),
            ranges(preparation = running(done = 90, start = 136)),
        )
    }

    @Test fun `a run from the middle that has done nothing yet marks nothing`() {
        assertEquals(
            listOf(PreparedRange(136f / 300f, 136f / 300f)),
            ranges(preparation = running(done = 0, start = 136)),
        )
    }

    @Test fun `a run that reaches the end fills from the start sentence to the right edge`() {
        assertEquals(
            listOf(PreparedRange(136f / 300f, 1f)),
            ranges(preparation = running(done = 164, start = 136)),
        )
    }

    @Test fun `once it wraps there are two ranges - the beginning and the end`() {
        // 164 sentences took it to the end; 20 more have filled in the beginning.
        assertEquals(
            listOf(PreparedRange(0f, 20f / 300f), PreparedRange(136f / 300f, 1f)),
            ranges(preparation = running(done = 184, start = 136)),
        )
    }

    @Test fun `a finished wrap is the whole bar - as two ranges that meet`() {
        assertEquals(
            listOf(PreparedRange(0f, 136f / 300f), PreparedRange(136f / 300f, 1f)),
            ranges(preparation = running(done = 300, start = 136)),
        )
    }

    @Test fun `a cancelling run from the middle still shows what it has`() {
        assertEquals(
            listOf(PreparedRange(136f / 300f, 226f / 300f)),
            ranges(preparation = running(done = 90, start = 136, isCancelling = true)),
        )
    }

    @Test fun `an empty chapter does not divide by zero`() {
        assertEquals(emptyList(), ranges(audio = TtsPreparedChapterAudio.Partial(done = 0, total = 0)))
        assertEquals(emptyList(), ranges(preparation = running(done = 0, start = 0, total = 0)))
    }

    @Test fun `no chapter on screen marks nothing`() {
        assertEquals(
            emptyList(),
            ranges(audio = TtsPreparedChapterAudio.Ready(1_000), chapterHref = null),
        )
    }

    // --- the one number is still the one number, where one is wanted ----------------------

    @Test fun `the fraction is how much of the chapter is prepared - start or no start`() {
        // The progress bar's accessibility line says "<pct> prepared", which is an amount
        // and not a place, so it stays a single number.
        assertEquals(1f, preparedRangeFraction(href, TtsPreparedChapterAudio.Ready(1), idle()))
        assertEquals(
            90f / 300f,
            preparedRangeFraction(href, TtsPreparedChapterAudio.NotPrepared, running(done = 90, start = 136)),
        )
        assertEquals(
            0.4f,
            preparedRangeFraction(href, TtsPreparedChapterAudio.Partial(120, 300), idle()),
        )
    }

    private fun idle() = TtsChapterPreparationState.Idle

    private fun running(
        done: Int,
        start: Int,
        total: Int = 300,
        isCancelling: Boolean = false,
    ) = TtsChapterPreparationState.Running(
        chapterHref = href,
        done = done,
        total = total,
        isCancelling = isCancelling,
        startSentenceIndex = start,
    )
}

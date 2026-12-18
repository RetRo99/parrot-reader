package com.retro99.reader.ui.align

import com.retro99.reader.domain.align.CtcVocabulary
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CtcGapAlignerTest {

    // Pieces: 0 "▁the", 1 "▁cat", 2 "▁sat", 3 "▁on", 4 "▁mat", blank 5.
    private val vocabulary = CtcVocabulary(listOf("▁the", "▁cat", "▁sat", "▁on", "▁mat", "<blk>"))

    /** [frames] frames where [emit] (frame to piece) is certain and everything else blank: with nothing to emit, the audio says nothing. */
    private fun model(frames: Int, emit: Map<Int, Int>) = { _: FloatArray ->
        val data = FloatArray(frames * 6) { -9f }
        for (t in 0 until frames) data[t * 6 + (emit[t] ?: 5)] = -0.05f
        CtcLogProbs(data, frames, 6)
    }

    @Test
    fun `a misheard word gets the frame the audio shows it at, counted from the start of the audio it was given`() {
        // "the cat sat on mat" read with "sat" at frame 10 (400 ms), starting 5 s into the book.
        val aligner = CtcGapAligner(vocabulary, { from, to -> assertEquals(5_000L to 7_000L, from to to); FloatArray(32_000) }, model(50, mapOf(2 to 0, 6 to 1, 10 to 2, 14 to 3, 18 to 4)))
        val times = aligner.align(listOf("the", "cat", "sat", "on", "mat"), 2, 2, 5_000L, 7_000L)
        assertContentEquals(longArrayOf(5_080L, 5_240L, 5_400L, 5_560L, 5_720L), times)
    }

    @Test
    fun `audio that does not hold the words gives no time`() {
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, model(50, emptyMap()))
        assertNull(aligner.align(listOf("the", "cat", "sat"), 1, 1, 0L, 2_000L))
    }

    @Test
    fun `audio that holds other words than the book gives no time`() {
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, model(50, mapOf(2 to 3, 6 to 4, 10 to 4)))
        assertNull(aligner.align(listOf("the", "cat", "sat"), 1, 1, 0L, 2_000L))
    }

    @Test
    fun `a word the model has no pieces for, or no audio, gives no time`() {
        val ok = model(50, mapOf(2 to 0, 6 to 1, 10 to 2))
        assertNull(CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, ok).align(listOf("the", "zzz", "sat"), 1, 1, 0L, 2_000L))
        assertNull(CtcGapAligner(vocabulary, { _, _ -> null }, ok).align(listOf("the", "cat", "sat"), 1, 1, 0L, 2_000L))
    }

    @Test
    fun `one word the audio does not hold rejects the stretch even when the rest fits well`() {
        // Pieces 0 to 4 are the cat sat on mat; the audio says "the cat sat on" and then nothing for "mat" and the two words after it.
        val emit = mapOf(2 to 0, 6 to 1, 10 to 2, 14 to 3)
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, model(60, emit))
        assertNull(aligner.align(listOf("the", "cat", "sat", "on", "the", "cat", "sat", "on", "mat", "mat"), 0, 0, 0L, 2_400L))
        assertNull(aligner.align(listOf("the", "cat", "sat", "on", "mat"), 0, 0, 0L, 2_400L))
    }

    @Test
    fun `the same audio asked again runs the model once`() {
        var runs = 0
        val inner = model(50, mapOf(2 to 0, 6 to 1, 10 to 2))
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, { runs++; inner(it) })
        aligner.align(listOf("the", "cat", "sat"), 0, 0, 0L, 2_000L)
        aligner.align(listOf("cat", "sat"), 0, 0, 0L, 2_000L)
        assertEquals(1, runs)
    }

    @Test
    fun `a model with 80 ms frames puts the times at 80 ms steps`() {
        val inner = model(25, mapOf(1 to 0, 3 to 1, 5 to 2))
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(16_000) }, { inner(it).let { lp -> CtcLogProbs(lp.data, lp.frames, lp.vocabulary, 80L) } })
        assertContentEquals(longArrayOf(1_080L, 1_240L, 1_400L), aligner.align(listOf("the", "cat", "sat"), 0, 0, 1_000L, 3_000L))
    }

    @Test
    fun `greedy decoding stamps each token at the start of its frame`() {
        val lp = FloatArray(6 * 3) { -9f }
        for ((t, v) in listOf(1 to 0, 3 to 1, 4 to 1, 5 to 2)) lp[t * 3 + v] = -0.05f // vocabulary 3: blank is 2; frame 0 and 2 stay low everywhere
        for (t in listOf(0, 2)) lp[t * 3 + 2] = -0.05f
        val tokens = greedyCtc(lp, 6, 3, listOf("\u2581a", "b", "<blk>"), 80L)
        assertEquals(listOf(80L to "\u2581a", 240L to "b"), tokens.map { it.startMs to it.text })
        assertEquals(listOf(40L, 120L), greedyCtc(lp, 6, 3, listOf("\u2581a", "b", "<blk>")).map { it.startMs })
    }

    @Test
    fun `the centre stamp, kept but off, is half a frame later for heard and for aligned words`() {
        assertEquals(false, STAMP_FRAME_CENTRE)
        val lp = FloatArray(6 * 3) { -9f }
        for ((t, v) in listOf(0 to 2, 1 to 0, 2 to 2, 3 to 1, 4 to 1, 5 to 2)) lp[t * 3 + v] = -0.05f
        assertEquals(listOf(60L, 140L), greedyCtc(lp, 6, 3, listOf("\u2581a", "b", "<blk>"), centre = true).map { it.startMs })
        assertEquals(listOf(120L, 280L), greedyCtc(lp, 6, 3, listOf("\u2581a", "b", "<blk>"), 80L, centre = true).map { it.startMs })
        val aligner = CtcGapAligner(vocabulary, { _, _ -> FloatArray(32_000) }, model(50, mapOf(2 to 0, 6 to 1, 10 to 2, 14 to 3, 18 to 4)), stampCentre = true)
        assertContentEquals(longArrayOf(5_100L, 5_260L, 5_420L, 5_580L, 5_740L), aligner.align(listOf("the", "cat", "sat", "on", "mat"), 2, 2, 5_000L, 7_000L))
    }
}

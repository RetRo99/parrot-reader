package com.retro99.reader.domain.align

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CtcAlignTest {

    private val vocabulary = CtcVocabulary(listOf("<unk>", "▁the", "▁dawn", "▁d", "a", "w", "n", "▁at", "o", "<blk>"))

    @Test
    fun `a word is cut into the longest pieces the vocabulary has`() {
        assertContentEquals(intArrayOf(1), vocabulary.tokenize("the"))
        assertContentEquals(intArrayOf(2), vocabulary.tokenize("dawn"))
        assertContentEquals(intArrayOf(0, 1, 2, 3), CtcVocabulary(listOf("\u2581d", "a", "w", "n", "<blk>")).tokenize("dawn"))
    }

    @Test
    fun `a word with a letter the vocabulary lacks has no pieces`() {
        assertNull(vocabulary.tokenize("zebra"))
        assertContentEquals(intArrayOf(3, 8, 6), vocabulary.tokenize("don"))
    }

    /** Frames of log-probabilities: every frame is blank except [emit] (frame to label), which is the label, over 10 labels with blank 9. */
    private fun frames(count: Int, emit: Map<Int, Int>): FloatArray {
        val out = FloatArray(count * 10) { -9f }
        for (t in 0 until count) out[t * 10 + (emit[t] ?: 9)] = -0.05f
        return out
    }

    @Test
    fun `labels start at the frames the audio emits them and a repeated label needs the blank between`() {
        val lp = frames(20, mapOf(3 to 1, 6 to 2, 9 to 2, 12 to 7))
        val alignment = assertNotNull(ctcForcedAlign(lp, 20, 10, intArrayOf(1, 2, 2, 7)))
        assertContentEquals(intArrayOf(3, 6, 9, 12), alignment.startFrame)
        assertTrue(alignment.lossPerLabel() > -0.01, "a fitting text loses nothing: ${alignment.lossPerLabel()}")
        assertTrue(alignment.meanLabelLogProb() > -0.1, "and the model is sure of each label: ${alignment.meanLabelLogProb()}")
    }

    @Test
    fun `a text that the audio does not hold loses much against the best reading`() {
        val lp = frames(20, mapOf(3 to 1, 6 to 2, 9 to 2, 12 to 7))
        val other = assertNotNull(ctcForcedAlign(lp, 20, 10, intArrayOf(4, 5, 6, 8)))
        assertTrue(other.lossPerLabel() < -5.0, "loss ${other.lossPerLabel()}")
        assertTrue(other.meanLabelLogProb() < -5.0, "label log-probability ${other.meanLabelLogProb()}")
    }

    @Test
    fun `audio shorter than the text cannot be aligned`() {
        assertNull(ctcForcedAlign(frames(3, emptyMap()), 3, 10, intArrayOf(1, 2, 2, 7)))
        assertNull(ctcForcedAlign(frames(3, emptyMap()), 3, 10, intArrayOf()))
    }
}

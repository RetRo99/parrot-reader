package com.retro99.reader.ui.align

import com.retro99.reader.domain.align.CtcVocabulary
import com.retro99.reader.domain.align.GapAligner
import com.retro99.reader.domain.align.ctcForcedAlign

/**
 * Times a stretch of book words that no heard word matched, by forcing the book's own words onto the speech model's
 * per-frame log-probabilities for the audio around them. [audio] gives 16 kHz mono samples of the audiobook's timeline
 * (null where it has none), [model] the log-probabilities of a stretch of audio. A stretch whose words the model's
 * pieces cannot spell, or whose pieces the model is less sure of than [minMeanLogProb] on average at the frames they land on
 * (a misread, a skipped sentence, no speech there), gets no time from here.
 */
internal class CtcGapAligner(
    private val vocabulary: CtcVocabulary,
    private val audio: (fromMs: Long, toMs: Long) -> FloatArray?,
    private val model: (FloatArray) -> CtcLogProbs?,
    private val minMeanLogProb: Double = MIN_MEAN_LOG_PROB,
    private val minWordLogProb: Double = MIN_WORD_LOG_PROB,
    private val trace: ((String) -> Unit)? = null,
    private val stampCentre: Boolean = STAMP_FRAME_CENTRE,
) : GapAligner {

    /** How many stretches were asked about and how many got a time, for the report. */
    var asked = 0
        private set
    var timed = 0
        private set

    override fun align(tokens: List<String>, before: Int, after: Int, fromMs: Long, toMs: Long): LongArray? {
        asked++
        val pieces = tokens.map { vocabulary.tokenize(it) ?: run { trace?.invoke("no pieces for $it in $tokens"); return null } }
        val labels = pieces.flatMap { it.toList() }.toIntArray()
        val lp = logProbs(fromMs, toMs) ?: return null
        val alignment = ctcForcedAlign(lp.data, lp.frames, lp.vocabulary, labels)
        if (alignment == null) { trace?.invoke("no alignment ${tokens.size} tokens ${lp.frames} frames at $fromMs"); return null }
        if (alignment.meanLabelLogProb() < minMeanLogProb) { trace?.invoke("mean ${alignment.meanLabelLogProb()} too low: $tokens at $fromMs"); return null }
        val out = LongArray(tokens.size)
        var at = 0
        for ((i, p) in pieces.withIndex()) {
            // A stretch with nothing matched in front of it (a book's head) may start with text the narrator never read: one word the audio does not hold rejects it.
            val word = (0 until p.size).map { alignment.startLogProb[at + it] }.average()
            if (before == 0 && word < minWordLogProb) { trace?.invoke("word ${tokens[i]} $word too low in $tokens at $fromMs (mean ${alignment.meanLabelLogProb()})"); return null }
            out[i] = fromMs + alignment.startFrame[at] * lp.frameMs + if (stampCentre) lp.frameMs / 2 else 0 // as greedyCtc stamps the heard words
            at += p.size
        }
        timed++
        return out
    }

    private var cached: Triple<Long, Long, CtcLogProbs?>? = null

    /** The head of a book asks several tails of words about the same audio: the model runs once for it. */
    private fun logProbs(fromMs: Long, toMs: Long): CtcLogProbs? {
        cached?.let { if (it.first == fromMs && it.second == toMs) return it.third }
        val result = audio(fromMs, toMs)?.let(model)
        cached = Triple(fromMs, toMs, result)
        return result
    }

    companion object {
        const val MIN_WORD_LOG_PROB = -6.0
        const val MIN_MEAN_LOG_PROB = -2.5
    }
}

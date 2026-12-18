package com.retro99.reader.domain.align

/**
 * The speech model's pieces (tokens.txt order, blank last), for turning a book word into the pieces the model would
 * emit for it. Greedy longest match from the word's start; a word with a letter the model has no piece for gets null.
 * shortcut: the model's own segmentation (BPE merges) is not shipped, so a rare word may split differently than the
 * model heard it, which costs score, never a wrong time (the confidence check decides).
 */
class CtcVocabulary(pieces: List<String>) {
    private val ids = HashMap<String, Int>()
    private var longest = 1
    val blank = pieces.size - 1

    init {
        pieces.forEachIndexed { id, piece -> if (id != blank && piece.isNotEmpty() && piece != "<unk>") { ids[piece] = id; longest = maxOf(longest, piece.length) } }
    }

    fun tokenize(word: String): IntArray? {
        val text = WORD_START + word
        val out = ArrayList<Int>()
        var at = 0
        while (at < text.length) {
            var take = minOf(longest, text.length - at)
            while (take > 0 && ids[text.substring(at, at + take)] == null) take--
            if (take == 0) {
                // The word mark alone is not a piece in every vocabulary: skip it and let the first letter carry it.
                if (at == 0 && text.length > 1) { at = 1; continue }
                return null
            }
            out += ids.getValue(text.substring(at, at + take))
            at += take
        }
        return out.toIntArray()
    }

    private companion object { const val WORD_START = "▁" }
}

/** Where each label of a forced alignment starts, and how well the audio fits the text. */
class CtcAlignment(val startFrame: IntArray, val startLogProb: FloatArray, val forcedLogLikelihood: Double, val bestPathLogLikelihood: Double) {
    /** Mean log-probability the text loses per label against the best unconstrained reading of the same audio. */
    fun lossPerLabel(): Double = (forcedLogLikelihood - bestPathLogLikelihood) / startFrame.size

    /**
     * How sure the model is of the labels where the alignment puts them: the mean of their log-probabilities at their start frames
     * (about 0 when the audio says exactly this, very negative when it says something else or nothing).
     */
    fun meanLabelLogProb(): Double = startLogProb.average()
}

/**
 * CTC forced alignment (Viterbi over the blank-interleaved label states) of [labels] on [frames] frames of log-probabilities
 * ([logProbs] flat, [frames] x [vocabulary], blank = the last id). null when the audio is too short to hold the labels.
 */
fun ctcForcedAlign(logProbs: FloatArray, frames: Int, vocabulary: Int, labels: IntArray): CtcAlignment? {
    val n = labels.size
    if (n == 0 || frames < n) return null
    val blank = vocabulary - 1
    val states = 2 * n + 1
    fun label(s: Int) = if (s % 2 == 0) blank else labels[s / 2]
    val back = ByteArray(frames * states)
    var previous = DoubleArray(states) { Double.NEGATIVE_INFINITY }
    var current = DoubleArray(states)
    previous[0] = logProbs[blank].toDouble()
    if (states > 1) previous[1] = logProbs[labels[0]].toDouble()
    for (t in 1 until frames) {
        val row = t * vocabulary
        for (s in 0 until states) {
            var best = previous[s]
            var from = 0
            if (s >= 1 && previous[s - 1] > best) { best = previous[s - 1]; from = 1 }
            if (s >= 2 && s % 2 == 1 && labels[s / 2] != labels[s / 2 - 1] && previous[s - 2] > best) { best = previous[s - 2]; from = 2 }
            back[t * states + s] = from.toByte()
            current[s] = best + logProbs[row + label(s)]
        }
        val swap = previous; previous = current; current = swap
    }
    var s = if (previous[states - 1] >= previous[states - 2]) states - 1 else states - 2
    val forced = previous[s]
    val start = IntArray(n) { -1 }
    for (t in frames - 1 downTo 0) {
        if (s % 2 == 1) start[s / 2] = t
        s -= back[t * states + s].toInt()
    }
    var best = 0.0
    for (t in 0 until frames) { var m = Float.NEGATIVE_INFINITY; for (v in 0 until vocabulary) m = maxOf(m, logProbs[t * vocabulary + v]); best += m }
    return CtcAlignment(start, FloatArray(n) { logProbs[start[it] * vocabulary + labels[it]] }, forced, best)
}

/**
 * Times the words of a stretch of the book that no heard word matched, from the audio itself. [tokens] are the stretch's
 * spoken words with [before] matched words in front and [after] behind as context; the audio between [fromMs] and [toMs]
 * (on the audiobook's timeline) holds them. Returns a start in ms for each token, or null when the audio does not fit the
 * text well enough to say (a misread, a skipped passage): no time is better than a wrong one.
 */
fun interface GapAligner {
    fun align(tokens: List<String>, before: Int, after: Int, fromMs: Long, toMs: Long): LongArray?
}

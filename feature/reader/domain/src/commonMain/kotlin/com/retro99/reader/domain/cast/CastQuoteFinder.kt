package com.retro99.reader.domain.cast

/**
 * One spoken quotation in a chapter's plain text. [start] is the opening mark and [end] is one past the closing mark
 * (or past the last character when the quote was never closed), so `text.substring(start, end)` is the quote with its marks.
 * [continuation] is true when a paragraph opens a quote while the previous paragraph's quote was left unclosed:
 * the long-speech convention of opening every paragraph and closing only the last.
 * [unclosed] is true when no closing mark was found before the paragraph ended.
 */
data class CastQuote(val start: Int, val end: Int, val continuation: Boolean = false, val unclosed: Boolean = false)

/**
 * Finds quotations from quote marks, one chapter at a time. Handles straight and curly double marks, nested single marks
 * (kept inside the outer quote), British single-mark dialogue (only when the chapter has no double marks), apostrophes,
 * quotes left open at the end of a paragraph, and the marks of other languages: „ “ (German, Slovenian), „ ” (Polish),
 * « » (French) and » « (German, Slovenian). Dialogue set off by dashes only has no marks and gives no quotes. Pure function, no I/O.
 */
object CastQuoteFinder {
    private const val OPEN_DOUBLE = '“'
    private const val CLOSE_DOUBLE = '”'
    private const val OPEN_SINGLE = '‘'
    private const val CLOSE_SINGLE = '’'
    private const val LOW_DOUBLE = '„'
    private const val LEFT_ANGLE = '«'
    private const val RIGHT_ANGLE = '»'

    fun find(text: String): List<CastQuote> {
        val singleMode = text.none { it == '"' || it == OPEN_DOUBLE || it == CLOSE_DOUBLE || it == LOW_DOUBLE || it == LEFT_ANGLE || it == RIGHT_ANGLE } && text.count { it == OPEN_SINGLE } >= 3
        // Where „ opens, “ closes (German) and never opens; guillemets open with whichever of the two the chapter uses first.
        val low = text.contains(LOW_DOUBLE)
        val angleOpen = text.firstOrNull { it == LEFT_ANGLE || it == RIGHT_ANGLE }
        val out = ArrayList<CastQuote>()
        var paraStart = 0
        var previousUnclosed = false
        while (paraStart <= text.length) {
            val gap = text.indexOf("\n\n", paraStart)
            val paraEnd = if (gap < 0) text.length else gap
            val found = findInParagraph(text, paraStart, paraEnd, singleMode, low, angleOpen)
            found.forEachIndexed { i, q ->
                out += if (i == 0 && previousUnclosed && q.start == firstNonSpace(text, paraStart, paraEnd)) q.copy(continuation = true) else q
            }
            previousUnclosed = found.lastOrNull()?.unclosed == true
            if (gap < 0) break
            paraStart = gap + 2
        }
        return out
    }

    private fun firstNonSpace(text: String, from: Int, to: Int): Int {
        var i = from
        while (i < to && text[i].isWhitespace()) i++
        return i
    }

    private fun findInParagraph(text: String, from: Int, to: Int, singleMode: Boolean, low: Boolean, angleOpen: Char?): List<CastQuote> {
        val result = ArrayList<CastQuote>()
        var i = from
        while (i < to) {
            val c = text[i]
            // the marks that close a quote this mark opens; null when it opens none
            val closers: String? = when {
                singleMode -> if (c == OPEN_SINGLE && !isInsideWord(text, i, from)) "$CLOSE_SINGLE" else null
                c == LOW_DOUBLE -> "$OPEN_DOUBLE$CLOSE_DOUBLE"
                c == OPEN_DOUBLE -> if (low) null else "$CLOSE_DOUBLE"
                c == angleOpen -> if (c == LEFT_ANGLE) "$RIGHT_ANGLE" else "$LEFT_ANGLE"
                c == '"' -> if (isOpeningStraight(text, i, from)) "\"" else null
                else -> null
            }
            if (closers == null) { i++; continue }
            var j = i + 1
            var closed = -1
            while (j < to) {
                val d = text[j]
                if (d in closers) {
                    val ends = when (d) {
                        CLOSE_SINGLE -> !(j + 1 < to && text[j + 1].isLetter())
                        '"' -> !isOpeningStraight(text, j, from)
                        else -> true
                    }
                    if (ends) { closed = j; break }
                }
                j++
            }
            if (closed < 0) {
                result += CastQuote(i, to, unclosed = true)
                return result
            }
            result += CastQuote(i, closed + 1)
            i = closed + 1
        }
        return result
    }

    /** A straight mark opens a quote when it follows a space, dash, bracket or the paragraph start. */
    private fun isOpeningStraight(text: String, i: Int, from: Int): Boolean {
        if (i == from) return true
        val p = text[i - 1]
        val next = text.getOrNull(i + 1)
        return (p.isWhitespace() || p == '—' || p == '(' || p == '[' || p == '-') && next != null && !next.isWhitespace()
    }

    private fun isInsideWord(text: String, i: Int, from: Int): Boolean = i > from && text[i - 1].isLetterOrDigit()
}

/** A run of a sentence: narration, or one quote (by index into the chapter's quote list). */
data class CastPiece(val start: Int, val end: Int, val quoteIndex: Int?)

/**
 * Cuts a sentence at quote boundaries so that narration and speech inside one sentence become separate playback pieces
 * (they share the sentence's highlight). [quotes] must be sorted, as [CastQuoteFinder.find] returns them.
 */
fun splitAtQuotes(start: Int, end: Int, quotes: List<CastQuote>): List<CastPiece> {
    val pieces = ArrayList<CastPiece>()
    var at = start
    for ((index, q) in quotes.withIndex()) {
        if (q.end <= start) continue
        if (q.start >= end) break
        val qs = maxOf(q.start, start)
        val qe = minOf(q.end, end)
        if (qs > at) pieces += CastPiece(at, qs, null)
        pieces += CastPiece(qs, qe, index)
        at = qe
    }
    if (at < end) pieces += CastPiece(at, end, null)
    return pieces
}

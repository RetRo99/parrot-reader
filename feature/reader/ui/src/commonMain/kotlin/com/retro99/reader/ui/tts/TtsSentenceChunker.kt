package com.retro99.reader.ui.tts

import com.retro99.reader.ui.navigator.splitSentences

object TtsSentenceChunker {

    private const val MAX_CHUNK_CHARS = 280

    const val PART_CHARS = 100

    const val PART_OVER = 150

    private val WHITESPACE = Regex("\\s+")

    private val CLAUSE_SEPARATORS = charArrayOf(',', ';', ':', '\u2014', '\u2013')

    private val highSurrogateRange = '\uD800'..'\uDBFF'

    private val lowSurrogateRange = '\uDC00'..'\uDFFF'

    private val SILENT = setOf('\u200B', '\u200C', '\u200D', '\u2060', '\uFEFF')

    fun chunk(text: String): List<String> {
        val normalized = text.replace(WHITESPACE, " ").trim()
        // Nothing to say: Readium's two-column filler page holds only a zero-width space, and
        // reading it as a sentence put the reader one sentence ahead of prepared audio.
        if (normalized.all { char -> char in SILENT }) return emptyList()

        // The reader's own sentence rule, so read-aloud never pauses where the page does not.
        return splitSentences(normalized)
            .map { span -> normalized.substring(span.start, span.end) }
            .flatMap { splitLongChunk(it) }
            .map { chunk -> chunk.trim() }
            .filter { chunk -> chunk.isNotEmpty() }
    }

    /**
     * The parts a long sentence is made in, live, by a slow voice: [limit] a part's most characters, half of it the least, [over] the
     * length up to which a sentence stays whole. Cut at the clause rule (clause mark and a space, else a space; never mid-word); the parts
     * joined with a space give the text back.
     */
    fun parts(text: String, limit: Int = PART_CHARS, over: Int = PART_OVER): List<String> {
        if (text.length <= over) return listOf(text)
        val least = limit / 2
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > limit) {
            // The last part is never under [least]: the cut stays in reach of both ends.
            val hi = minOf(limit, rest.length - least)
            val lo = if (rest.length <= 2 * limit) maxOf(least, rest.length - limit) else least
            // The narrow window first (no remainder over [limit]), then all the way down to [least] (the next round cuts the remainder again).
            val at = boundary(rest, hi, lo) ?: boundary(rest, hi, least) ?: break // none: one long token or no spaces, never cut mid-word
            val head = rest.substring(0, at).trimEnd()
            if (head.isEmpty()) break
            out += head
            rest = rest.substring(at).trimStart()
        }
        return if (rest.isEmpty()) out else out + rest
    }

    /** The latest clause mark followed by a space in [low]..[high] (the cut is at that space), else the latest space. */
    private fun boundary(text: String, high: Int, low: Int): Int? =
        (high downTo low).firstOrNull { text[it] == ' ' && isClauseSeparator(text[it - 1]) } ?: (high downTo low).firstOrNull { text[it] == ' ' }

    private fun splitLongChunk(chunk: String): List<String> {
        if (chunk.length <= MAX_CHUNK_CHARS) return listOf(chunk)

        val splitAt = findSplitPosition(chunk).avoidSplittingSurrogatePair(chunk)

        val head = chunk.substring(0, splitAt).trim()
        val tail = chunk.substring(splitAt).trim()
        if (head.isEmpty()) return listOf(chunk)
        if (tail.isEmpty()) return listOf(head)

        return listOf(head) + splitLongChunk(tail)
    }

    private fun findSplitPosition(chunk: String): Int {
        val clauseBoundary = findClauseBoundary(chunk)
        if (clauseBoundary >= 0) return clauseBoundary + 1

        val whitespaceBoundary = chunk.lastIndexOf(' ', startIndex = MAX_CHUNK_CHARS)
        return whitespaceBoundary.takeIf { index -> index > 0 } ?: MAX_CHUNK_CHARS
    }

    private fun Int.avoidSplittingSurrogatePair(text: String): Int {
        if (this !in 1 until text.length) return this

        val previous = text[this - 1]
        val current = text[this]
        return if (previous in highSurrogateRange && current in lowSurrogateRange) {
            this - 1
        } else {
            this
        }
    }

    private fun findClauseBoundary(chunk: String): Int {
        var best = -1
        var index = MAX_CHUNK_CHARS.coerceAtMost(chunk.length - 1)
        while (index >= MAX_CHUNK_CHARS / 2) {
            if (isClauseSeparator(chunk[index]) && chunk.getOrNull(index + 1) == ' ') {
                best = index
                break
            }
            index--
        }
        return best
    }

    private fun isClauseSeparator(char: Char): Boolean = char in CLAUSE_SEPARATORS

}

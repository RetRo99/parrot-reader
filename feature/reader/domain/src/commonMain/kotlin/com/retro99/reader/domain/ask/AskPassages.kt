package com.retro99.reader.domain.ask

import kotlin.math.ln

/** A stretch of the book's text: [start] until [end] are offsets in the book text, [text] is what stands there. */
data class AskPassage(val start: Int, val end: Int, val text: String)

/** Characters per token, the usual rule of thumb; the budget errs on the high side so a request stays under the limit. */
const val CHARS_PER_TOKEN = 4

fun estimateTokens(chars: Int): Int = (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

private const val MIN_PASSAGE = 120
private const val MAX_PASSAGE = 1_200

/**
 * The paragraphs of [text] that end at or before [bound], with their offsets. Nothing at or after [bound] is
 * ever returned, not even a part of a paragraph: the last paragraph is cut at [bound]. Very short paragraphs are
 * joined with the next (dialogue lines), very long ones are cut at a sentence end.
 */
fun passagesBefore(text: CharSequence, bound: Int): List<AskPassage> {
    val limit = bound.coerceIn(0, text.length)
    val raw = ArrayList<AskPassage>()
    var start = 0
    while (start < limit) {
        var end = start
        while (end < limit && text[end] != '\n') end++
        var from = start
        var to = end
        while (from < to && text[from].isWhitespace()) from++
        while (to > from && text[to - 1].isWhitespace()) to--
        if (to > from) raw += AskPassage(from, to, text.substring(from, to))
        start = end + 1
    }
    val joined = ArrayList<AskPassage>()
    var open: AskPassage? = null
    for (paragraph in raw) {
        val current = open
        open = if (current == null) paragraph else AskPassage(current.start, paragraph.end, current.text + "\n" + paragraph.text)
        if (open.text.length >= MIN_PASSAGE) { joined += open; open = null }
    }
    open?.let { joined += it }
    return joined.flatMap { splitLong(it) }
}

private fun splitLong(passage: AskPassage): List<AskPassage> {
    if (passage.text.length <= MAX_PASSAGE) return listOf(passage)
    val out = ArrayList<AskPassage>()
    var from = 0
    val text = passage.text
    while (from < text.length) {
        var to = minOf(text.length, from + MAX_PASSAGE)
        if (to < text.length) {
            val stop = text.lastIndexOfAny(charArrayOf('.', '!', '?', '\n'), to - 1)
            if (stop > from + MAX_PASSAGE / 2) to = stop + 1
        }
        val piece = text.substring(from, to).trim()
        if (piece.isNotEmpty()) out += AskPassage(passage.start + from, passage.start + to, piece)
        from = to
    }
    return out
}

private val STOP_WORDS = setOf(
    "the", "a", "an", "and", "or", "but", "of", "to", "in", "on", "at", "by", "for", "with", "from", "is", "are", "was", "were", "be",
    "been", "it", "its", "this", "that", "these", "those", "as", "if", "so", "not", "no", "do", "did", "does", "he", "she", "they",
    "his", "her", "their", "him", "them", "i", "you", "we", "me", "my", "what", "who", "whom", "why", "how", "when", "where", "which",
    "about", "had", "has", "have", "will", "would", "can", "could", "tell", "happened", "remind", "again",
)

/** Lower-case words of [text] worth matching on: letters and digits, no stop words, no single letters. */
fun askTerms(text: String): List<String> {
    val out = ArrayList<String>()
    val word = StringBuilder()
    fun flush() {
        if (word.length >= 2) word.toString().lowercase().takeIf { it !in STOP_WORDS }?.let(out::add)
        word.clear()
    }
    for (c in text) if (c.isLetterOrDigit()) word.append(c) else flush()
    flush()
    return out
}

/**
 * [passages] best first for [question], by BM25 (k1 1.5, b 0.75) over the passages themselves, so a rare name outweighs a
 * common word. Passages that share no word with the question are left out. Ties go to the passage nearer the reader
 * (later in the book), which is the one a question most often means.
 */
fun rankPassages(question: String, passages: List<AskPassage>): List<AskPassage> {
    val terms = askTerms(question).distinct()
    if (terms.isEmpty() || passages.isEmpty()) return emptyList()
    val docs = passages.map { passage -> askTerms(passage.text).groupingBy { it }.eachCount() }
    val lengths = docs.map { it.values.sum() }
    val average = lengths.average().coerceAtLeast(1.0)
    val n = passages.size
    val idf = terms.associateWith { term ->
        val containing = docs.count { term in it }
        ln(1.0 + (n - containing + 0.5) / (containing + 0.5))
    }
    val scored = passages.indices.mapNotNull { i ->
        var score = 0.0
        for (term in terms) {
            val tf = docs[i][term] ?: continue
            score += idf.getValue(term) * tf * 2.5 / (tf + 1.5 * (0.25 + 0.75 * lengths[i] / average))
        }
        if (score > 0) i to score else null
    }
    return scored.sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenByDescending { passages[it.first].start }).map { passages[it.first] }
}

/**
 * Takes [ranked] passages in order while they fit in [budgetTokens] (a passage that does not fit is skipped, a smaller one
 * after it may), then puts the kept ones back in reading order. The total is never above the budget.
 */
fun withinBudget(ranked: List<AskPassage>, budgetTokens: Int): List<AskPassage> {
    var left = budgetTokens
    val kept = ArrayList<AskPassage>()
    for (passage in ranked) {
        val cost = estimateTokens(passage.text.length)
        if (cost <= left) { kept += passage; left -= cost }
    }
    return kept.sortedBy { it.start }
}

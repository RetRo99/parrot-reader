package com.retro99.reader.ui.navigator

/**
 * The reader's own sentence splitter, in Kotlin.
 *
 * This is a port, line for line, of the `splitSentences` inside
 * [ChapterSentenceExtractor]'s `SENTENCE_EXTRACTION_JS` — the function the reader evaluates
 * in the WebView to decide where one sentence ends and the next begins. It exists because
 * preparing a chapter that is not on screen needs the same sentences without a page, and
 * [com.retro99.reader.ui.tts.TtsPreparedStore] keys a sentence by its **text**: if the two
 * paths disagree by one character, a chapter prepared headlessly is never found when the
 * reader plays it and every sentence is generated again, in silence.
 *
 * It is a port and not a shared call, because the reader's path is JavaScript inside a
 * WebView and JavaScript cannot call Kotlin. What holds the two together instead is
 * `ChapterSentenceSplitterTest`, whose every expectation is produced by running the
 * production script itself (`tools/parity/js_sentence_oracle.py`).
 *
 * **No divergence.** This port once judged a run of three or more full stops at its last
 * stop while the script, through the bug in 2e4d0b59, did not terminate on such a run at
 * all. The script now does the same thing the port always did, so the two agree again on
 * every text — see `tools/parity/sentence_script_test.py`, which holds the script to it.
 */

/** Half-open offsets into the text that was split: `text.substring(start, end)`. */
internal data class SentenceSpan(val start: Int, val end: Int)

/** A step of [splitSentences] left the cursor where it found it. See [requireSplitProgress]. */
internal class SentenceSplitStalled(index: Int) : IllegalStateException(
    "splitSentences made no progress at index $index",
)

/**
 * Every branch of [splitSentences] must move the cursor forward. If one ever does not, fail
 * on the spot rather than spin: that is the shape of the bug 2e4d0b59 shipped in the
 * JavaScript half of this pair, where a splitter that never returned wedged the reader's
 * whole renderer process and nothing said why.
 *
 * The script's own copy of this guard throws too, and its message reaches
 * `ChapterSentenceExtractor.parseResult`, which logs it.
 */
internal fun requireSplitProgress(previousIndex: Int, index: Int) {
    if (index == previousIndex) {
        throw SentenceSplitStalled(index)
    }
}

/**
 * Where each sentence of [text] begins and ends. [text] is a block's own characters,
 * unnormalized, because the DOM pipeline slices those same characters with these offsets.
 */
@Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
internal fun splitSentences(text: String): List<SentenceSpan> {
    val result = mutableListOf<SentenceSpan>()
    var start = 0
    var index = 0
    var previousIndex = -1
    while (index < text.length) {
        requireSplitProgress(previousIndex, index)
        previousIndex = index
        val char = text[index]
        val fullWidth = isFullWidthTerminator(char)
        if (char == '.' || char == '!' || char == '?' || char == '…' || fullWidth) {
            if (char == '.') {
                val ellipsisEnd = findEllipsisEnd(text, index)
                if (ellipsisEnd >= 0) {
                    // Judge the whole run once, at its last stop, as the script now does.
                    if (index < ellipsisEnd) {
                        index = ellipsisEnd
                        continue
                    }
                    if (!endsSentenceAfterEllipsis(text, ellipsisEnd)) {
                        index++
                        continue
                    }
                }
            }
            // The one-character ellipsis follows the same rule as three dots.
            if (char == '…' && !endsSentenceAfterEllipsis(text, index)) {
                index++
                continue
            }
            if (char == '.' && isDecimal(text, index)) {
                index++
                continue
            }
            if (char == '.' && isAbbreviation(text, index)) {
                index++
                continue
            }
            if (char == '.' && isOrdinalDot(text, index)) {
                index++
                continue
            }

            var end = index + 1
            while (end < text.length && isClosingQuote(text[end])) end++

            val next = text.getOrNull(end)
            if (fullWidth || next == null || next == ' ' || next == '\n' || next == '\t') {
                if (text.substring(start, end).isNotBlank()) {
                    result += SentenceSpan(start, end)
                }
                start = end
                while (start < text.length && (text[start] == ' ' || text[start] == '\n' || text[start] == '\t')) {
                    start++
                }
                index = start
                continue
            }
        }
        index++
    }
    if (start < text.length && text.substring(start).isNotBlank()) {
        result += SentenceSpan(start, text.length)
    }
    return result
}

private fun isDecimal(text: String, index: Int): Boolean {
    if (index <= 0 || index + 1 >= text.length) return false
    return text[index - 1].isAsciiDigit() && text[index + 1].isAsciiDigit()
}

/**
 * "3. decembra", "am 3. Dezember", "3. 12. 1800": a dot after a one to three digit number that a
 * lower-case word, a German month or the rest of a date follows is an ordinal, not a sentence end.
 * "in 1999. The next" and "Platz 3. Dann" still end. April, August, September and November are
 * English words too, so they need date evidence: a digit after them or a German date word before
 * the number. Not language-gated: the script has no book language.
 */
private fun isOrdinalDot(text: String, index: Int): Boolean {
    var digits = 0
    while (digits < 4 && index - 1 - digits >= 0 && text[index - 1 - digits].isAsciiDigit()) digits++
    if (digits < 1 || digits > 3) return false
    var next = index + 1
    if (!text.getOrNull(next).isOrdinalGap()) return false
    while (text.getOrNull(next).isOrdinalGap()) next++
    val char = text.getOrNull(next) ?: return false
    // JavaScript's /\p{Ll}/u, so ß and the like agree with the script.
    if (char.category == CharCategory.LOWERCASE_LETTER) return true
    if (char.isAsciiDigit()) {
        val before = text.substring(maxOf(0, index - digits - 12), index - digits)
        if (PREVIOUS_DATE_PART.containsMatchIn(before)) return true
        if (NEXT_DATE_PART.containsMatchIn(text.substring(next, minOf(next + 40, text.length)))) return true
    }
    val word = text.substring(next, minOf(next + 12, text.length)).takeWhile { it.isLetter() }.lowercase()
    if (word in MONTHS) return true
    if (word !in AMBIGUOUS_MONTHS) return false
    val after = text.substring(minOf(next + word.length, text.length), minOf(next + word.length + 6, text.length))
    val dateWordBefore = text.substring(maxOf(0, index - digits - 14), index - digits)
    return YEAR_AFTER.containsMatchIn(after) || DATE_WORD_BEFORE.containsMatchIn(dateWordBefore)
}

private fun Char?.isOrdinalGap(): Boolean = this == ' ' || this == '\n' || this == '\t' || this == '\r' || this == '\u00a0'

private val PREVIOUS_DATE_PART = Regex("[0-9]{1,2}\\.[ \n\t\r\u00a0]+(?![\\s\\S])")
private val NEXT_DATE_PART = Regex("^[0-9]{1,2}\\.[ \n\t\r\u00a0]+[0-9]")
private val YEAR_AFTER = Regex("^[ \n\t\r\u00a0]+[0-9]")
private val DATE_WORD_BEFORE = Regex("(^|[^\\p{L}])(am|vom|bis|zum|den|dem|seit|ab)[ \n\t\r\u00a0]+(?![\\s\\S])", RegexOption.IGNORE_CASE)
private val MONTHS = setOf("januar", "jänner", "jaenner", "februar", "märz", "maerz", "mai", "juni", "juli", "oktober", "dezember")
private val AMBIGUOUS_MONTHS = setOf("april", "august", "september", "november")

/**
 * The script's own abbreviation list and its own two rules, including the one that is not a
 * list: a token of one or two capital letters is an initialism ("U.S.", "AB.").
 */
private fun isAbbreviation(text: String, index: Int): Boolean {
    var begin = index - 1
    while (begin >= 0 && !text[begin].isJsWhitespace() && text[begin] !in ABBREVIATION_STOPS) {
        begin--
    }
    val rawToken = text.substring(begin + 1, index)
    if (rawToken.isEmpty()) return false
    if (rawToken.lowercase() in ABBREVIATIONS) return true
    return rawToken.length <= 2 && rawToken.all { character -> character in 'A'..'Z' }
}

private fun findEllipsisEnd(text: String, index: Int): Int {
    var start = index
    while (start > 0 && text[start - 1] == '.') start--
    var end = index
    while (end + 1 < text.length && text[end + 1] == '.') end++
    return if (end - start >= 2) end else -1
}

private fun endsSentenceAfterEllipsis(text: String, index: Int): Boolean {
    var next = index + 1
    while (next < text.length && text[next] in AFTER_ELLIPSIS) next++
    if (next >= text.length) return true
    val char = text[next]
    // The script's `c === c.toUpperCase() && c !== c.toLowerCase()`: a cased character that
    // is already upper case.
    return char.uppercaseChar() == char && char.lowercaseChar() != char
}

/** Japanese and Chinese sentence endings: no space follows them, so they end a sentence. */
private fun isFullWidthTerminator(char: Char): Boolean =
    char == '。' || char == '！' || char == '？' || char == '⋯'

private fun isClosingQuote(char: Char): Boolean =
    char == '"' || char == '”' || char == '\'' || char == '’' ||
        char == '」' || char == '』' || char == '）' ||
        char == '〕' || char == '】'

private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

/** The script's `/\s/`, which is JavaScript's whitespace class, not Kotlin's. */
private fun Char.isJsWhitespace(): Boolean = isWhitespace() || this == ' ' || this == '﻿'

private val ABBREVIATION_STOPS = charArrayOf('(', '[', '{', ',', '"', '\'')

/** What the script steps over before deciding whether an ellipsis ended the sentence. */
private val AFTER_ELLIPSIS = charArrayOf(' ', '\n', '\t', '"', '\'', '“', '”', '‘', '’')

private val ABBREVIATIONS = setOf(
    "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "no", "vol", "ch", "pp",
    "fig", "inc", "ltd", "co", "corp", "dept", "univ", "approx", "est", "al", "e.g", "i.e",
    "a.m", "p.m", "u.s", "u.k",
)

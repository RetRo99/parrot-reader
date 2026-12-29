package com.retro99.reader.domain.xray

import com.retro99.base.text.sameChapterHref
import com.retro99.reader.domain.position.ReadingLocator
import com.retro99.reader.domain.position.textBeforePosition

/** One reading-order file inside [XRayIndex.text]: where it starts and how long its text is. */
class XRayChapter(val href: String, val start: Int, val length: Int)

/** Where in the book something is: the file and how far through it (0..1). */
data class XRayPlace(val href: String, val progression: Double, val offset: Int)

/** A short earlier sentence with the name in it. [start]..[end] are offsets in the book text and never pass the bound; [place] says where it sits. */
data class XRayQuote(val text: String, val start: Int, val end: Int, val place: XRayPlace)

/**
 * What the book has said about a name up to the reading position, and nothing past it.
 * [count] counts mentions of the name and its variants; [neighbours] are other names that
 * most often share a paragraph with it.
 */
data class XRayCard(
    val name: String,
    val count: Int,
    val first: XRayPlace,
    val quotes: List<XRayQuote>,
    val neighbours: List<String>,
    /** The book was longer than the index holds: the card covers its first part. */
    val partial: Boolean = false,
)

/** A run of capitalised words as it stands in the text. [tokStarts] are the words' own offsets. */
internal class RawRun(
    val tokens: List<String>,
    val tokStarts: IntArray,
    val end: Int,
    val initial: Boolean,
    val paragraph: Int,
)

/**
 * The names of one book, found once from its text. The whole book is indexed, but [card] looks only
 * at what ends before a bound, so a card never says more than the reader has read: whether a word
 * is a name at all, every count, quote and neighbour are worked out from that part alone.
 */
class XRayIndex internal constructor(
    val text: CharSequence,
    val chapters: List<XRayChapter>,
    val partial: Boolean,
    val germanText: Boolean,
    internal val runs: List<RawRun>,
    /** Offsets of a capitalised word that does not start a sentence, by the word's own spelling. */
    internal val capMid: Map<String, IntArray>,
    /** Offsets of the same word in lower case, by lower-case spelling. */
    internal val lower: Map<String, IntArray>,
) {
    /**
     * The offset nothing may be read from (see [textBeforePosition]); null when [href] is not a chapter of this book.
     */
    fun boundFor(href: String, progression: Double?, quote: String = "", before: String = ""): Int? {
        val chapter = chapters.firstOrNull { sameChapterHref(it.href, href) } ?: return null
        return textBeforePosition(text, chapter.start, chapter.start + chapter.length, ReadingLocator(progression, quote, before))
    }

    /** The card for [selection] using only text before [bound]; null when it is not a name seen by then. */
    fun card(selection: String, bound: Int): XRayCard? = XRayQuery(this, bound).card(selection)

    internal fun placeOf(offset: Int): XRayPlace {
        val chapter = chapters.last { it.start <= offset }
        val progression = if (chapter.length == 0) 0.0 else ((offset - chapter.start).toDouble() / chapter.length).coerceIn(0.0, 1.0)
        return XRayPlace(chapter.href, progression, offset)
    }

    companion object {
        /** The most text one book's index holds: about 10 MB of memory. */
        const val MAX_CHARS = 5_000_000

        /** Builds the index from (href, plain text) of each reading-order file. */
        fun build(files: List<Pair<String, String>>, maxChars: Int = MAX_CHARS): XRayIndex =
            Builder(maxChars).also { builder -> files.forEach { (href, text) -> builder.add(href, text) } }.finish()
    }

    /**
     * Takes the chapters one at a time and keeps only their text in one buffer, so a book is never held twice.
     * Chapters past [maxChars] are left out ([XRayIndex.partial]).
     */
    class Builder(private val maxChars: Int = MAX_CHARS) {
        private val all = StringBuilder()
        private val chapters = ArrayList<XRayChapter>()
        private val runs = ArrayList<RawRun>()
        private val capMid = HashMap<String, IntBuilder>()
        private val lower = HashMap<String, IntBuilder>()
        private var partial = false

        fun add(href: String, text: String) {
            if (partial) return
            var chapter = text
            if (all.length + chapter.length > maxChars) {
                partial = true
                if (chapters.isNotEmpty()) return
                chapter = chapter.take(maxChars)
            }
            val base = all.length
            chapters += XRayChapter(href, base, chapter.length)
            all.append(chapter).append('\n')
            scan(chapter, base)
        }

        private fun scan(text: String, base: Int) {
            val tokens = ArrayList<String>()
            val starts = ArrayList<Int>()
            var runEnd = 0
            var runInitial = false
            var runParagraph = 0
            var paragraph = 0
            var lastEnd = 0

            fun flush() {
                if (tokens.isEmpty()) return
                runs += RawRun(tokens.toList(), IntArray(starts.size) { starts[it] + base }, runEnd + base, runInitial, runParagraph + base)
                tokens.forEachIndexed { index, token ->
                    if (!(index == 0 && runInitial)) capMid.getOrPut(token) { IntBuilder() }.add(starts[index] + base)
                }
                tokens.clear(); starts.clear()
            }

            forEachWord(text) { start, end, core, capitalised ->
                for (j in lastEnd until start) if (text[j] == '\n') paragraph = j + 1
                if (capitalised) {
                    val joins = tokens.isNotEmpty() && joinsRun(text, runEnd, start, tokens.last())
                    if (!joins) {
                        flush()
                        runInitial = startsSentence(text, start)
                        runParagraph = paragraph
                    }
                    tokens += core; starts += start; runEnd = end
                } else {
                    flush()
                    lower.getOrPut(core.lowercase()) { IntBuilder() }.add(start + base)
                }
                lastEnd = end
            }
            flush()
        }

        fun finish(): XRayIndex = XRayIndex(
            all, chapters, partial, looksGerman(all), runs,
            capMid.mapValues { it.value.toArray() }, lower.mapValues { it.value.toArray() },
        )
    }
}

/** Whether a sample from the middle of [text] is German: its common function words are a large share of the words. */
internal fun looksGerman(text: CharSequence): Boolean {
    val from = maxOf(0, text.length / 2 - 15_000)
    val sample = text.subSequence(from, minOf(text.length, from + 30_000)).toString()
    var words = 0
    var german = 0
    forEachWord(sample) { _, _, core, _ ->
        words++
        if (core.lowercase() in GERMAN_WORDS) german++
    }
    return words >= 40 && german * 100 >= words * 12
}

private val GERMAN_WORDS = setOf("der", "die", "das", "und", "nicht", "ist", "ein", "eine", "ich", "sie", "mit", "von", "den", "dem", "auf", "sich", "auch", "war", "es", "zu")

internal class IntBuilder {
    private var data = IntArray(4)
    private var size = 0
    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }
    fun toArray(): IntArray = data.copyOf(size)
}

/** How many of the sorted [this] are below [bound]. */
internal fun IntArray?.countBelow(bound: Int): Int {
    if (this == null) return 0
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid] < bound) lo = mid + 1 else hi = mid
    }
    return lo
}

/**
 * Calls [onWord] for every word of [text]: its start, its end without a possessive or a contraction
 * ("Darcy's" ends before the apostrophe), that core, and whether it is capitalised
 * (a capital then a lower-case letter: not "I", not "CHAPTER").
 */
internal inline fun forEachWord(text: CharSequence, onWord: (start: Int, end: Int, core: String, capitalised: Boolean) -> Unit) {
    var i = 0
    val n = text.length
    while (i < n) {
        if (!text[i].isLetter()) { i++; continue }
        val start = i
        var core = -1
        while (i < n) {
            val c = text[i]
            if (c.isLetter()) i++
            else if ((c == '\'' || c == '’' || c == '-') && i + 1 < n && text[i + 1].isLetter() && i > start) {
                if (c != '-' && core < 0) core = i // the part before an apostrophe is the word
                i++
            } else break
        }
        val end = if (core >= 0) core else i
        val word = text.subSequence(start, end).toString()
        onWord(start, end, word, word.length >= 2 && word[0].isUpperCase() && word.any { it.isLowerCase() })
    }
}

/** A capitalised word continues the run when only one space (or ". " after an honorific) separates them. */
private fun joinsRun(text: CharSequence, runEnd: Int, start: Int, previous: String): Boolean {
    val gap = start - runEnd
    return when (gap) {
        1 -> text[runEnd] == ' ' || text[runEnd] == ' '
        2 -> text[runEnd] == '.' && text[runEnd + 1].isWhitespace() && text[runEnd + 1] != '\n' && previous.lowercase() in HONORIFICS
        else -> false
    }
}

/** Whether the word at [start] opens a sentence or a quoted line, where a capital proves nothing. */
internal fun startsSentence(text: CharSequence, start: Int): Boolean {
    var j = start - 1
    var quote = false
    while (j >= 0 && text[j] in "  \"“‘«'([—–-*_") {
        if (text[j] in "\"“‘«'") quote = true
        j--
    }
    if (j >= 0 && text[j] == '.') { // "Mr. Darcy" apart: the dot ends an abbreviation, not a sentence
        var w = j
        while (w > 0 && text[w - 1].isLetter()) w--
        if (text.subSequence(w, j).toString().lowercase() in HONORIFICS) return quote
    }
    return quote || j < 0 || text[j] == '\n' || text[j] in ".!?…"
}

internal val HONORIFICS = setOf(
    "mr", "mrs", "miss", "ms", "mx", "mister", "dr", "sir", "lady", "lord", "madam", "madame", "mme", "mlle",
    "monsieur", "captain", "colonel", "major", "general", "lieutenant", "professor", "prof", "rev", "reverend",
    "st", "saint", "count", "countess", "duke", "duchess", "prince", "princess", "herr", "frau", "sr", "sra", "don",
)

/** Capitalised words that are never a name in a story, though the lower-case test would let them through. */
internal val NOT_NAMES = setOf(
    "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
)

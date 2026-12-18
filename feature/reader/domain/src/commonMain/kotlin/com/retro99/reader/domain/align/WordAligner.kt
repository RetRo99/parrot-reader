package com.retro99.reader.domain.align

import com.retro99.reader.domain.translate.TextNormalizer

/** One word the speech model heard: its text, where it starts on the audiobook's single timeline and where its last token was heard. */
class HeardWord(val text: String, val startMs: Long, val endMs: Long = startMs)

/**
 * Words a person says for [word] as the book prints it, in matching form (lowercase, folded, no
 * punctuation). "well-known" is two words, "1607" is "sixteen oh seven", "42" is "forty two": the
 * speech model writes what it heard, so numbers must be spoken before they can match.
 */
fun spokenWords(word: String): List<String> {
    val text = TextNormalizer.normalizeString(word)
    val out = ArrayList<String>(2)
    for (part in text.split('-', '/', '.', ',', '—').filter { it.isNotEmpty() }) {
        var run = StringBuilder()
        fun flush() {
            if (run.isNotEmpty()) out += run.toString().trim('\'', '"')
            run = StringBuilder()
        }
        for (ch in part) {
            if (ch.isLetterOrDigit() || ch == '\'') run.append(ch) else flush()
        }
        flush()
    }
    return out.filter { it.isNotEmpty() }.flatMap { if (it.all(Char::isDigit)) spokenNumber(it) else listOf(it) }
}

private val headingWords = setOf("chapter", "book", "part", "canto", "stave", "act", "scene", "section", "volume", "letter", "article")
private val romanNumeral = Regex("^(?=[IVXLCDM]+$)M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})$")

/**
 * [spokenWords] of [word] when it follows [previous] in the text: a Roman numeral after "Chapter", "Book" and the like
 * is said as a number ("CHAPTER IV." is "chapter four"); anywhere else "IV" stays the word it looks like.
 */
fun spokenWordsAfter(previous: String?, word: String): List<String> {
    if (previous != null && previous.trim().trimEnd('.', ',', ':', ';').lowercase() in headingWords) romanNumeralValue(word)?.let { return spokenNumber(it.toString()) }
    return spokenWords(word)
}

/** The number [word] is as a Roman numeral ("XIV." is 14), or null when it is not one. */
fun romanNumeralValue(word: String): Int? {
    val numeral = word.trim().trimEnd('.', ',', ':', ';')
    if (!romanNumeral.matches(numeral)) return null
    val values = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
    var total = 0
    for (i in numeral.indices) {
        val v = values.getValue(numeral[i])
        total += if (i + 1 < numeral.length && values.getValue(numeral[i + 1]) > v) -v else v
    }
    return total
}

private val ones = listOf(
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
)
private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

private fun below100(n: Int): List<String> = if (n < 20) listOf(ones[n]) else listOfNotNull(tens[n / 10], if (n % 10 > 0) ones[n % 10] else null)

private fun below1000(n: Int): List<String> =
    if (n < 100) below100(n) else listOf(ones[n / 100], "hundred") + (if (n % 100 > 0) listOf("and") + below100(n % 100) else emptyList())

/** English reading of a digit string; years 1100 to 2099 as years, over a million digit by digit. */
fun spokenNumber(digits: String): List<String> {
    // Digits of other scripts (Arabic-Indic, full width) count as their value; a char that is no digit stays as it is.
    val ascii = digits.map { c -> c.digitToIntOrNull()?.let { '0' + it } ?: c }.joinToString("")
    fun digitByDigit() = ascii.map { c -> if (c in '0'..'9') ones[c - '0'] else c.toString() }
    val n = ascii.toIntOrNull() ?: return digitByDigit()
    if (ascii.length > 7 || (ascii.length > 1 && ascii[0] == '0') || ascii.any { it !in '0'..'9' }) return digitByDigit()
    if (ascii.length == 4 && n in 1100..2099 && n % 100 != 0) {
        val tail = n % 100
        return below100(n / 100) + if (tail < 10) listOf("oh", ones[tail]) else below100(tail)
    }
    if (n < 1000) return below1000(n)
    val parts = ArrayList<String>()
    if (n >= 1_000_000) { parts += below1000(n / 1_000_000) + "million" }
    val thousands = (n / 1000) % 1000
    if (thousands > 0) parts += below1000(thousands) + "thousand"
    if (n % 1000 > 0) parts += below1000(n % 1000)
    return parts
}

/**
 * Gives each book word a start time from what the narrator was heard to say. Words the speech model
 * missed, an intro and outro the book does not have (and book text the narrator never read) are
 * expected. [bookWords] are the book's words as printed; the result holds a start in ms per book
 * word, or -1 where the audio does not cover it (before the first and after the last matched word).
 *
 * Unique 4-word runs found in both texts are anchors; the longest increasing chain of them is kept,
 * chains of fewer than [MIN_ANCHORS_IN_RUN] anchors that lie far from the rest are dropped (the
 * narrator's "This is a LibriVox recording" is the book's licence text for one run), and what lies
 * between two anchors is matched word by word (longest common subsequence), the rest interpolated; with a [gapAligner] the
 * words no heard word matched are placed by the audio itself first, and keep the interpolated time only where it cannot say.
 * [needed] says which book words' times matter (the first word of each sentence): such a word that no heard word matched takes
 * the time of the word heard in its place where the heard words say which that is ([heardInPlaceOf]), and the aligner is only
 * asked about the stretches that still hold one, since it costs a run of the speech model each. A start that is still a guess
 * after both (timed by the aligner, or spread between its neighbours) and lies inside a pause that [pauses] finds moves to
 * [PAUSE_LEAD_MS] before the pause's end, unless that would put it at or after the next sentence's start.
 * A Roman numeral marked in [headings] (a sentence of one word in a block of its own, "II.") is a heading the narrator reads as "chapter two";
 * the same word inside a paragraph ("I.") stays the word.
 * [ends], when given, receives per book word the time its last token was heard (the matched heard word's [HeardWord.endMs]); words no heard word matched keep what it held.
 */
fun alignWords(bookWords: List<String>, heard: List<HeardWord>, gapAligner: GapAligner? = null, needed: BooleanArray? = null, pauses: PauseFinder? = null, ends: LongArray? = null, headings: BooleanArray? = null): LongArray {
    val result = LongArray(bookWords.size) { -1L }
    if (bookWords.isEmpty() || heard.isEmpty()) return result
    val bookTokens = ArrayList<String>()
    val owner = ArrayList<Int>()
    bookWords.forEachIndexed { index, word ->
        val alone = headings != null && headings[index]
        val spoken = (if (alone) romanNumeralValue(word)?.let { listOf("chapter") + spokenNumber(it.toString()) } else null) ?: spokenWordsAfter(bookWords.getOrNull(index - 1), word)
        spoken.forEach { bookTokens += it; owner += index }
    }
    val heardTokens = heard.flatMap { word -> spokenWords(word.text).map { it to word.startMs } }
    if (bookTokens.isEmpty() || heardTokens.isEmpty()) return result
    val heardText = heardTokens.map { it.first }

    val matchedHeard = IntArray(bookTokens.size) { -1 }
    val unspread = BooleanArray(bookTokens.size)
    val anchors = anchorChain(bookTokens, heardText)
    for ((b, h) in anchors) repeat(ANCHOR) { matchedHeard[b + it] = h + it }
    // Between two anchors the words are matched one by one; before the first and after the last there is
    // only the narrator's intro and outro or the book's front and back matter, so nothing is matched there.
    for (k in 0 until anchors.size - 1) {
        val b0 = anchors[k].first + ANCHOR
        val h0 = anchors[k].second + ANCHOR
        val b1 = anchors[k + 1].first
        val h1 = anchors[k + 1].second
        val bookGap = b1 - b0
        val heardGap = h1 - h0
        val alike = bookGap <= 3 * heardGap + 3 && heardGap <= 3 * bookGap + 3
        if (bookGap > 0 && heardGap > 0 && bookGap.toLong() * heardGap <= MAX_CELLS) {
            val pairs = ArrayList<Pair<Int, Int>>()
            lcs(bookTokens, b0, b1, heardText, h0, h1) { b, h -> pairs += b to h }
            // Gaps of about the same length are a stretch the speech model got partly wrong (names, old spellings): every match counts
            // except a stray one far from its neighbours (keepConnected). A gap that is noticeably longer on one side must still
            // be matched on half its words, or the matches are scattered common words ("a", "the", "chapter") and only runs of three
            // or more words count. Nothing is spread over a gap that is not like that.
            val similarLength = maxOf(bookGap, heardGap) <= 3 * minOf(bookGap, heardGap) / 2 + 2
            val alikeText = alike && (similarLength || pairs.size * 2 >= minOf(bookGap, heardGap))
            if (alikeText) keepConnected(pairs, b0, h0, matchedHeard) else keepRuns(pairs, matchedHeard)
            if (!alikeText) for (b in b0 until b1) unspread[b] = true
        } else if (bookGap > 0 && !alike) {
            for (b in b0 until b1) unspread[b] = true
        }
    }
    val heardMs = LongArray(heardTokens.size) { heardTokens[it].second }
    val tokenMs = LongArray(bookTokens.size) { -1L }
    for (i in tokenMs.indices) if (matchedHeard[i] >= 0) tokenMs[i] = heardMs[matchedHeard[i]]
    if (ends != null) {
        val heardEnd = heard.flatMap { word -> spokenWords(word.text).map { word.endMs } }
        for (i in bookTokens.indices) if (matchedHeard[i] >= 0 && (i == bookTokens.lastIndex || owner[i + 1] != owner[i])) ends[owner[i]] = heardEnd[matchedHeard[i]]
    }
    // A sentence's first word that no heard word matched: the word heard in its place gives its time, before the audio is asked.
    // The sentence starts that are still a guess after that: the audio aligner or the spread between the neighbours times them.
    val guessed = ArrayList<Int>()
    if (needed != null) {
        var lastPaired = -1
        for (s in bookTokens.indices) {
            if (matchedHeard[s] >= 0 || !needed[owner[s]] || (s > 0 && owner[s - 1] == owner[s])) continue
            val h = heardInPlaceOf(bookTokens, heardText, heardMs, matchedHeard, s)
            if (h > lastPaired) { tokenMs[s] = heardMs[h]; lastPaired = h } else guessed += s
        }
    }
    var firstKnown = tokenMs.indexOfFirst { it >= 0 }
    val lastKnown = tokenMs.indexOfLast { it >= 0 }
    if (firstKnown < 0) return result
    if (gapAligner != null) {
        val wanted = needed?.let { n -> BooleanArray(bookTokens.size) { n[owner[it]] } }
        refineHead(bookTokens, tokenMs, firstKnown, gapAligner)
        firstKnown = tokenMs.indexOfFirst { it >= 0 } // the head may have been timed
        refineGaps(bookTokens, tokenMs, unspread, wanted, firstKnown, lastKnown, gapAligner)
    }
    var prev = firstKnown
    for (i in firstKnown + 1..lastKnown) {
        if (tokenMs[i] < 0) continue
        // Words between two matched words get a time spread over the audio between them, unless that audio is far longer than the
        // words could take (a dropped stray match, an outro and intro between): then nothing says where they were read.
        val roomy = tokenMs[i] - tokenMs[prev] > MAX_MS_PER_WORD * (i - prev) + MAX_SLACK_MS
        if (!roomy) for (gap in prev + 1 until i) if (!unspread[gap]) tokenMs[gap] = tokenMs[prev] + (tokenMs[i] - tokenMs[prev]) * (gap - prev) / (i - prev)
        prev = i
    }
    // A guessed start that lies inside a pause: the sentence starts where the narrator speaks again, though not after its next matched word.
    if (pauses != null) for (s in guessed) {
        val guess = tokenMs[s]
        if (guess < 0) continue
        val ahead = (pauses.pauseEnd(guess) ?: continue) - guess
        if (ahead <= PAUSE_MIN_AHEAD_MS || ahead > PAUSE_MAX_AHEAD_MS) continue
        val moved = guess + ahead - PAUSE_LEAD_MS
        val next = (s + 1..minOf(bookTokens.lastIndex, s + PAIR_REACH)).firstOrNull { matchedHeard[it] >= 0 }
        // Starts stay in order: two guesses in one pause would both land on its end, so only the later sentence takes it.
        val nextStart = (s + 1..bookTokens.lastIndex).firstOrNull { needed!![owner[it]] && owner[it] != owner[it - 1] && tokenMs[it] >= 0 }
        if ((next == null || moved <= tokenMs[next]) && (nextStart == null || moved < tokenMs[nextStart])) tokenMs[s] = moved
    }
    // A word starts with its first spoken word that has a time (a moved start is later than the guesses for the rest of "sixteen oh seven").
    for (i in firstKnown..lastKnown) if (result[owner[i]] < 0) result[owner[i]] = tokenMs[i]
    return result
}

/**
 * The heard word said in place of book token [s], a sentence's first word that no heard word matched, or -1 when the heard words
 * do not say: the speech model heard something there ("poetan" for "Powhatan"), and the matcher dropped it for its spelling.
 * [matched] holds each book token's heard token, -1 for none. With the word before [s] matched and about as many unexplained heard
 * words as book words up to the next matched one, the first unexplained heard word is it. Otherwise book and heard words are walked
 * back together from the next matched word: one word the model dropped or added is stepped over; two unlike pairs in a row,
 * too many misses, or a heard word unlike [s] at the end give no answer, so text nobody read gets no time from here.
 */
private fun heardInPlaceOf(book: List<String>, heard: List<String>, heardMs: LongArray, matched: IntArray, s: Int): Int {
    val bn = (s + 1..minOf(book.lastIndex, s + PAIR_REACH)).firstOrNull { matched[it] >= 0 } ?: return -1
    val bp = (s - 1 downTo maxOf(0, s - PAIR_REACH)).firstOrNull { matched[it] >= 0 }
    val hn = matched[bn]
    // Nothing matched in front (the book's first heading): the heard words of about the last 40 before the next matched one count.
    val hp = if (bp != null) matched[bp] else maxOf(-1, hn - PAIR_HEAD_REACH - 1)
    if (hn - hp <= 1) return -1
    val notBefore = if (bp != null) heardMs[hp] else 0L
    if (bp == s - 1 && hn - hp - 1 <= (bn - s) + PAIR_EXTRA_HEARD && heardMs[hp + 1] >= notBefore) {
        // More heard words than book words: the first ones may be a short outro ("the end"), so what was heard must be like the word,
        // alone or with the words after it ("i am" for "I'm"); if not, the walk below decides.
        val extra = hn - hp - 1 - (bn - s)
        if (extra <= 0 || (0..extra).any { wordSimilarity(book[s], heard.subList(hp + 1, hp + 2 + it).joinToString("")) >= PAIR_MIN_ALIKE }) return hp + 1
    }
    var i = bn - 1
    var j = hn - 1
    var miss = 0
    var run = 0
    while (i >= s && j > hp) {
        val alike = wordSimilarity(book[i], heard[j])
        if (alike >= PAIR_MIN_ALIKE) {
            run = 0
        } else if (i > s && wordSimilarity(book[i - 1], heard[j]) >= PAIR_SAME_WORD) {
            i--; miss++; continue // the model dropped this book word
        } else if (j - 1 > hp && wordSimilarity(book[i], heard[j - 1]) >= PAIR_SAME_WORD) {
            j--; continue // the model heard an extra word
        } else {
            miss++
            if (++run >= 2) return -1
        }
        if (i == s) return if (alike >= PAIR_MIN_ALIKE && miss <= PAIR_MAX_MISS_SHARE * (bn - s) + 0.5 && heardMs[j] >= notBefore) j else -1
        i--; j--
    }
    return -1
}

/** How alike two words are, 0 to 1: one minus their edit distance over the longer one's length. */
internal fun wordSimilarity(a: String, b: String): Double {
    if (a == b) return 1.0
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        prev = cur.also { cur = prev }
    }
    return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
}

// Values of the accuracy study (docs/manual-qa-evidence/2026-11-14/align-accuracy-study/STUDY.md), fixed before scoring; its sweep shows they are not sensitive.
private const val PAIR_REACH = 60
private const val PAIR_HEAD_REACH = 40
private const val PAIR_EXTRA_HEARD = 2
private const val PAIR_MIN_ALIKE = 0.5
private const val PAIR_SAME_WORD = 0.8
private const val PAIR_MAX_MISS_SHARE = 0.34
private const val PAUSE_MIN_AHEAD_MS = 60L
private const val PAUSE_MAX_AHEAD_MS = 2_500L
private const val PAUSE_LEAD_MS = 20L

/**
 * The words just before the first matched one: a book's title or first heading is read after the narrator's intro, with no matched words
 * in front of it to bracket it. The longest tail of [HEAD_SIZES] words that the audio before the first match holds well enough gets its times
 * (front matter the narrator never read is longer than the heading, so the longer tails fail the aligner's check and the shorter ones are tried).
 */
private fun refineHead(tokens: List<String>, tokenMs: LongArray, first: Int, aligner: GapAligner) {
    var after = 0
    while (after < GAP_CONTEXT && first + after < tokens.size && tokenMs[first + after] >= 0) after++
    if (first == 0 || after == 0) return
    val from = maxOf(0L, tokenMs[first] - HEAD_AUDIO_MS)
    val to = tokenMs[first + after - 1] + GAP_TAIL_MS
    for (size in HEAD_SIZES) {
        if (size > first) continue
        val times = aligner.align(tokens.subList(first - size, first + after), 0, after, from, to) ?: continue
        if (times.size != size + after) continue
        val head = times.take(size)
        if (head.zipWithNext().any { (a, b) -> a > b } || head.any { it < from || it > tokenMs[first] }) continue
        for (k in 0 until size) tokenMs[first - size + k] = head[k]
        return
    }
}

/** Stretches of unmatched words between matched ones, timed by [aligner] where it can; a result outside the neighbours' times is ignored. */
private fun refineGaps(tokens: List<String>, tokenMs: LongArray, unspread: BooleanArray, wanted: BooleanArray?, first: Int, last: Int, aligner: GapAligner) {
    var i = first
    while (i <= last) {
        if (tokenMs[i] >= 0) { i++; continue }
        var j = i
        while (j <= last && tokenMs[j] < 0) j++
        if (j > last) break
        if ((i until j).none { unspread[it] } && j - i <= MAX_GAP_TOKENS && (wanted == null || (i until j).any { wanted[it] })) {
            var before = 0
            while (before < GAP_CONTEXT && i - before - 1 >= first && tokenMs[i - before - 1] >= 0) before++
            var after = 0
            while (after < GAP_CONTEXT && j + after <= last && tokenMs[j + after] >= 0) after++
            val from = maxOf(0L, tokenMs[i - before] - GAP_LEAD_MS)
            val to = tokenMs[j + after - 1] + GAP_TAIL_MS
            if (before > 0 && after > 0 && to - from <= MAX_GAP_AUDIO_MS) {
                val times = aligner.align(tokens.subList(i - before, j + after), before, after, from, to)
                if (times != null && times.size == j - i + before + after) {
                    val gap = (0 until j - i).map { times[before + it] }
                    val inOrder = gap.zipWithNext().all { (a, b) -> a <= b }
                    if (inOrder && gap.all { it >= tokenMs[i - 1] && it <= tokenMs[j] }) for (k in gap.indices) tokenMs[i + k] = gap[k]
                }
            }
        }
        i = j
    }
}

private const val GAP_CONTEXT = 3
private const val HEAD_AUDIO_MS = 40_000L
private val HEAD_SIZES = listOf(16, 12, 10, 8, 7, 6, 5, 4, 3, 2)
private const val GAP_LEAD_MS = 300L
private const val GAP_TAIL_MS = 1_000L
private const val MAX_GAP_TOKENS = 120
private const val MAX_GAP_AUDIO_MS = 40_000L
private val numberWords: Set<String> by lazy { (ones + tens + listOf("hundred", "thousand", "million")).filter { it.isNotEmpty() }.toSet() }

/**
 * "chapter two" in the audio (the narrator's outro, or the heading of another chapter) is not the book's "chapter three": the heading word
 * is the same, but the number after it says another chapter, so the two words must not be paired.
 */
private fun falseHeading(book: List<String>, heard: List<String>, b: Int, h: Int): Boolean {
    if (book[b] !in headingWords) return false
    val bookNext = book.getOrNull(b + 1) ?: return false
    val heardNext = heard.getOrNull(h + 1) ?: return false
    return bookNext in numberWords && heardNext in numberWords && bookNext != heardNext
}

private const val ANCHOR = 4
private const val MIN_ANCHORS_IN_RUN = 5
private const val MIN_RUN_IN_GAP = 3
private const val MAX_STRAY_SKIP = 8
private const val MAX_MS_PER_WORD = 2_000L
private const val MAX_SLACK_MS = 5_000L
private const val MAX_CELLS = 4_000_000L

/** The (book token, heard token) starts of the kept anchor chain, in order. */
private fun anchorChain(book: List<String>, heard: List<String>): List<Pair<Int, Int>> {
    fun grams(tokens: List<String>): Map<String, Int> {
        val seen = HashMap<String, Int>()
        for (i in 0..tokens.size - ANCHOR) {
            val key = tokens.subList(i, i + ANCHOR).joinToString(" ")
            seen[key] = if (seen.containsKey(key)) -1 else i
        }
        return seen
    }
    val inHeard = grams(heard)
    val pairs = ArrayList<Pair<Int, Int>>()
    for ((key, b) in grams(book)) {
        if (b < 0) continue
        val h = inHeard[key] ?: continue
        if (h >= 0 && (0 until ANCHOR).none { falseHeading(book, heard, b + it, h + it) }) pairs += b to h
    }
    pairs.sortBy { it.first }
    // Longest increasing subsequence by the heard index (patience sorting).
    val tails = ArrayList<Int>()
    val tailIndex = ArrayList<Int>()
    val prev = IntArray(pairs.size) { -1 }
    for ((i, pair) in pairs.withIndex()) {
        var lo = 0
        var hi = tails.size
        while (lo < hi) { val mid = (lo + hi) / 2; if (tails[mid] < pair.second) lo = mid + 1 else hi = mid }
        if (lo == tails.size) { tails += pair.second; tailIndex += i } else { tails[lo] = pair.second; tailIndex[lo] = i }
        prev[i] = if (lo > 0) tailIndex[lo - 1] else -1
    }
    val chain = ArrayList<Pair<Int, Int>>()
    var at = tailIndex.lastOrNull() ?: return emptyList()
    while (at >= 0) { chain += pairs[at]; at = prev[at] }
    chain.reverse()
    // Cut where book and audio drift apart (more than a quarter of the span, at least 150 tokens) and drop the small runs.
    val runs = ArrayList<MutableList<Pair<Int, Int>>>()
    for (pair in chain) {
        val last = runs.lastOrNull()?.last()
        val drift = if (last == null) 0 else kotlin.math.abs((pair.first - last.first) - (pair.second - last.second))
        val span = if (last == null) 0 else maxOf(pair.first - last.first, pair.second - last.second)
        if (last == null || drift > maxOf(150, span / 4)) runs += mutableListOf(pair) else runs.last() += pair
    }
    val kept = runs.filter { it.size >= MIN_ANCHORS_IN_RUN }
    // Runs must still increase together after dropping some; overlapping anchors (one word apart) are fine.
    val out = ArrayList<Pair<Int, Int>>()
    for (run in kept) for (pair in run) {
        val last = out.lastOrNull()
        if (last == null || (pair.first > last.first && pair.second > last.second)) out += pair
    }
    return out
}

/**
 * Keeps the matches of a gap whose two texts read alike, except a run of one or two words that sits more than [MAX_STRAY_SKIP]
 * heard words away from its neighbour (the previous run, or the gap's start) on one side but not on the book side: it is the
 * same common word met earlier in the audio ("chapter" in the narrator's outro), not this word's reading.
 */
private fun keepConnected(pairs: List<Pair<Int, Int>>, b0: Int, h0: Int, matchedHeard: IntArray) {
    val runs = ArrayList<List<Pair<Int, Int>>>()
    var from = 0
    for (i in 1..pairs.size) {
        if (i < pairs.size && pairs[i].first == pairs[i - 1].first + 1 && pairs[i].second == pairs[i - 1].second + 1) continue
        runs += pairs.subList(from, i)
        from = i
    }
    for ((k, run) in runs.withIndex()) {
        if (run.size <= 2) {
            val beforeBook = run.first().first - (runs.getOrNull(k - 1)?.last()?.first?.plus(1) ?: b0)
            val beforeHeard = run.first().second - (runs.getOrNull(k - 1)?.last()?.second?.plus(1) ?: h0)
            val next = runs.getOrNull(k + 1)
            val afterBook = (next?.first()?.first ?: Int.MAX_VALUE) - (run.last().first + 1)
            val afterHeard = (next?.first()?.second ?: Int.MAX_VALUE) - (run.last().second + 1)
            if (next != null && afterHeard - afterBook > MAX_STRAY_SKIP) continue
            if (beforeHeard - beforeBook > MAX_STRAY_SKIP) continue
        }
        for ((b, h) in run) matchedHeard[b] = h
    }
}

/** Keeps only the matches that sit in runs of [MIN_RUN_IN_GAP] or more consecutive words on both sides. */
private fun keepRuns(pairs: List<Pair<Int, Int>>, matchedHeard: IntArray) {
    var from = 0
    for (i in 1..pairs.size) {
        if (i < pairs.size && pairs[i].first == pairs[i - 1].first + 1 && pairs[i].second == pairs[i - 1].second + 1) continue
        if (i - from >= MIN_RUN_IN_GAP) for (k in from until i) matchedHeard[pairs[k].first] = pairs[k].second
        from = i
    }
}

/** Longest common subsequence of book[b0 until b1] and heard[h0 until h1]; each match goes to [onMatch]. */
private fun lcs(book: List<String>, b0: Int, b1: Int, heard: List<String>, h0: Int, h1: Int, onMatch: (Int, Int) -> Unit) {
    val n = b1 - b0
    val m = h1 - h0
    val table = Array(n + 1) { IntArray(m + 1) }
    fun same(i: Int, j: Int) = book[b0 + i] == heard[h0 + j] && !falseHeading(book, heard, b0 + i, h0 + j)
    for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
        table[i][j] = if (same(i, j)) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
    }
    var i = 0
    var j = 0
    while (i < n && j < m) {
        when {
            same(i, j) -> { onMatch(b0 + i, h0 + j); i++; j++ }
            table[i + 1][j] >= table[i][j + 1] -> i++
            else -> j++
        }
    }
}

/** After this much audio the first check of "are these the same book" runs. */
const val EARLY_CHECK_MS = 10 * 60_000L

/** Under this share of heard words timed by the book, the books are taken for different ones. */
const val MIN_MATCH_SHARE = 0.30f

/** The share of [heard] words that the book's text explains (timed by [alignWords]), 0 to 1. */
fun matchShare(bookWords: List<String>, heard: List<HeardWord>): Float {
    if (bookWords.isEmpty() || heard.isEmpty()) return 0f
    // A book word gets a time only inside a chain of unique 4-word runs both texts share, so common words alone score nothing.
    val timed = alignWords(bookWords, heard).count { it >= 0 }
    return (timed.toFloat() / heard.size).coerceAtMost(1f)
}

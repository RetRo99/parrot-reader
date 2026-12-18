package com.retro99.reader.ui.previously

import com.retro99.reader.ui.recap.ReaderRecapBanner
import com.retro99.reader.ui.recap.readerRecapBanner
import com.retro99.reader.ui.reader.ChapterWords
import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.domain.position.ReadingLocator
import com.retro99.reader.domain.position.textBeforePosition
import com.retro99.reader.domain.recap.SessionRecap
import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

/** Default days away before "Previously..." is offered; 0 in settings turns it off. */
const val PREVIOUSLY_DEFAULT_DAYS = 7
const val PREVIOUSLY_MAX_DAYS = 90

private const val DAY_MS = 86_400_000L
private const val PASSAGE_CHARS = 900
private const val DEFAULT_WPM = 230

/**
 * What the "Previously..." sheet shows. Built only from text before the reading position,
 * so it can never give away what comes next. [summary] is the AI recap when one is available.
 */
data class PreviouslyCard(
    val chapterTitle: String?,
    /** The last sentences before the position, in reading order. */
    val passage: String,
    val names: List<String>,
    val percent: Int?,
    val minutesLeft: Int?,
    val daysAway: Int,
    val summary: String? = null,
) {
    // Book text stays out of logs.
    override fun toString(): String = "PreviouslyCard(chars=${passage.length}, names=${names.size}, daysAway=$daysAway)"
}

/**
 * Offer only a book already begun (a new book has nothing to recall), last read at least [days]
 * days ago. [days] <= 0 is the off switch; an unknown last-read time never offers.
 */
fun shouldOfferPreviously(lastReadAtMs: Long?, nowMs: Long, days: Int, progression: Double?): Boolean {
    if (days <= 0 || lastReadAtMs == null || lastReadAtMs <= 0) return false
    if (progression == null || !progression.isFinite() || progression <= 0.0) return false
    return nowMs - lastReadAtMs >= days * DAY_MS
}

fun daysAway(lastReadAtMs: Long, nowMs: Long): Int = ((nowMs - lastReadAtMs) / DAY_MS).toInt().coerceAtLeast(0)

/**
 * The spoiler bound: the whole sentences of a chapter that end before the reader's place, by the shared
 * [textBeforePosition] (feature/reader/domain). The place is found from the saved position's own words
 * ([quote] = the first words on the page, [before] = the words ahead of them), never from a progression, which
 * follows the layout and runs far ahead in an image-heavy chapter. When the words cannot be found the bound is the
 * chapter START, so nothing of this chapter is used and the caller falls back to earlier chapters.
 */
fun sentencesBefore(sentences: List<String>, progression: Double?, quote: String, before: String): List<String> {
    if (sentences.isEmpty()) return emptyList()
    val text = sentences.joinToString(" ")
    val offset = textBeforePosition(text, 0, text.length, ReadingLocator(progression, quote, before))
    var start = 0
    val kept = ArrayList<String>()
    for (sentence in sentences) {
        if (start + sentence.length > offset) break
        kept += sentence
        start += sentence.length + 1
    }
    return kept
}

/**
 * What was read: the current chapter up to the place, or, when none of it can be vouched for, the most recent
 * earlier chapter with text ([earlier], nearest first, read in full because the reader has passed it).
 */
fun readBefore(current: List<String>, progression: Double?, quote: String, before: String, earlier: List<List<String>>): List<String> =
    sentencesBefore(current, progression, quote, before).ifEmpty { earlier.firstOrNull { it.isNotEmpty() }.orEmpty() }

/** The last passage: whole sentences, newest last, about [PASSAGE_CHARS] characters. */
fun lastPassage(before: List<String>): String {
    var size = 0
    val taken = ArrayDeque<String>()
    for (sentence in before.asReversed()) {
        if (taken.isNotEmpty() && size + sentence.length > PASSAGE_CHARS) break
        taken.addFirst(sentence)
        size += sentence.length + 1
    }
    return taken.joinToString(" ").trim()
}

private val NAME_WORD = Regex("""\p{Lu}[\p{L}'’]{2,}""")
private val NAME_STOP = setOf("The", "And", "But", "Chapter", "Mr", "Mrs", "Miss", "Sir", "Lord", "Lady")

/**
 * Capitalised words seen at least twice, not counting a sentence's first word (always capitalised),
 * most frequent first. Stands in for the X-Ray name index, which is not in this build.
 */
fun frequentNames(before: List<String>, max: Int = 3): List<String> {
    val counts = HashMap<String, Int>()
    for (sentence in before) {
        NAME_WORD.findAll(sentence).forEach { match ->
            if (match.range.first == 0 || match.value in NAME_STOP) return@forEach
            counts[match.value] = (counts[match.value] ?: 0) + 1
        }
    }
    return counts.entries.filter { it.value >= 2 }
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(max).map { it.key }
}

/** Minutes to read [wordsLeft] at [wpm] (a default when unmeasured); null when the length is unknown. */
fun minutesLeft(wordsLeft: Int?, wpm: Int?): Int? {
    wordsLeft ?: return null
    val speed = wpm?.takeIf { it > 0 } ?: DEFAULT_WPM
    return ceil(wordsLeft.coerceAtLeast(0) / speed.toDouble()).toInt()
}

/** The card, or null when there is no text before the position to recall. */
fun buildPreviouslyCard(
    chapterTitle: String?,
    before: List<String>,
    percent: Int?,
    wordsLeft: Int?,
    wpm: Int?,
    daysAway: Int,
    summary: String? = null,
): PreviouslyCard? {
    val passage = lastPassage(before)
    if (passage.isBlank() && summary.isNullOrBlank()) return null
    return PreviouslyCard(
        chapterTitle = chapterTitle?.takeIf { it.isNotBlank() },
        passage = passage,
        names = frequentNames(before),
        percent = percent,
        minutesLeft = minutesLeft(wordsLeft, wpm),
        daysAway = daysAway,
        summary = summary?.takeIf { it.isNotBlank() },
    )
}

/**
 * Remembers which returns were already offered, kept across restarts through [load] and [save] (one number per
 * book: the last-read time of the return that was offered).
 */
class PreviouslyOffers(private val load: (String) -> Long?, private val save: (String, Long) -> Unit) {
    /** True the first time a return ([bookKey], the last-read time it followed) is claimed, in any process. */
    fun claim(bookKey: String, lastReadAtMs: Long): Boolean {
        if (load(bookKey) == lastReadAtMs) return false
        save(bookKey, lastReadAtMs)
        return true
    }
}

/**
 * The AI recap for the opening position, or null: the cloud recap must be on and allowed for this user, and its
 * session must have ended at the place the book opened at ([progression], the recap pipeline's own 2% window), so
 * it can only tell what was read before it.
 */
fun previouslyAiSummary(history: List<SessionRecap>, cloudEnabled: Boolean, available: Boolean, progression: Double?): String? =
    previouslySummary(readerRecapBanner(history, cloudEnabled && available, progression, requirePosition = true))

/** The old "Last time" sheet must not open on its own while "Previously..." is on offer or has just been closed. */
fun recapAutoOpenBlocked(audioActive: Boolean, previouslyOffered: Boolean): Boolean = audioActive || previouslyOffered

/**
 * Waits for the Listen to end: back to idle, but never longer than [maxMs] in all and never more than [startMs]
 * for it to begin, so a voice that fails silently cannot leave the button on Stop.
 */
suspend fun awaitPreviewEnd(states: Flow<TtsPreviewState>, startMs: Long = 15_000, maxMs: Long = 180_000) {
    withTimeoutOrNull(maxMs) {
        if (withTimeoutOrNull(startMs) { states.first { it != TtsPreviewState.IDLE } } == null) return@withTimeoutOrNull
        states.first { it == TtsPreviewState.IDLE }
    }
}

/** Words from the position to the end of the story; null when the chapter is not in the count. */
fun remainingWords(chapters: List<ChapterWords>, href: String, chapterProgression: Double): Int? {
    val at = normaliseTocHref(href)
    val index = chapters.indexOfFirst { normaliseTocHref(it.href) == at }
    if (index < 0) return null
    val here = chapters[index]
    val rest = chapters.drop(index + 1).sumOf { (it.words - it.backMatterWords).coerceAtLeast(0) }
    val hereLeft = ((here.words - here.backMatterWords).coerceAtLeast(0) * (1.0 - chapterProgression.coerceIn(0.0, 1.0))).toInt()
    return hereLeft + rest
}

/** The AI recap's text when it is ready; null while it is being written or when there is none. */
fun previouslySummary(banner: ReaderRecapBanner?): String? =
    banner?.takeIf { !it.isWriting }?.summary?.takeIf { it.isNotBlank() }

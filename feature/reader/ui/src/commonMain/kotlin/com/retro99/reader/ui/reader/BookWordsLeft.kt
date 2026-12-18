package com.retro99.reader.ui.reader

import com.github.michaelbull.result.get
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import kotlinx.coroutines.flow.first
import com.retro99.books.domain.countWords
import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubTextReader
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * One chapter file of the open book and its words, as [countWords] counts them. [backMatterWords]:
 * those from the book's last Project Gutenberg licence line ([GUTENBERG_END]) on, which "finished"
 * and the shown percent do not count: all of a chapter after it, the rest of the chapter holding it
 * (Gutenberg's own EPUBs keep the licence inside the story's last file). Only the last: a
 * collection of Gutenberg texts has one licence per story.
 */
data class ChapterWords(val href: String, val words: Int, val backMatterWords: Int = 0) {
    val backMatter: Boolean get() = backMatterWords > 0
}

/**
 * The licence's first line, today's form or the older "THIS", any case: at a line's start after
 * optional spaces, so the phrase in running text is story.
 */
internal val GUTENBERG_END = Regex("""^[ \t]*\*\*\*\s*END OF TH(E|IS) PROJECT GUTENBERG""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

/** The length "finished" reads: every chapter's words, and those of the back matter apart. */
internal fun List<ChapterWords>.toBookLength(): BookLength =
    BookLength(words = sumOf { it.words.toLong() }, backMatterWords = sumOf { it.backMatterWords.toLong() })

/**
 * [countBookWords], handed to [onCounted] (Contents' time left) at once, then kept for this copy
 * ([BookLengthsRepository]) once [pageList] has answered, so a fixed-layout book never keeps a
 * words row (cancelled before that: nothing is written). A fixed-layout book stores its pages
 * only: one Readium position per reading-order file, saved as (position - 1) / count, so
 * [com.retro99.books.domain.BookFinish]'s pages rule holds on the last page. A reflowable book
 * stores its words when the count is honest. Without readable text, it stores just the current
 * reader's position count if available, replacing any older words or pages.
 */
internal suspend fun countAndSaveBookLength(
    filePath: String,
    reader: EpubTextReader,
    bookUuid: String,
    lengths: BookLengthsRepository,
    pageList: Deferred<EpubPageList?>? = null,
    positionCount: suspend () -> Int? = { null },
    onCounted: (List<ChapterWords>?) -> Unit = {},
): List<ChapterWords>? {
    val chapters = countBookWords(filePath, reader)
    onCounted(chapters)
    val pages = pageList?.await()
    val length = when {
        pages?.fixedLayout == true -> pages.readingOrder.size.takeIf { it > 0 }?.let { BookLength(pages = it) }
        chapters != null -> chapters.toBookLength()
        pages?.pages.isNullOrEmpty() -> positionCount()?.takeIf { it > 0 }?.let { BookLength(positions = it) }
        else -> null
    }
    if (length == null) lengths.delete(bookUuid) else lengths.save(bookUuid, length)
    return chapters
}

/** Keeps the reader's position count (its page count) for the book page, beside the words already counted. */
internal suspend fun saveBookPositions(lengths: BookLengthsRepository, bookUuid: String, positions: Int) {
    val old = lengths.observeAll().first()[bookUuid]
    if (positions > 0 && old?.positions != positions) lengths.savePositions(bookUuid, positions)
}

/**
 * Every chapter's words in reading order, read one chapter at a time so only the counts are kept.
 * Null when there is no honest total: no readable text (a PDF, a comic), an encrypted book, or a
 * chapter that was skipped (too large, missing), which would make the total too small.
 */
internal suspend fun countBookWords(filePath: String, reader: EpubTextReader): List<ChapterWords>? =
    withContext(Dispatchers.Default) {
        val context = currentCoroutineContext()
        val counted = mutableListOf<ChapterWords>()
        var skipped = false
        var lastLicence = -1
        // Words from the last licence line to its chapter's end.
        var licenceWords = 0
        reader.forEachChapterText(filePath) { href, text ->
            context.ensureActive()
            if (text == null) skipped = true
            else {
                GUTENBERG_END.findAll(text).lastOrNull()?.let { line ->
                    lastLicence = counted.size
                    licenceWords = countWords(text.substring(line.range.first)) { context.ensureActive() }
                }
                counted += ChapterWords(normaliseTocHref(href), countWords(text) { context.ensureActive() })
            }
        }.get() ?: return@withContext null
        counted.takeIf { !skipped && counted.any { it.words > 0 } }
            ?.mapIndexed { index, chapter ->
                when {
                    index == lastLicence -> chapter.copy(backMatterWords = licenceWords)
                    lastLicence in 0..<index -> chapter.copy(backMatterWords = chapter.words)
                    else -> chapter
                }
            }
    }

/**
 * Minutes left in the book: the words left in this chapter (the chapter line's own count) plus
 * every later chapter's, at the chapter line's speed, rounded down as the chapter line is. Back
 * matter (the Gutenberg licence) is not counted, as "finished" does not count it: so it is the
 * chapter's minutes or more, except in the file holding the licence. Null until the book is
 * counted, without a chapter line, or when [href] is not one of the counted chapters.
 */
internal fun bookMinutesLeft(chapters: List<ChapterWords>?, href: String?, time: ChapterReadingTimeInfo?): Int? {
    if (chapters == null || href == null || time == null || time.wordsPerMinute <= 0) return null
    val hrefKey = normaliseTocHref(href)
    val index = chapters.indexOfFirst { it.href == hrefKey }.takeIf { it >= 0 } ?: return null
    val later = chapters.drop(index + 1).sumOf { (it.words - it.backMatterWords).toLong() }
    val here = (time.remainingWords - chapters[index].backMatterWords).coerceAtLeast(0)
    return ((here + later) / time.wordsPerMinute).toInt()
}

package com.retro99.reader.ui.reader

import com.retro99.base.TimeLeft
import com.retro99.base.timeLeftOf
import androidx.compose.runtime.Composable
import com.retro99.base.progressPercentOf
import com.retro99.books.domain.BookLength
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_book_time_left_hours
import resources.translations.reader_book_time_left_less_than_minute
import resources.translations.reader_book_time_left_minutes
import resources.translations.reader_contents_book_percent
import resources.translations.reader_contents_chapter_page_of
import resources.translations.reader_progress_chapter_percent
import resources.translations.reader_time_remaining_less_than_minute
import resources.translations.reader_time_remaining_minutes
import resources.translations.reader_time_remaining_hours

/**
 * The reader's progress, worked out once: the footer and Contents both show these numbers,
 * through the labels below, so they never disagree and each says what it counts.
 *
 * Time left in the book is reading time like the chapter's: the book's words are counted once
 * when it opens ([countBookWords]) and read at the chapter line's speed ([bookMinutesLeft]).
 */
internal data class ReaderProgress(
    /** The page within the chapter and the chapter's pages, as laid out on this screen. */
    val chapterPage: Int? = null,
    val chapterPages: Int? = null,
    val chapterPercent: Int? = null,
    /** 0 when under a minute is left. */
    val chapterMinutesLeft: Int? = null,
    val bookPercent: Int? = null,
    /** Never less than [chapterMinutesLeft]; null until the book's words are counted. */
    val bookMinutesLeft: Int? = null,
)

internal fun readerProgress(
    position: PositionUiModel?,
    chapterInfo: ChapterInfo?,
    time: ChapterReadingTimeInfo?,
    length: BookLength? = null,
    /** Progress through a Contents chapter that runs over several files ([contentsChapterProgress]); null: the file's own. */
    contentsChapter: Double? = null,
) = ReaderProgress(
    chapterPage = chapterInfo?.currentPage,
    chapterPages = chapterInfo?.totalPages,
    // A PDF is one resource: its chapter is the book, so it has no chapter percent (its progression is the scroll within a page).
    chapterPercent = position?.takeIf { it.href != PdfPosition.HREF }?.let { contentsChapter ?: it.progression }?.let { progressPercentOf(it) },
    chapterMinutesLeft = time?.remainingMinutes?.coerceAtLeast(0),
    bookPercent = position?.totalProgression?.let { bookPercent(it, length) },
)

internal val ReaderViewState.progress get() = readerProgress(
    currentPosition, chapterInfo, chapterReadingTimeInfo, bookLength, contentsChapterSpanProgress(),
).copy(bookMinutesLeft = bookMinutesLeft(bookWords, currentPosition?.href, chapterReadingTimeInfo))

/** Progress through the Contents chapter when it runs over several files: a picture in its own file (QA-BUG-NEW-user-email-4). */
internal fun ReaderViewState.contentsChapterSpanProgress(): Double? {
    val position = currentPosition ?: return null
    val files = contentsChapterFiles(tableOfContents, position.href, position.progression, bookSearchReadingOrder, tocAnchorStarts)
    return contentsChapterProgress(position.totalProgression, files, bookSearchReadingOrder, chapterStartProgressions)
}

/** "Page 5 of 12 in chapter". */
@Composable
internal fun ReaderProgress.chapterPageLabel(): String? =
    if (chapterPage != null && chapterPages != null) stringResource(StringRes.reader_contents_chapter_page_of, chapterPage, chapterPages) else null

/** "12 min left in chapter"; "1 h 5 min left in chapter"; "<1 min left in chapter" under a minute. */
@Composable
internal fun ReaderProgress.chapterTimeLabel(): String? = when (val time = chapterMinutesLeft?.let(::timeLeftOf)) {
    null -> null
    TimeLeft.UnderMinute -> stringResource(StringRes.reader_time_remaining_less_than_minute)
    is TimeLeft.Minutes -> stringResource(StringRes.reader_time_remaining_minutes, time.minutes)
    is TimeLeft.Hours -> stringResource(StringRes.reader_time_remaining_hours, time.hours, time.minutes)
}

/** "1 h 5 min left in book"; "<1 min left in book" under a minute. */
@Composable
internal fun ReaderProgress.bookTimeLabel(): String? = when (val time = bookMinutesLeft?.let(::timeLeftOf)) {
    null -> null
    TimeLeft.UnderMinute -> stringResource(StringRes.reader_book_time_left_less_than_minute)
    is TimeLeft.Minutes -> stringResource(StringRes.reader_book_time_left_minutes, time.minutes)
    is TimeLeft.Hours -> stringResource(StringRes.reader_book_time_left_hours, time.hours, time.minutes)
}

/** "40% of chapter". */
@Composable
internal fun ReaderProgress.chapterPercentLabel(): String? =
    chapterPercent?.let { stringResource(StringRes.reader_progress_chapter_percent, it) }

/** "34% of book". */
@Composable
internal fun ReaderProgress.bookPercentLabel(): String? =
    bookPercent?.let { stringResource(StringRes.reader_contents_book_percent, it) }

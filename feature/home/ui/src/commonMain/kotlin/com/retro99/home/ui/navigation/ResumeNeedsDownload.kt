package com.retro99.home.ui.navigation

import com.retro99.analytics.api.ContinueReadingEntryPoint
import com.retro99.books.domain.model.BookType

/**
 * A server book opens only a downloaded file ("Ebook not cached"), so Resume on one whose file is
 * gone opens its details, where Download is. Parrot library books fetch their file on open and
 * audiobooks stream. Only Resume from Continue Reading asks (a non-null [entryPoint]); the lookups
 * are not called for anything else.
 */
internal suspend fun resumeNeedsDownloadFirst(
    entryPoint: String?,
    bookType: BookType,
    isServerBook: suspend () -> Boolean,
    isCached: suspend () -> Boolean,
): Boolean = entryPoint != null && bookType != BookType.AUDIOBOOK && isServerBook() && !isCached()

internal fun seriesResumeType(formats: Set<BookType>, savedFormat: BookType?): BookType? =
    savedFormat?.takeIf { it in formats } ?: formats.singleOrNull()

internal fun seriesContinueIntent(
    serverId: String,
    bookUuid: String,
    title: String,
    formats: Set<BookType>,
    savedFormat: BookType?,
): HomeNavigationIntent {
    val bookType = seriesResumeType(formats, savedFormat)
        ?: return HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(serverId, bookUuid))
    return HomeNavigationIntent.RequestOpenReader(
        serverId = serverId,
        bookUuid = bookUuid,
        bookType = bookType,
        bookTitle = title,
        continueReadingEntryPoint = ContinueReadingEntryPoint.SeriesDetail.value,
    )
}

package com.retro99.books.ui.list

import com.retro99.analytics.api.BookAnalyticsEvent
import com.retro99.base.result.AppError
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig

/** A release build renames its classes, so the type is a word chosen here (AppError.reasonCode), never a class name. */
internal fun bookImportFailedEvent(error: AppError): BookAnalyticsEvent.BookImportFailed =
    BookAnalyticsEvent.BookImportFailed(errorType = error.reasonCode())

internal fun BookSortConfig.toAnalyticsValue(): String =
    "${option.name.lowercase()}_${direction.name.lowercase()}"

internal fun BookListViewMode.toAnalyticsValue(): String = name.lowercase()

internal fun BookQuickFilter.toAnalyticsValue(): String = name.lowercase()

/** Where the source filter points; "all" when it is cleared. */
internal fun BookHome?.toAnalyticsValue(): String = when (this) {
    null -> "all"
    BookHome.ThisDevice -> "this_device"
    BookHome.ParrotCloud -> "parrot_cloud"
    BookHome.Storyteller -> "storyteller"
    BookHome.Audiobookshelf -> "audiobookshelf"
    BookHome.Dropbox -> "dropbox"
}

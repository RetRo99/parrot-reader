package com.retro99.books.ui.list

import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.BookListViewMode

/** Navigation within Library; display and filter preferences remain separate. */
enum class LibraryView { Shelves, Series, Authors, All; companion object }

/** An opened Library group, separate from the reader's saved filters. */
sealed interface LibraryGroup {
    data class Author(val name: String) : LibraryGroup
    data class Series(val uuid: String, val name: String) : LibraryGroup
    data class ReadingState(val state: BookReadingState) : LibraryGroup
}

internal fun librarySeries(books: List<BookUiModel>): Map<LibraryGroup.Series, List<BookUiModel>> =
    books.flatMap { book -> book.series.distinctBy { it.uuid }.map { it to book } }
        .groupBy { it.first.uuid }
        .map { (uuid, members) ->
            LibraryGroup.Series(uuid, members.first().first.name) to members.map { it.second }.inSeriesOrder(uuid)
        }.sortedWith(compareBy({ it.first.name.lowercase() }, { it.first.uuid })).toMap()

internal fun List<BookUiModel>.inSeriesOrder(uuid: String): List<BookUiModel> =
    sortedWith(compareBy<BookUiModel, Double?>(nullsLast()) { book ->
        book.series.firstOrNull { it.uuid == uuid }?.position
    }.thenBy { it.title.lowercase() })

internal fun libraryAuthors(books: List<BookUiModel>): Map<String, List<BookUiModel>> =
    books.flatMap { book -> book.authors.map(String::trim).filter(String::isNotEmpty).distinct().map { it to book } }
        .groupBy({ it.first }, { it.second })
        .toList().sortedWith(compareBy({ it.first.lowercase() }, { it.first })).toMap()

internal fun BooksListViewState.libraryDisplayMode(view: LibraryView, compact: Boolean): BookListViewMode = when {
    !compact -> shownViewMode(compact = false)
    compactLibrary && view == LibraryView.Series && libraryGroup is LibraryGroup.Series -> BookListViewMode.LIST
    !compactLibrary && view == LibraryView.Authors && !isSelecting -> BookListViewMode.LIST
    view == LibraryView.Shelves && (onAllBooks || compactLibrary && selectedShelf == null && selectedSmartShelf == null) && libraryGroup == null && !isSelecting -> BookListViewMode.SHELVES
    viewMode == BookListViewMode.SHELVES && compactLibrary -> BookListViewMode.GRID
    view != LibraryView.Shelves && viewMode == BookListViewMode.SHELVES -> BookListViewMode.GRID
    else -> shownViewMode(compact = true)
}

/** The Library view a stored view mode restores: Shelves and Authors are stored; Series is its own page and is not. */
internal fun LibraryView.Companion.restored(viewMode: BookListViewMode?): LibraryView = when (viewMode) {
    BookListViewMode.SHELVES -> LibraryView.Shelves
    BookListViewMode.AUTHORS -> LibraryView.Authors
    else -> LibraryView.All
}

/** The mode to store when [view] is chosen, or null when the stored mode already says it. Shelves and Authors are stored views. */
internal fun storedModeFor(view: LibraryView, current: BookListViewMode?): BookListViewMode? = when {
    view == LibraryView.Shelves -> BookListViewMode.SHELVES.takeIf { current != it }
    view == LibraryView.Authors -> BookListViewMode.AUTHORS.takeIf { current != it }
    view != LibraryView.Series && (current == BookListViewMode.SHELVES || current == BookListViewMode.AUTHORS) -> BookListViewMode.GRID
    else -> null
}

/** Which filters a Library view applies (QA-BUG-0774). */
internal data class FilterScope(val state: Boolean, val shelf: Boolean)

/** The reading state carries across every view; a shelf belongs to Shelves alone, at Compact (wide windows have one list and its filter column). */
internal fun LibraryView.filterScope(compact: Boolean): FilterScope =
    FilterScope(state = true, shelf = !compact || this == LibraryView.Shelves)

/** What the List/Grid control marks: the layout on screen. Authors is a list and Shelves are rows of covers (QA-BUG-2259). */
internal fun BookListViewMode.forSwitch(): BookListViewMode = when (this) {
    BookListViewMode.AUTHORS -> BookListViewMode.LIST
    BookListViewMode.SHELVES -> BookListViewMode.GRID
    else -> this
}

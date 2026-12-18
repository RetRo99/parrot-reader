package com.retro99.books.ui.list

import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookHome
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.compose.PageAddress
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookUiModel
import io.github.vinceglb.filekit.PlatformFile

sealed interface BooksListIntent : BaseIntent {
    data object OnLinkSuggestionsVisible : BooksListIntent
    data object OnScreenVisible : BooksListIntent
    data object OnSearchResultsVisible : BooksListIntent
    data object OnBackupFeatureVisible : BooksListIntent
    data object OnRefresh : BooksListIntent
    data object OnSearchActivated : BooksListIntent
    data object OnSearchKeyboardDismissed : BooksListIntent
    data object OnSearchClosed : BooksListIntent
    data class OnLibrarySearchScopeChanged(val wholeLibrary: Boolean) : BooksListIntent
    data class OnSearchQueryChanged(val query: String) : BooksListIntent
    data class OnSearchSubmitted(val query: String) : BooksListIntent
    data class OnRecentSearchSelected(val query: String, val run: Boolean) : BooksListIntent
    data object OnRecentSearchesCleared : BooksListIntent
    data class OnBookClicked(val book: BookUiModel, val revealedBookId: String? = null) : BooksListIntent {
        val serverId get() = if (revealedBookId == null) book.serverId else LOCAL_SERVER_ID
        val bookUuid get() = revealedBookId ?: book.uuid
        val link get() = PageAddress.book(serverId, bookUuid)
    }
    data class OnFavoriteClicked(val bookUuid: String) : BooksListIntent
    /** Several picked files, imported one after another (QA-BUG-0192). */
    data class OnDeviceFilesPicked(val files: List<PlatformFile>, val openAfterImport: Boolean) : BooksListIntent
    data class OnImportBook(val file: PlatformFile, val openAfterImport: Boolean = false) : BooksListIntent
    /** Audio files picked with the others: they become one audiobook (an M4B is a book on its own). */
    data class OnFirstBookFilesPicked(val files: List<PlatformFile>) : BooksListIntent
    data object OnFirstBookImportConfirmed : BooksListIntent
    data object OnFirstBookImportDismissed : BooksListIntent
    data object OnFirstBookAddedDismissed : BooksListIntent
    data class OnAudiobookFolderPicked(val folder: PlatformFile) : BooksListIntent
    data object OnAudiobookFolderConfirmed : BooksListIntent
    data object OnAudiobookFolderDismissed : BooksListIntent
    data object OnImportedBookOpened : BooksListIntent
    /** Pasted or clipboard text: becomes a book on the Read later shelf and opens in the reader. */
    data class OnReadText(val text: String) : BooksListIntent
    data object OnCloudBackupClicked : BooksListIntent
    data object OnCloudBackupNoteDismissed : BooksListIntent
    data class OnCloudBackupBookToggled(val bookId: String, val selected: Boolean) : BooksListIntent
    data object OnCloudBackupSelectAll : BooksListIntent
    data object OnCloudBackupSelectNone : BooksListIntent
    data class OnCloudBackupAttestationChanged(val attested: Boolean) : BooksListIntent
    data object OnCloudBackupConfirmed : BooksListIntent
    data object OnCloudBackupDismissed : BooksListIntent
    data object OnCloudBackupSnackbarDismissed : BooksListIntent
    data object OnImportRefusalSnackbarDismissed : BooksListIntent
    data object OnImportSummaryDismissed : BooksListIntent
    data class OnImportBackupAttestationChanged(val attested: Boolean) : BooksListIntent
    data object OnImportBackupConfirmed : BooksListIntent
    data object OnImportBackupDismissed : BooksListIntent

    data class OnQuickFilterToggled(val filter: BookQuickFilter) : BooksListIntent
    data class OnHomeFilterChanged(val home: BookHome?) : BooksListIntent
    data class OnShelfFilterSelected(val shelfId: String?) : BooksListIntent
    /** The phone's state chip; null is All books. */
    data class OnStateFilterSelected(val state: BookReadingState?) : BooksListIntent
    /** The window crossed the Compact line. */
    data class OnCompactChanged(val compact: Boolean) : BooksListIntent
    data class OnTagFilterSelected(val tag: String?) : BooksListIntent
    /** [open] is set only by the Sort & filter sheet's New shelf; bulk Add to shelf leaves the list as it is. */
    data class OnCreateShelf(val name: String, val open: Boolean = false) : BooksListIntent
    data class OnRenameShelf(val shelfId: String, val name: String) : BooksListIntent
    data class OnDeleteShelf(val shelfId: String) : BooksListIntent
    /** Creates a smart shelf when [shelfId] is null, else saves its changes. */
    data class OnSaveSmartShelf(
        val shelfId: String?,
        val name: String,
        val matchAll: Boolean,
        val rules: List<com.retro99.books.domain.SmartRule>,
    ) : BooksListIntent
    data class OnDeleteSmartShelf(val shelfId: String) : BooksListIntent
    /** Opens the smart shelf editor: a new shelf when [shelfId] is null. */
    data class OnSmartEditorOpened(val shelfId: String?) : BooksListIntent
    data object OnSmartEditorClosed : BooksListIntent
    data class OnReorderShelves(val shelfIds: List<String>) : BooksListIntent
    data class OnReorderShelfBooks(val shelfId: String, val bookUuids: List<String>) : BooksListIntent
    /** Long-press (TalkBack: "Select") starts selection with this book. */
    data class OnSelectionStarted(val bookUuid: String) : BooksListIntent
    data class OnSelectionToggled(val bookUuid: String) : BooksListIntent
    /** The shelf header's Select: selection mode with nothing picked. */
    data object OnSelectionModeEntered : BooksListIntent
    /** Select all, or Deselect all when every shown book is picked. */
    data object OnSelectAll : BooksListIntent
    data object OnSelectionCleared : BooksListIntent
    /** The web table's ticks: these books become the selection (none ends it). */
    data class OnSelectionChanged(val bookUuids: Set<String>) : BooksListIntent
    data class OnBulkAddToShelves(
        val bookUuids: Set<String>,
        val shelfIds: Set<String>,
        val fromLibraryPicker: Boolean = false,
    ) : BooksListIntent
    data class OnBulkSetTags(val bookUuids: Set<String>, val add: Set<String>, val remove: Set<String>) : BooksListIntent
    /** A confirmed removal from the named shelf. */
    data class OnBulkRemoveFromShelf(val shelfId: String, val bookUuids: Set<String>) : BooksListIntent
    data class OnBulkMarkFinished(val bookUuids: Set<String>, val finished: Boolean) : BooksListIntent
    /** "Set series…": the books go into series [name], saved as Edit details saves. */
    data class OnBulkSetSeries(val bookUuids: Set<String>, val name: String) : BooksListIntent
    /** A confirmed bulk Delete of [books]; it runs in the view model and ends with its notice. */
    data class OnBulkDelete(val books: List<BookUiModel.LibraryBook>) : BooksListIntent
    /** The picked audiobooks go first ([playNext]) or last in the Up next queue. */
    data class OnBulkQueue(val bookUuids: Set<String>, val playNext: Boolean) : BooksListIntent
    data object OnBulkUndo : BooksListIntent
    data object OnBulkNoticeDismissed : BooksListIntent
    data object OnClearAllFilters : BooksListIntent
    data object OnClearQuickFilters : BooksListIntent

    data class OnSortChanged(val sortConfig: BookSortConfig) : BooksListIntent

    data class OnViewModeChanged(val viewMode: BookListViewMode) : BooksListIntent

    /** The Library view the screen shows, so filters apply by view (a shelf only in Shelves). */
    data class OnLibraryViewShown(val view: LibraryView, val compactLibrary: Boolean = false) : BooksListIntent
    data class OnLibraryGroupOpened(val group: LibraryGroup?) : BooksListIntent
    data class OnLibraryOptionsApplied(
        val filter: BookFilterState,
        val state: BookReadingState?,
        val sort: BookSortConfig,
        val layout: BookListViewMode?,
    ) : BooksListIntent
}

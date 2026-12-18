package com.retro99.books.ui.list

import co.touchlab.kermit.Logger
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.text.containsSearch
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.model.BookKind
import com.retro99.base.result.AppError
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.CloudBackupBook
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SortDirection
import com.retro99.books.ui.model.availableHomes
import com.retro99.books.ui.model.cloudBackupBooks
import com.retro99.books.ui.model.filterByHome
import com.retro99.books.ui.model.isOnThisDevice
import com.retro99.books.ui.model.matchesSmartShelf
import com.retro99.books.ui.model.opensWholeLibrary
import com.retro99.books.ui.model.showHomeBadge
import com.retro99.books.ui.model.withShelf
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import org.jetbrains.compose.resources.StringResource
import resources.translations.cloud_backup_reason_generic

/** What the last bulk action did, for the undo bar. */
sealed interface BulkNotice {
    data class AddedToShelves(val books: Int, val shelfNames: List<String>) : BulkNotice
    data class TagsSaved(val books: Int) : BulkNotice
    data class RemovedFromShelf(val books: Int, val shelfName: String) : BulkNotice
    data class Marked(val books: Int, val finished: Boolean) : BulkNotice
    /** After Play next / Add to queue: [books] audiobooks queued, none when the picks held no audiobook. */
    data class Queued(val books: Int, val playNext: Boolean, val notOnDevice: Int = 0) : BulkNotice
    /** After a bulk Delete; nothing to undo. [failedTitles] are the books that could not go. */
    data class Deleted(val books: Int, val failedTitles: List<String>) : BulkNotice
    /** After Set series…; nothing to undo. [failed] books could not be changed. */
    data class SeriesSet(val books: Int, val seriesName: String, val failed: Int, val notAllowed: Int = 0, val deviceEdits: Int = 0) : BulkNotice
}

data class BooksListViewState(
    val books: List<BookUiModel> = emptyList(),
    val searchQuery: String = "",
    val revealedBookId: String? = null,
    val isSearchActive: Boolean = false,
    val recentSearches: List<String> = emptyList(),
    val favoriteBookUuids: Set<String> = emptySet(),
    val bookProgressInfo: Map<String, BookProgressInfoUiModel> = emptyMap(),
    val filterState: BookFilterState = BookFilterState(),
    val sortConfig: BookSortConfig = BookSortConfig(),
    /** Null until the reader picks a view; [shownViewMode] says what shows. */
    val viewMode: BookListViewMode? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isImporting: Boolean = false,
    /** The books a picked folder would add, waiting for the reader's yes. */
    val audiobookDrafts: List<com.retro99.books.domain.AudiobookDraft>? = null,
    /** The folder was too big to read whole: the sheet says some files were left out. */
    val audiobookDraftsLeftOut: Boolean = false,
    /** How far the audiobook being copied in is; null for any other import. */
    val audiobookProgress: com.retro99.books.domain.AudiobookImportProgress? = null,
    val importedBookToOpen: ImportedBookToOpen? = null,
    val firstBookFiles: List<PlatformFile> = emptyList(),
    val firstBookAudioDrafts: List<AudiobookDraft>? = null,
    val firstBookAdded: ImportedBookToOpen? = null,
    val firstBookSkipped: Int = 0,
    val supportsCloudBackup: Boolean = false,
    /** Off: Parrot Cloud only syncs progress, so its books are shown (and filtered) as on this device. */
    val bookStorageEnabled: Boolean = false,
    /** Signed in to Parrot Cloud with this profile linked: shelves and tags sync. */
    val parrotActive: Boolean = false,
    val showCloudBackupSelection: Boolean = false,
    val selectedCloudBackupBookIds: Set<String> = emptySet(),
    val cloudBackupRightsAttested: Boolean = false,
    val isAddingBooksToCloud: Boolean = false,
    /** The last "Add" in the Parrot Cloud sheet could not queue every selected book. */
    val cloudBackupFailed: Boolean = false,
    /** Why it failed, shown after "Upload failed: ". */
    val cloudBackupFailureReason: StringResource = StringRes.cloud_backup_reason_generic,
    val cloudStorageAvailableBytes: Long? = null,
    val isLoadingCloudStorage: Boolean = false,
    val cloudStorageUnavailable: Boolean = false,
    val uploadingBookIds: Set<String> = emptySet(),
    val activeCloudUploads: Map<String, List<BookFileTransfer>> = emptyMap(),
    val cloudBackupSnackbarBookCount: Int? = null,
    val importRefusal: StringResource? = null,
    /** What a multi-pick came to, shown once when its last file is done. */
    val importSummary: ImportBatchSummary? = null,
    val pendingAutoBackupBookUuid: String? = null,
    val pendingAutoBackupMediaType: String? = null,
    val importBackupRightsAttested: Boolean = false,
    val isStartingImportBackup: Boolean = false,
    /** The "add your local books to Parrot Cloud" note is hidden forever once dismissed. */
    val cloudBackupNoteDismissed: Boolean = false,
    val error: AppError? = null,
    /** Pairs of books that may be the same across servers, waiting for review. */
    val linkSuggestionCount: Int = 0,
    /** Entry id to label, only for server types with more than one entry. */
    val entryLabels: Map<String, String> = emptyMap(),
    /** The reader's shelves, in their order. */
    val shelves: List<UserShelf> = emptyList(),
    /** Rule-based shelves, after the normal ones; never in shelf pickers. */
    val smartShelves: List<SmartShelf> = emptyList(),
    /** The open smart shelf editor, or null. */
    val smartEditor: SmartEditorTarget? = null,
    /** Book uuid to the reader's own tags. */
    val bookTags: Map<String, List<String>> = emptyMap(),
    /** Hand marks by book uuid, for the smart shelves' reading state. */
    val finishMarks: Map<String, com.retro99.books.domain.BookFinishMark> = emptyMap(),
    /** Selection mode (long-press, or the web table's ticks): one selection for every view. */
    val isSelecting: Boolean = false,
    val selectedBookUuids: Set<String> = emptySet(),
    val bulkNotice: BulkNotice? = null,
    /** A confirmed bulk Delete is still going. */
    val bulkDeleting: Boolean = false,
    /** The phone Library's state chip, beside the shelf selection; never stored, so the app opens on All books. */
    val stateFilter: BookReadingState? = null,
    /** The window is Compact: only then do [stateFilter] and the phone's filter rules count. */
    val isCompact: Boolean = false,
    /** The Library view on screen, told by the screen; null until it has: then a shelf counts as it always did. */
    val libraryView: LibraryView? = null,
    val compactLibrary: Boolean = false,
    val libraryGroup: LibraryGroup? = null,
    val searchWholeLibrary: Boolean = false,
) {
    /** A shelf counts only in the Shelves view at Compact; it is kept for when that view comes back. */
    val shelfInScope: Boolean
        get() = libraryView?.filterScope(isCompact)?.shelf ?: true

    /** Every tag the reader has used, once each (case ignored), A to Z; the Filters sheet's tag chips. */
    val allTags: List<String>
        get() = bookTags.values.flatten().distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    /** Loaded without error, no books at all and nothing narrowing the list: the first screen, a welcome without filter controls. */
    val isLibraryEmpty: Boolean
        get() = !isLoading && error == null && books.isEmpty() && !effectiveFilterState.hasActiveFilters && searchQuery.isBlank() && filterState.shelfId == null

    /** The filters in force: at Compact a stored In progress is off (the Reading chip does that job) but stays stored for wide layouts. */
    val effectiveFilterState: BookFilterState
        get() = if (isCompact) filterState.copy(activeQuickFilters = filterState.activeQuickFilters - BookQuickFilter.IN_PROGRESS) else filterState

    /** Books in each state that has any, in chip order. The whole library: a filter leaves the chips alone. */
    val stateCounts: Map<BookReadingState, Int>
        get() {
            val counts = books.groupingBy(::readingState).eachCount()
            return STATE_CHIP_ORDER.mapNotNull { state -> counts[state]?.let { state to it } }.toMap()
        }

    /** The phone's chip row shows only with a real choice: two states with books, or a shelf of the reader's own. */
    val showChipRow: Boolean
        get() = stateCounts.size >= 2 || (hasAnyShelf && shelfInScope) || openStateFilter != null

    /** The state chip in force, at every width. Null once its last book left the state: All books. */
    val openStateFilter: BookReadingState?
        get() = stateFilter?.takeIf { state -> books.any { readingState(it) == state } }

    /** No shelf and no state chip: the only place the Shelves view exists. */
    val onAllBooks: Boolean
        get() = selectedShelf == null && selectedSmartShelf == null && openStateFilter == null

    /** What the Library draws: an unpicked view by width, and Shelves only at Compact on All books. */
    fun shownViewMode(compact: Boolean): BookListViewMode = when {
        viewMode == null -> if (compact) BookListViewMode.GRID else BookListViewMode.LIST
        viewMode == BookListViewMode.AUTHORS -> BookListViewMode.GRID
        viewMode != BookListViewMode.SHELVES -> viewMode
        compact && onAllBooks && !isSelecting -> viewMode
        else -> BookListViewMode.GRID
    }

    /** Any shelf, normal or smart: only then is "All books" a choice worth showing. */
    val hasAnyShelf: Boolean
        get() = shelves.isNotEmpty() || smartShelves.isNotEmpty()

    /** The picked shelf, or null for "All books" (also when the saved shelf is gone). */
    val selectedShelf: UserShelf?
        get() = filterState.shelfId?.takeIf { shelfInScope }?.let { id -> shelves.find { it.id == id } }

    /** The picked smart shelf, or null. */
    val selectedSmartShelf: SmartShelf?
        get() = filterState.shelfId?.takeIf { shelfInScope }?.let { id -> smartShelves.find { it.id == id } }

    /** Every library book on [shelf], before search and quick filters (the editor's live count). */
    /** [BookFinish.state] of [book] as every library view shows it; opened: a saved position or a last-opened time. */
    fun readingState(book: BookUiModel): BookReadingState {
        val progress = bookProgressInfo[book.uuid]
        val progression = progress?.displayProgression
        return BookFinish.state(progression, finishMarks[book.uuid], opened = progression != null || book.lastOpened != null,
            positionAtMillis = progress?.positionAtMillis, length = progress?.length)
    }

    fun isFinished(book: BookUiModel): Boolean = readingState(book) == BookReadingState.Finished

    /** The table's progress order: the shown percent, a finished book with 100%. */
    fun progressSortKey(book: BookUiModel): Double =
        if (isFinished(book)) 1.0 else bookProgressInfo[book.uuid]?.shownProgression ?: 0.0

    fun smartShelfBooks(shelf: SmartShelf, nowMs: Long = kotlin.time.Clock.System.now().toEpochMilliseconds()): List<BookUiModel> =
        books.filter { book ->
            val progress = bookProgressInfo[book.uuid]
            val progression = progress?.displayProgression
            book.matchesSmartShelf(shelf, bookTags[book.uuid].orEmpty(), progression, nowMs, finishMarks[book.uuid], opened = progression != null || book.lastOpened != null, positionAtMillis = progress?.positionAtMillis, length = progress?.length)
        }

    /** The "books may be the same" row shows only while something is waiting. */
    val showLinkSuggestionsBanner: Boolean
        get() = linkSuggestionCount > 0

    /** Exact books the Parrot Cloud selection sheet can enqueue. */
    val cloudBackupBooks: List<CloudBackupBook>
        get() = books.cloudBackupBooks(uploadingBookIds)

    /** Books that live only on this phone: what the Parrot Cloud note offers to add. */
    val localOnlyBookCount: Int
        get() = cloudBackupBooks.size

    val selectedCloudBackupBooks: List<CloudBackupBook>
        get() = cloudBackupBooks.filter { book -> book.id in selectedCloudBackupBookIds }

    val selectedCloudBackupBytes: Long
        get() = selectedCloudBackupBooks.sumOf(CloudBackupBook::sizeBytes)

    val cloudBackupOverQuota: Boolean
        get() = cloudStorageAvailableBytes?.let { selectedCloudBackupBytes > it } == true

    /** The Parrot Cloud note is useful only when signed in and something is still local-only. */
    val showCloudBackupNote: Boolean
        get() = supportsCloudBackup && !cloudBackupNoteDismissed && localOnlyBookCount > 0

    val showImportBackupAttestation: Boolean
        get() = pendingAutoBackupBookUuid != null

    val filteredBooks: List<BookUiModel>
        get() {
            val matching = filteredBeforeShelf.applyStateFilter()
            return if (compactLibrary && isSearchActive && searchWholeLibrary) matching
            else matching.applyShelf().applyLibraryGroup()
        }

    private fun List<BookUiModel>.applyLibraryGroup(): List<BookUiModel> {
        if (!compactLibrary) return this
        return when (val group = libraryGroup) {
            is LibraryGroup.Author -> filter { book -> book.authors.any { it.trim() == group.name } }
            is LibraryGroup.Series -> filter { book -> book.series.any { it.uuid == group.uuid } }.inSeriesOrder(group.uuid)
            is LibraryGroup.ReadingState -> filter { readingState(it) == group.state }
            null -> when {
                isSearchActive -> this
                libraryView == LibraryView.Series -> filter { it.series.isNotEmpty() }
                libraryView == LibraryView.Authors -> filter { book -> book.authors.any(String::isNotBlank) }
                else -> this
            }
        }
    }

    internal fun libraryRowFor(id: String): BookUiModel? = books.firstOrNull { it.includesLibraryCopy(id) }

    fun openBook(book: BookUiModel) = BooksListIntent.OnBookClicked(book, revealedBookId?.takeIf(book::includesLibraryCopy))

    internal fun allBooksVisit(id: String) = copy(
        revealedBookId = id, filterState = BookFilterState(), stateFilter = null, isSearchActive = false, searchQuery = "",
        libraryGroup = null, searchWholeLibrary = false,
        firstBookAdded = null, isSelecting = false, selectedBookUuids = emptySet(),
        viewMode = viewMode?.forSwitch(),
    )

    /** Search, filters and sort, before the shelf and state: what the Shelves view groups. */
    val filteredBeforeShelf: List<BookUiModel>
        get() = books
            .applySearchFilter(searchQuery)
            .filterByHome(filterState.homeFilter, bookStorageEnabled)
            .applyTag(filterState.tag)
            .applyQuickFilters(effectiveFilterState.activeQuickFilters, favoriteBookUuids, bookProgressInfo)
            .applySorting(sortConfig)

    /** The Shelves view's sections: states, then hand shelves, then smart shelves; empty ones hide. */
    val shelvesViewGroups: List<ShelvesViewGroup>
        get() = shelfPreviewGroups()

    internal fun shelfPreviewGroups(keepEmptyShelves: Boolean = false): List<ShelvesViewGroup> {
        val shown = filteredBeforeShelf.let { if (keepEmptyShelves) it.applyStateFilter() else it }
        val byState = shown.groupBy(::readingState)
        val states = STATE_CHIP_ORDER.mapNotNull { state -> byState[state]?.let { ShelvesViewGroup.State(state, it) } }
        val hand = shelves.map { shelf ->
            val onShelf = shelf.bookUuids.toSet()
            ShelvesViewGroup.Hand(shelf, shown.filter { it.uuid in onShelf })
        }
        val smart = smartShelves.map { shelf ->
            val onShelf = smartShelfBooks(shelf).mapTo(HashSet()) { it.uuid }
            ShelvesViewGroup.Smart(shelf, shown.filter { it.uuid in onShelf })
        }
        val userShelves = hand + smart
        return states + if (keepEmptyShelves) userShelves else userShelves.filter { it.books.isNotEmpty() }
    }

    // A card reads this as it enters the viewport. The source mix belongs to the whole Library.
    val showServerBadge: Boolean by lazy {
        val show = books.showHomeBadge(signedInToCloud = supportsCloudBackup, bookStorageEnabled = bookStorageEnabled) ||
            books.any { book -> book.serverId in entryLabels }
        Logger.d(tag = "ParrotLibraryScroll") { "Source badge computed for ${books.size} books in $libraryView ($viewMode)" }
        show
    }

    /** The homes the source filter offers. */
    val availableHomes: List<BookHome>
        get() = books.availableHomes(bookStorageEnabled)

    private fun List<BookUiModel>.applySearchFilter(query: String): List<BookUiModel> {
        if (query.isBlank()) return this
        return filter { book ->
            book.title.containsSearch(query) ||
                    book.subtitle.containsSearch(query) ||
                    book.authors.any { it.containsSearch(query) } ||
                    book.series.any { it.name.containsSearch(query) } ||
                    book.tags.any { it.containsSearch(query) } ||
                    bookTags[book.uuid].orEmpty().any { it.containsSearch(query) } ||
                    // A linked book matches if any of its copies does.
                    book.linkedCopies.any { copy -> copy.searchTerms.any { term -> term.containsSearch(query) } }
        }
    }

    private fun List<BookUiModel>.applyTag(tag: String?): List<BookUiModel> {
        if (tag == null) return this
        return filter { book -> bookTags[book.uuid].orEmpty().any { it.equals(tag, ignoreCase = true) } }
    }

    private fun List<BookUiModel>.applyShelf(): List<BookUiModel> {
        val onShelf = selectedShelf?.bookUuids?.toSet()
            ?: selectedSmartShelf?.let { smartShelfBooks(it).mapTo(HashSet()) { book -> book.uuid } }
            ?: return this
        return filter { book -> book.uuid in onShelf }
    }

    /** Search looks through the whole library, as the design asks: the chip does not narrow it. */
    private fun List<BookUiModel>.applyStateFilter(): List<BookUiModel> {
        val state = openStateFilter?.takeIf { compactLibrary || searchQuery.isBlank() } ?: return this
        return filter { readingState(it) == state }
    }

    private fun List<BookUiModel>.applyQuickFilters(
        filters: Set<BookQuickFilter>,
        favoriteUuids: Set<String>,
        progressInfo: Map<String, BookProgressInfoUiModel>,
    ): List<BookUiModel> {
        if (filters.isEmpty()) return this
        // A book has one kind, so PDF and Comic together mean either, not both.
        val kinds = buildSet {
            if (BookQuickFilter.HAS_PDF in filters) add(BookKind.PDF)
            if (BookQuickFilter.HAS_COMIC in filters) add(BookKind.COMIC)
        }
        return filter { book ->
            filters.all { filter ->
                when (filter) {
                    BookQuickFilter.FAVORITES -> book.uuid in favoriteUuids
                    BookQuickFilter.IN_PROGRESS -> readingState(book) == BookReadingState.Started
                    BookQuickFilter.CACHED -> book.isOnThisDevice(progressInfo[book.uuid])
                    BookQuickFilter.HAS_EBOOK -> book.hasEbook
                    BookQuickFilter.HAS_AUDIOBOOK -> book.hasAudiobook || book.hasReadaloud
                    BookQuickFilter.HAS_READALOUD -> book.hasReadaloud
                    BookQuickFilter.HAS_PDF, BookQuickFilter.HAS_COMIC -> book.kind in kinds
                    BookQuickFilter.IN_SERIES -> book.series.isNotEmpty()
                }
            }
        }
    }

    private fun List<BookUiModel>.applySorting(config: BookSortConfig): List<BookUiModel> {
        val comparator: Comparator<BookUiModel> = when (config.option) {
            BookSortOption.TITLE -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            BookSortOption.AUTHOR -> compareBy<BookUiModel, String?>(nullsLast<String>()) { book ->
                book.authors.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let(::surnameKey)
            }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.authors.firstOrNull().orEmpty() }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }

            BookSortOption.RATING -> compareBy(nullsLast()) { it.rating }
            BookSortOption.DATE_PUBLISHED -> compareBy(nullsLast()) { it.publicationDate }
            BookSortOption.DATE_ADDED -> compareBy(nullsLast()) { it.dateAdded }
            BookSortOption.SHELF_ORDER -> {
                val order = selectedShelf?.bookUuids.orEmpty().withIndex().associate { (index, uuid) -> uuid to index }
                compareBy<BookUiModel> { order[it.uuid] ?: Int.MAX_VALUE }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            }
        }
        return when (config.direction) {
            SortDirection.ASCENDING -> sortedWith(comparator)
            SortDirection.DESCENDING -> sortedWith(comparator.reversed())
        }
    }
}

/** The filters cleared, the shelf kept; at Compact a stored In progress stays, as wide layouts still read it. */
fun BooksListViewState.clearingFilters(): BookFilterState = BookFilterState(
    shelfId = filterState.shelfId,
    activeQuickFilters = if (isCompact) filterState.activeQuickFilters.intersect(setOf(BookQuickFilter.IN_PROGRESS)) else emptySet(),
)

/** Only the New shelf of the Sort & filter sheet opens the shelf it makes; bulk Add to shelf must keep its picks in view. */
fun BooksListViewState.opensNewShelf(openIt: Boolean): Boolean = openIt && isCompact && !isSelecting

internal fun BooksListViewState.closingSearch(): BooksListViewState =
    copy(isSearchActive = false, searchQuery = "", searchWholeLibrary = false)

/** Ordinary Compact settings can keep both an open shelf and a reading-state filter. */
fun BooksListViewState.applyingSettings(settings: BookListSettings): BooksListViewState {
    val shelfId = settings.filterState.shelfId
    val opensWholeLibrary = settings.opensWholeLibrary
    val opensAnotherShelf = compactLibrary && shelfId != null && shelfId != filterState.shelfId
    val state = if (compactLibrary && opensWholeLibrary) closingSearch() else this
    return state.copy(
        filterState = settings.filterState,
        sortConfig = settings.sortConfig,
        viewMode = settings.viewMode,
        stateFilter = if (opensWholeLibrary || (!compactLibrary && shelfId != null)) null else stateFilter,
        libraryGroup = if (opensWholeLibrary || opensAnotherShelf) null else libraryGroup,
    )
}

/** The chip's last book left the state, or the row stopped showing: the chip is cleared for good, so a later book cannot bring it back. */
fun BooksListViewState.droppingEmptyStateFilter(): BooksListViewState =
    if (stateFilter != null && books.none { readingState(it) == stateFilter }) copy(stateFilter = null) else this

/** A state chip is picked (null clears it, and leaves the shelf alone): in the Shelves view the shelf gives way, as one shelf does to another; in another view it is kept for Shelves. */
fun BooksListViewState.pickingState(state: BookReadingState?): BooksListViewState =
    (if (shelfInScope && state != null) pickingShelf(null, smart = false) else this).copy(stateFilter = state)

/** A shelf is picked (null is All books): any state chip gives way. */
fun BooksListViewState.pickingShelf(shelfId: String?, smart: Boolean? = null): BooksListViewState {
    val isSmart = smart ?: smartShelves.any { shelf -> shelf.id == shelfId }
    val settings = BookListSettings(filterState, sortConfig, viewMode).withShelf(shelfId, isSmart)
    return copy(
        filterState = settings.filterState,
        sortConfig = settings.sortConfig,
        stateFilter = stateFilter.takeIf { compactLibrary },
        libraryGroup = if (compactLibrary) null else libraryGroup,
    )
}

/** The chips' order, and the Shelves view's. */
private val STATE_CHIP_ORDER = listOf(BookReadingState.Started, BookReadingState.NotStarted, BookReadingState.Finished)

/** One section of the Shelves view; a book can be in several. */
sealed interface ShelvesViewGroup {
    val books: List<BookUiModel>
    data class State(val state: BookReadingState, override val books: List<BookUiModel>) : ShelvesViewGroup
    data class Hand(val shelf: UserShelf, override val books: List<BookUiModel>) : ShelvesViewGroup
    data class Smart(val shelf: SmartShelf, override val books: List<BookUiModel>) : ShelvesViewGroup
}

/** "Austen, Jane" and "Jane Austen" both give "austen". */
// shortcut: particles ("van Gogh", "Le Guin") sort by the last word, when a library needs them whole, add a sort-name field.
private fun surnameKey(author: String): String =
    (if (',' in author) author.substringBefore(',') else author.substringAfterLast(' ')).trim().lowercase()

/** Which smart shelf the editor edits; [shelfId] null makes a new one. */
data class SmartEditorTarget(val shelfId: String?)

/** A new import starts clean: what the last one said (on the Add books page, in words) does not stay beside it. */
internal fun BooksListViewState.importStarted(): BooksListViewState =
    copy(isImporting = true, importRefusal = null, importSummary = null, cloudBackupSnackbarBookCount = null, firstBookAdded = null, firstBookSkipped = 0)

internal fun BookUiModel.includesLibraryCopy(id: String): Boolean =
    (serverId == LOCAL_SERVER_ID && uuid == id) || linkedCopies.any { it.serverId == LOCAL_SERVER_ID && it.uuid == id }

package com.retro99.books.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.detail.BookDetailContent
import com.retro99.books.ui.detail.BookManageSheet
import com.retro99.books.ui.detail.detailMedia
import com.retro99.books.ui.detail.BookDetailViewState
import com.retro99.books.ui.detail.bookActions
import com.retro99.books.ui.detail.libraryActions
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.CompactLibraryBrowse
import com.retro99.books.ui.list.CompactLibraryShelfPicker
import com.retro99.books.ui.list.FiltersSheet
import com.retro99.books.ui.list.LibraryGroup
import com.retro99.books.ui.list.LibraryView
import com.retro99.books.ui.list.restored
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SeriesUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.books.ui.components.LibraryViewChips
import com.retro99.books.ui.series.SeriesListScreenContent
import com.retro99.books.ui.series.SeriesListViewState
import com.retro99.books.ui.series.model.SeriesListUiModel
import com.retro99.reader.domain.model.DownloadState
import com.retro99.books.domain.model.BookType
import com.retro99.analytics.api.Analytics
import org.junit.After
import org.junit.Before
import org.junit.Test
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.books.ui.positions.PositionsViewState
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.positions.CopyPositionRow
import com.retro99.reader.domain.positions.PositionSource
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Library (list and covers) and Book details as they are today (plan 3c, screens 2-4). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BooksScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }

        /** One local ebook, no cover, no account. */
        val book = BookUiModel.LibraryBook(
            uuid = "sample-pride-and-prejudice",
            serverId = "local",
            serverType = null,
            title = "Pride and Prejudice",
            description = "It is a truth universally acknowledged, that a single man in possession " +
                "of a good fortune, must be in want of a wife.",
            coverUrl = null,
            author = "Jane Austen",
            publicationDate = "1813-01-28",
            // A fixed past date, so the label never becomes "Today" or "Yesterday".
            addedAt = "2026-09-01",
            lastOpenedAt = null,
            home = BookHome.ThisDevice,
            mediaResources = listOf(
                MediaResourceUiModel(
                    mediaType = BookType.EBOOK.value,
                    localPath = "/books/PrideAndPrejudice.epub",
                    remoteAvailability = "None",
                    size = 750_000,
                    contentHash = null,
                    contentHashAlgorithm = null,
                ),
            ),
        )
    }

    // CoilImage asks Koin for Analytics.
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Composable
    private fun library(viewMode: BookListViewMode, state: BooksListViewState = BooksListViewState(), libraryBooks: List<BookUiModel> = listOf(book)) {
        val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
        val view = state.libraryView ?: if (state.filterState.shelfId != null) LibraryView.Shelves else LibraryView.restored(viewMode)
        BooksListScreenContent(
            viewState = state.copy(
                books = libraryBooks, viewMode = viewMode, isLoading = false,
                isCompact = compact, compactLibrary = compact, libraryView = view,
            ),
            searchFieldState = TextFieldState(),
            intentDispatcher = IntentDispatcher {},
            libraryView = state.libraryView,
        )
    }

    @Test
    fun libraryList() = shot.capture("LibraryList") {
        // The shelves row with a shelf picked (in shelf order) and a tag filter on.
        library(
            BookListViewMode.LIST,
            BooksListViewState(
                shelves = listOf(UserShelf("s1", "To read", listOf(book.uuid)), UserShelf("s2", "Classics", emptyList())),
                bookTags = mapOf(book.uuid to listOf("cosy")),
                filterState = com.retro99.books.ui.model.BookFilterState(shelfId = "s1", tag = "cosy"),
                sortConfig = com.retro99.books.ui.model.BookSortConfig(com.retro99.books.ui.model.BookSortOption.SHELF_ORDER),
            ),
        )
    }

    @Test
    fun libraryShelves() = shot.capture("LibraryShelves") {
        val second = book.copy(uuid = "sample-emma", title = "Emma")
        library(
            BookListViewMode.SHELVES,
            BooksListViewState(
                finishMarks = mapOf(second.uuid to com.retro99.books.domain.BookFinishMark(finished = true, atMillis = 1L)),
                shelves = listOf(UserShelf("s1", "To read", listOf(book.uuid, second.uuid))),
            ),
            libraryBooks = listOf(book, second),
        )
    }

    /** The Library's cloud backup note: a boxed status line with its fix and Dismiss. */
    @Test
    fun libraryCloudNote() = shot.capture("LibraryCloudNote", page = false) {
        com.retro99.books.ui.components.CloudBackupNoteCard(bookCount = 3, onClick = {}, onDismiss = {})
    }

    @Test
    fun libraryGrid() = shot.capture("LibraryGrid") { library(BookListViewMode.GRID) }

    /** A smart shelf picked: its chip with the filter-lines icon, the heading and "Smart shelf · …" with Edit rules. */
    @Test
    fun librarySmartShelf() = shot.capture("LibrarySmartShelf") {
        library(
            BookListViewMode.LIST,
            BooksListViewState(
                shelves = listOf(UserShelf("s1", "To read", listOf(book.uuid))),
                smartShelves = listOf(
                    com.retro99.books.domain.SmartShelf(
                        "smart", "Ebooks to start", matchAll = true,
                        rules = listOf(
                            com.retro99.books.domain.SmartRule("format", listOf("ebook")),
                            com.retro99.books.domain.SmartRule("state", listOf("not_started")),
                        ),
                    ),
                ),
                filterState = com.retro99.books.ui.model.BookFilterState(shelfId = "smart"),
            ),
        )
    }

    /** Selection mode inside a shelf: header, ticked book, and the action bar with Remove from shelf. */
    @Test
    // page = false: web's library has its own shelf views and selection bar (shelfViews), never this phone bar.
    fun libraryListSelecting() = shot.capture("LibraryListSelecting", page = false) {
        library(
            BookListViewMode.LIST,
            BooksListViewState(
                shelves = listOf(UserShelf("s1", "To read", listOf(book.uuid))),
                filterState = com.retro99.books.ui.model.BookFilterState(shelfId = "s1"),
                isSelecting = true,
                selectedBookUuids = setOf(book.uuid),
            ),
        )
    }

    @Test
    fun libraryGridSelecting() = shot.capture("LibraryGridSelecting") {
        library(BookListViewMode.GRID, BooksListViewState(isSelecting = true, selectedBookUuids = setOf(book.uuid)))
    }

    @Test
    fun compactBrowse() {
        if (shot !in listOf(Shot.PhoneDay, Shot.PhoneNight)) return
        shot.capture("LibraryBrowse", page = false) {
            CompactLibraryBrowse(LibraryView.Shelves, groupTitle = "To read", onView = {}, onSelect = {}, onManage = {}, onDismiss = {})
        }
    }

    @Test
    fun compactAuthors() {
        if (shot != Shot.PhoneNight) return
        shot.capture("LibraryAuthors") {
            library(
                BookListViewMode.GRID,
                BooksListViewState(libraryView = LibraryView.Authors),
                libraryBooks = listOf(book, book.copy(uuid = "emma", title = "Emma")),
            )
        }
    }

    @Test
    fun compactSeries() {
        if (shot != Shot.PhoneNight) return
        val first = book.copy(series = listOf(SeriesUiModel("classics", "Jane Austen novels", 1.0)))
        val second = first.copy(uuid = "emma", title = "Emma", series = first.series.map { it.copy(position = 2.0) })
        shot.capture("LibrarySeries") {
            library(
                BookListViewMode.GRID,
                BooksListViewState(libraryView = LibraryView.Series),
                libraryBooks = listOf(second, first),
            )
        }
    }

    @Test
    fun compactOpenAuthor() {
        if (shot != Shot.PhoneNight) return
        shot.capture("LibraryOpenAuthor") {
            library(
                BookListViewMode.GRID,
                BooksListViewState(
                    libraryView = LibraryView.Authors,
                    libraryGroup = LibraryGroup.Author("Jane Austen"),
                ),
                libraryBooks = listOf(book, book.copy(uuid = "emma", title = "Emma")),
            )
        }
    }

    @Test
    fun compactOpenSeries() {
        if (shot != Shot.PhoneNight) return
        val first = book.copy(series = listOf(SeriesUiModel("classics", "Jane Austen novels", 1.0)))
        val second = first.copy(uuid = "emma", title = "Emma", series = first.series.map { it.copy(position = 2.0) })
        shot.capture("LibraryOpenSeries") {
            library(
                BookListViewMode.GRID,
                BooksListViewState(
                    libraryView = LibraryView.Series,
                    libraryGroup = LibraryGroup.Series("classics", "Jane Austen novels"),
                ),
                libraryBooks = listOf(second, first),
            )
        }
    }

    @Test
    fun compactSortAndFilter() {
        if (shot !in listOf(Shot.PhoneDay, Shot.PhoneNight)) return
        shot.capture("LibrarySortFilter", page = false) {
            val state = BooksListViewState(
                books = listOf(book), isLoading = false, isCompact = true,
                compactLibrary = true, libraryView = LibraryView.All,
            )
            FiltersSheet(state, state.availableHomes, IntentDispatcher {}, onDismiss = {}, compactScope = "All books")
        }
    }

    @Test
    fun compactShelfPicker() {
        if (shot !in listOf(Shot.PhoneDay, Shot.PhoneNight)) return
        shot.capture("LibraryShelfPicker", page = false) {
            CompactLibraryShelfPicker(UserShelf("s1", "To read", emptyList()), listOf(book), IntentDispatcher {}, onDismiss = {})
        }
    }

    @Test
    fun bookDetails() = shot.capture("BookDetails") {
        // Nothing saved yet: the Saved row still shows.
        bookDetailContent(savedSummary = "sample" to Triple(0, 0, 0))
    }

    /** Same book as an Audiobookshelf audiobook: the Reading positions row lists both places (report 13, P1). */
    @Test
    fun bookDetailsLinked() = shot.capture("BookDetailsLinked") {
        fun copy(source: CopySource, id: String, home: BookHome, audio: Boolean) =
            LinkedCopy(CopyKey(source, id), id, id, book.title, home, !audio, audio, false, true)
        fun place(id: String, percent: Double, bookTimeMs: Long? = null) = PositionDomainModel(id, id, null, null, null,
            null, null, null, null, null, null, null, null, null, percent, null, bookTimeMs = bookTimeMs)
        val ebook = copy(CopySource.Library, book.uuid, BookHome.ThisDevice, audio = false)
        val audiobook = copy(CopySource.Audiobookshelf, "abs-pride", BookHome.Audiobookshelf, audio = true)
        bookDetailContent(
            state = sampleDetailState().copy(book = book.copy(description = null), linkedCopies = listOf(
                LinkedCopyUiModel(audiobook.key.value, audiobook.serverId, audiobook.uuid, book.title,
                    BookHome.Audiobookshelf, false, true, false, false))),
            shelves = null,
            positions = PositionsViewState(deviceName = "This phone", isLoading = false, rows = listOf(
                CopyPositionRow(ebook, place(ebook.uuid, .33), null, null, PositionSource.ThisDevice, true, false, null),
                CopyPositionRow(audiobook, place(audiobook.uuid, .09, bookTimeMs = 3_720_000), null, null,
                    PositionSource.Server, false, false, null),
            )),
        )
    }

    /** The Browse tab's content: two series without covers, a server connected. */
    @Test
    fun seriesList() = shot.capture("SeriesList") {
        SeriesListScreenContent(
            viewState = SeriesListViewState(
                series = listOf(
                    SeriesListUiModel(uuid = "lotr", name = "The Lord of the Rings", featured = null, coverUrl = null,
                        bookCount = 3, finishedCount = 1, author = "J. R. R. Tolkien", progress = 0.4),
                    SeriesListUiModel(uuid = "discworld", name = "Discworld", featured = null, coverUrl = null,
                        bookCount = 41, author = "Terry Pratchett"),
                ),
                isLoading = false,
                hasConnectedServer = true,
            ),
            intentDispatcher = IntentDispatcher {},
            libraryViews = { padding -> LibraryViewChips(seriesSelected = true, onBooks = {}, onSeries = {}, horizontalPadding = padding) },
        )
    }
}

/** The library actions as BookDetailViewModel derives them, signed out. */
internal fun sampleDetailState(): BookDetailViewState {
    val book = BooksScreenshotTest.book
    val mediaActions = book.mediaResources.associate { BookType.EBOOK to it.libraryActions(parrotActive = false) }
    return BookDetailViewState(
        book = book,
        isLoading = false,
        ebookDownloadState = DownloadState.Cached,
        thisDeviceName = "This phone",
        libraryMediaActions = mediaActions,
        libraryBookActions = book.bookActions(),
        removableDownloadTypes = mediaActions.filterValues { it.removeDownload }.keys,
    )
}

@Composable
internal fun bookDetailContent(
    state: BookDetailViewState = sampleDetailState(),
    copy: com.retro99.books.ui.detail.BookCopyViewState = com.retro99.books.ui.detail.BookCopyViewState(),
    shelves: com.retro99.books.domain.ShelvesRepository? = SampleShelves,
    savedSummary: Pair<String, Triple<Int, Int, Int>>? = null,
    onSavedItems: (String) -> Unit = {},
    positions: PositionsViewState? = null,
) = BookDetailContent(
    state = state,
    dispatch = IntentDispatcher {},
    onServers = {},
    bottomNavigationHeight = 0.dp,
    savedSummary = savedSummary,
    onSavedItems = onSavedItems,
    onEditDetails = {},
    shelves = shelves,
    copy = copy,
    positions = positions,
)

/**
 * The book page for a copy's progress row: no About and no shelves, which in one column come
 * before the copies card, so the row stays in the picture on a phone and on the desktop.
 */
@Composable
internal fun copyDetailContent(copy: com.retro99.books.ui.detail.BookCopyViewState) = bookDetailContent(
    state = sampleDetailState().copy(book = BooksScreenshotTest.book.copy(description = null)),
    copy = copy,
    shelves = null,
)

/** The sample book on one shelf of two, with two tags. */
internal object SampleShelves : com.retro99.books.domain.ShelvesRepository {
    private val uuid get() = BooksScreenshotTest.book.uuid
    override fun observeShelves() = kotlinx.coroutines.flow.flowOf(
        listOf(UserShelf("s1", "To read", listOf(uuid)), UserShelf("s2", "Classics", emptyList())),
    )
    override fun observeBookTags() = kotlinx.coroutines.flow.flowOf(mapOf(uuid to listOf("cosy", "winter")))
    override suspend fun createShelf(name: String): String? = null
    override suspend fun renameShelf(id: String, name: String) = Unit
    override suspend fun deleteShelf(id: String) = Unit
    override suspend fun reorderShelves(shelfIds: List<String>) = Unit
    override suspend fun addBookToShelf(shelfId: String, bookUuid: String) = Unit
    override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) = Unit
    override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) = Unit
    override suspend fun addTag(bookUuid: String, tag: String) = Unit
    override suspend fun removeTag(bookUuid: String, tag: String) = Unit
    override suspend fun addBooksToShelves(bookUuids: Collection<String>, shelfIds: Collection<String>) =
        com.retro99.books.domain.ShelfBatch(0) {}
    override suspend fun setTags(bookUuids: Collection<String>, add: Collection<String>, remove: Collection<String>) =
        com.retro99.books.domain.ShelfBatch(0) {}
    override suspend fun removeBooksFromShelf(shelfId: String, bookUuids: Collection<String>) =
        com.retro99.books.domain.ShelfBatch(0) {}
    override fun observeSmartShelves() =
        kotlinx.coroutines.flow.flowOf(emptyList<com.retro99.books.domain.SmartShelf>())
    override suspend fun createSmartShelf(name: String, matchAll: Boolean, rules: List<com.retro99.books.domain.SmartRule>): String? = null
    override suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rules: List<com.retro99.books.domain.SmartRule>) = Unit
    override suspend fun deleteSmartShelf(id: String) = Unit
}

/** The manage sheet of the sample book, phone upright and desktop, Night. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BookManageScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    /** BulkNight: the Tag sheet with an on, a mixed and an off row. */
    @Test
    fun bulkTags() = shot.capture("BulkTags") {
        com.retro99.books.ui.list.BulkTagSheet(
            books = setOf("a", "b", "c"),
            bookTags = mapOf("a" to listOf("cosy", "winter"), "b" to listOf("cosy", "winter"), "c" to listOf("cosy", "classic")),
            onApply = { _, _ -> },
            onDismiss = {},
        )
    }

    @Test
    fun bookManage() = shot.capture("BookManage") {
        // On the plain background, so wide Book details changes do not show through the scrim.
        val state = sampleDetailState()
        BookManageSheet(state, state.detailMedia(), IntentDispatcher {}, onDismiss = {})
    }
}

package com.retro99.saved.ui.library

import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.domain.ReaderSettingsRepository
import com.github.michaelbull.result.getOrElse

import androidx.lifecycle.viewModelScope
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.BaseViewModel
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.usecase.ResolveSavedBookOpenUseCase
import com.retro99.reader.domain.usecase.SavedBookInfo
import com.retro99.reader.domain.usecase.SavedBookOpenTarget
import com.retro99.saved.domain.PendingSavedJump
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.ui.HighlightExportFile
import com.retro99.saved.ui.exportHighlights
import com.retro99.saved.domain.model.SavedCounts
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedSyncState
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.usecase.DeleteSavedItemUseCase
import com.retro99.saved.domain.usecase.ObserveAllSavedItemsUseCase
import com.retro99.saved.domain.usecase.ObserveSavedSyncStateUseCase
import com.retro99.saved.domain.usecase.RestoreSavedItemUseCase
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import com.retro99.saved.domain.usecase.SetSavedItemTagUseCase
import com.retro99.sync.domain.usecase.SyncNowUseCase
import com.retro99.saved.ui.hasSavedTag
import com.retro99.saved.ui.matchesQuery
import com.retro99.saved.ui.savedTagCounts
import com.retro99.saved.ui.usesReadiumPositionProgression
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Provided

/** One book on the "By book" list. */
data class SavedBookSummary(
    val key: String,
    val title: String,
    val coverUrl: String?,
    val counts: SavedCounts,
)

data class NotesHighlightsViewState(
    /** Every item, most recently changed first. */
    val items: List<SavedItem> = emptyList(),
    val isLoading: Boolean = false,
    val books: Map<String, SavedBookInfo> = emptyMap(),
    val lengths: Map<String, BookLength> = emptyMap(),
    val positionEntries: Map<String, List<Pair<String, Long>>> = emptyMap(),
    val query: String = "",
    val filter: SavedFilter = SavedFilter.All,
    /** A book's own list, full screen. */
    val bookKey: String? = null,
    val isEditing: Boolean = false,
    val syncState: SavedSyncState = SavedSyncState.Unknown,
    val downloadPrompt: DownloadPrompt? = null,
    val unavailableItemId: String? = null,
    val removed: SavedItem? = null,
    val isExportVisible: Boolean = false,
    /** The last export threw (not a cancelled picker, which does not throw): shown with Export as the way to try again. */
    val exportFailed: Boolean = false,
    val copyText: String? = null,
    val detailId: String? = null,
    val noteEditorId: String? = null,
    /** One highlight tag at a time; it combines with the type tabs, and the export takes only these. */
    val tag: String? = null,
) {
    val detail: SavedItem? get() = items.firstOrNull { it.id == detailId }
    val noteEditor: SavedItem? get() = items.firstOrNull { it.id == noteEditorId }
    internal fun matches(item: SavedItem): Boolean {
        return filter.matches(item) && hasSavedTag(item, tag) && item.matchesQuery(query)
    }

    /** All matching items, most recently changed first. */
    val latest: List<SavedItem>
        get() = items.filter(::matches)

    val byBook: List<SavedBookSummary>
        get() = items.filter(::matches).groupBy { item -> item.book.key }.map { (key, bookItems) ->
            val info = books[key]
            SavedBookSummary(
                key = key,
                title = info?.title ?: bookItems.firstNotNullOfOrNull { item -> item.book.title }.orEmpty(),
                coverUrl = info?.coverUrl,
                counts = SavedCounts.of(bookItems),
            )
        }

    /** The open book's items, in book order. */
    val bookItems: List<SavedItem>
        get() = bookKey?.let { key -> items.filter { item -> item.book.key == key }.sortedWith(BOOK_ORDER) }.orEmpty()

    /** The open book's export, or null with no book open. */
    val exportBook: SavedItemsExport.BookNotes?
        get() = bookKey?.let { key -> exportNotes(key, items.filter { item -> item.book.key == key && hasSavedTag(item, tag) }) }

    /** Every highlight tag with its item count, alphabetical. */
    val tagCounts: List<Pair<String, Int>> get() = items.savedTagCounts()

    /** Items the tag bar counts: the tag and the type tab (in the open book when one is). */
    val taggedCount: Int
        get() = (if (bookKey != null) bookItems else items).count { filter.matches(it) && hasSavedTag(it, tag) }

    /** "All books" in the export: every book, most recently changed first; search and type tabs not applied, the tag is. */
    val exportBooks: List<SavedItemsExport.BookNotes>
        get() = items.filter { hasSavedTag(it, tag) }.groupBy { item -> item.book.key }.map { (key, bookItems) -> exportNotes(key, bookItems) }

    private fun exportNotes(key: String, bookItems: List<SavedItem>) = SavedItemsExport.BookNotes(
        title = books[key]?.title ?: bookItems.firstNotNullOfOrNull { item -> item.book.title }.orEmpty(),
        author = bookItems.firstNotNullOfOrNull { item -> item.book.author },
        items = bookItems.sortedWith(BOOK_ORDER),
        isbn = books[key]?.isbn,
        language = books[key]?.language,
        filePath = books[key]?.filePath,
    )

    val bookTitle: String
        get() = bookKey?.let { key -> books[key]?.title ?: items.firstOrNull { it.book.key == key }?.book?.title }.orEmpty()

    private companion object {
        val BOOK_ORDER = SavedItemsExport.BOOK_ORDER
    }
}

data class DownloadPrompt(val serverId: String, val bookUuid: String, val title: String)

sealed interface NotesHighlightsIntent : BaseIntent {
    data class Search(val query: String) : NotesHighlightsIntent
    data class SetFilter(val filter: SavedFilter) : NotesHighlightsIntent
    data object ClearFilters : NotesHighlightsIntent
    data object RetrySync : NotesHighlightsIntent
    data class OpenBook(val key: String) : NotesHighlightsIntent
    data object Back : NotesHighlightsIntent
    data class OpenItem(val item: SavedItem) : NotesHighlightsIntent
    data object ConfirmDownload : NotesHighlightsIntent
    data object DismissDownload : NotesHighlightsIntent
    data object DismissUnavailable : NotesHighlightsIntent
    data object ToggleEditing : NotesHighlightsIntent
    data class Delete(val item: SavedItem) : NotesHighlightsIntent
    data object UndoDelete : NotesHighlightsIntent
    data object DismissRemoved : NotesHighlightsIntent
    data object OpenExport : NotesHighlightsIntent
    data object CloseExport : NotesHighlightsIntent
    data class Export(val file: HighlightExportFile, val save: Boolean) : NotesHighlightsIntent
    /** Web's notes workspace: every book as plain text, to the clipboard. */
    data class CopyAll(val labels: SavedItemsExport.Labels) : NotesHighlightsIntent
    data object CopyHandled : NotesHighlightsIntent
    data class ShowDetail(val id: String) : NotesHighlightsIntent
    data object CloseDetail : NotesHighlightsIntent
    data class SetColor(val id: String, val color: HighlightColor) : NotesHighlightsIntent
    data class EditNote(val id: String) : NotesHighlightsIntent
    data object CloseNote : NotesHighlightsIntent
    data class SaveNote(val id: String, val text: String) : NotesHighlightsIntent
    data class CopyItem(val item: SavedItem) : NotesHighlightsIntent
    data class ShareItem(val item: SavedItem) : NotesHighlightsIntent
    data class SetTag(val tag: String?) : NotesHighlightsIntent
    data class AddTag(val id: String, val tag: String) : NotesHighlightsIntent
    data class RemoveTag(val id: String, val tag: String) : NotesHighlightsIntent
}


/**
 * "Notes & highlights": every saved item across books, from sync, including books this
 * device hasn't downloaded. Opening one goes to the reader at that place.
 */
@KoinViewModel
class NotesHighlightsViewModel(
    @InjectedParam private val initialBookKey: String?,
    @InjectedParam private val onBack: () -> Unit,
    @InjectedParam private val onOpenReader: (serverId: String, bookUuid: String, bookType: BookType) -> Unit,
    @InjectedParam private val onOpenBookDetail: (serverId: String, bookUuid: String) -> Unit,
    @Provided private val observeAllSavedItems: ObserveAllSavedItemsUseCase,
    @Provided private val observeSyncState: ObserveSavedSyncStateUseCase,
    @Provided private val deleteSavedItem: DeleteSavedItemUseCase,
    @Provided private val restoreSavedItem: RestoreSavedItemUseCase,
    @Provided private val resolveBookOpen: ResolveSavedBookOpenUseCase,
    @Provided private val pendingJump: PendingSavedJump,
    @Provided private val fileSharer: FileSharer,
    @Provided private val saveSavedItems: SaveSavedItemsUseCase,
    @Provided private val setSavedItemTag: SetSavedItemTagUseCase,
    @Provided private val syncNow: SyncNowUseCase,
    @Provided private val bookLengths: BookLengthsRepository,
    @Provided private val epubSpine: EpubSpineReader,
    @Provided private val readerSettings: ReaderSettingsRepository,
) : BaseViewModel<NotesHighlightsViewState, NotesHighlightsIntent>(
    NotesHighlightsViewState(bookKey = initialBookKey, isLoading = true),
) {
    private var pendingItemId: String? = null
    private var openItemJob: Job? = null

    init {
        readerSettings.getReaderSettings().onEach { com.retro99.saved.ui.savedPagePercentages.settings(it) }.launchIn(viewModelScope)
        viewModelScope.launch {
            if (!usesReadiumPositionProgression()) return@launch
            combine(
                viewState.map { state -> state.items.map { it.book.key to it.book.uuid }.distinct().sortedBy { it.first } }.distinctUntilChanged(),
                viewState.map { it.books }.distinctUntilChanged(),
            ) { items, books -> items to books }.collectLatest { (items, books) ->
                val entries = buildMap<String, List<Pair<String, Long>>> {
                    for ((key, uuid) in items) {
                        try {
                            val path = books[key]?.filePath ?: readerSettings.getCachedMediaPath(uuid, BookType.EBOOK)
                                ?: readerSettings.getCachedMediaPath(uuid, BookType.READALOUD) ?: continue
                            epubSpine.readReadingOrderEntryLengths(path).getOrElse { null }?.let { put(key, it) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // A missing file leaves the saved item's existing fraction in place.
                        }
                    }
                }
                updateState { it.copy(positionEntries = entries) }
            }
        }
        bookLengths.observeAll().onEach { lengths -> updateState { it.copy(lengths = lengths) } }.launchIn(viewModelScope)
        observeAllSavedItems().onEach { items -> updateState { it.copy(items = items, isLoading = false) } }.launchIn(viewModelScope)
        observeSyncState().onEach { sync -> updateState { it.copy(syncState = sync) } }.launchIn(viewModelScope)
        resolveBookOpen.observeBookInfo().onEach { books -> updateState { it.copy(books = books) } }.launchIn(viewModelScope)
    }

    override fun onIntent(intent: NotesHighlightsIntent) {
        when (intent) {
            is NotesHighlightsIntent.Search -> updateState { it.copy(query = intent.query) }
            is NotesHighlightsIntent.SetFilter -> updateState { it.copy(filter = intent.filter) }
            NotesHighlightsIntent.ClearFilters -> updateState { it.copy(query = "", filter = SavedFilter.All, tag = null) }
            NotesHighlightsIntent.RetrySync -> viewModelScope.launch { syncNow() }
            is NotesHighlightsIntent.OpenBook -> {
                openItemJob?.cancel()
                updateState { it.copy(bookKey = intent.key, isEditing = false, unavailableItemId = null) }
            }
            NotesHighlightsIntent.Back -> back()
            is NotesHighlightsIntent.OpenItem -> open(intent.item)
            NotesHighlightsIntent.ConfirmDownload -> {
                val prompt = viewState.value.downloadPrompt ?: return
                updateState { it.copy(downloadPrompt = null) }
                pendingItemId?.let { id -> pendingJump.set(prompt.bookUuid, id) }
                onOpenBookDetail(prompt.serverId, prompt.bookUuid)
            }
            NotesHighlightsIntent.DismissDownload -> updateState { it.copy(downloadPrompt = null) }
            NotesHighlightsIntent.DismissUnavailable -> {
                openItemJob?.cancel()
                updateState { it.copy(unavailableItemId = null) }
            }
            NotesHighlightsIntent.ToggleEditing -> updateState { it.copy(isEditing = !it.isEditing) }
            is NotesHighlightsIntent.Delete -> viewModelScope.launch {
                updateState { it.copy(detailId = null, noteEditorId = null) }
                deleteSavedItem(intent.item.id)?.let { removed -> updateState { it.copy(removed = removed) } }
            }
            NotesHighlightsIntent.UndoDelete -> {
                val removed = viewState.value.removed ?: return
                updateState { it.copy(removed = null) }
                viewModelScope.launch { restoreSavedItem(removed) }
            }
            NotesHighlightsIntent.DismissRemoved -> updateState { it.copy(removed = null) }
            NotesHighlightsIntent.OpenExport -> updateState { it.copy(isExportVisible = true, exportFailed = false) }
            NotesHighlightsIntent.CloseExport -> updateState { it.copy(isExportVisible = false) }
            is NotesHighlightsIntent.Export -> {
                val failed = try {
                    fileSharer.exportHighlights(intent.file, intent.save)
                    false
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    true
                }
                updateState { it.copy(isExportVisible = false, exportFailed = failed) }
            }
            is NotesHighlightsIntent.CopyAll -> updateState { it.copy(copyText = SavedItemsExport.plainText(it.exportBooks, intent.labels)) }
            NotesHighlightsIntent.CopyHandled -> updateState { it.copy(copyText = null) }
            is NotesHighlightsIntent.ShowDetail -> updateState { it.copy(detailId = intent.id) }
            NotesHighlightsIntent.CloseDetail -> updateState { it.copy(detailId = null) }
            is NotesHighlightsIntent.SetColor -> edit(intent.id) { it.copy(color = intent.color) }
            is NotesHighlightsIntent.EditNote -> updateState { it.copy(detailId = null, noteEditorId = intent.id) }
            NotesHighlightsIntent.CloseNote -> updateState { it.copy(noteEditorId = null) }
            is NotesHighlightsIntent.SaveNote -> {
                edit(intent.id) { it.copy(note = intent.text.trim().ifEmpty { null }) }
                updateState { it.copy(noteEditorId = null) }
            }
            is NotesHighlightsIntent.CopyItem -> updateState { it.copy(copyText = itemText(intent.item)) }
            is NotesHighlightsIntent.SetTag -> updateState { it.copy(tag = intent.tag) }
            is NotesHighlightsIntent.AddTag -> viewModelScope.launch { setSavedItemTag.add(intent.id, intent.tag) }
            is NotesHighlightsIntent.RemoveTag -> viewModelScope.launch { setSavedItemTag.remove(intent.id, intent.tag) }
            is NotesHighlightsIntent.ShareItem -> fileSharer.shareText(itemText(intent.item), intent.item.book.title.orEmpty())
        }
    }

    private fun edit(id: String, transform: (SavedItem) -> SavedItem) {
        val item = viewState.value.items.firstOrNull { it.id == id } ?: return
        viewModelScope.launch { saveSavedItems(transform(item)) }
    }

    private fun itemText(item: SavedItem): String =
        listOfNotNull(item.word?.let { "${it.headword} — ${it.gloss}" } ?: item.text, item.note?.takeIf { it.isNotBlank() }).joinToString("\n\n")

    private fun back() {
        openItemJob?.cancel()
        val state = viewState.value
        if (state.bookKey != null && initialBookKey == null) {
            updateState { it.copy(bookKey = null, isEditing = false, unavailableItemId = null) }
        } else {
            onBack()
        }
    }

    private fun open(item: SavedItem) {
        openItemJob?.cancel()
        updateState { if (it.unavailableItemId == item.id) it else it.copy(unavailableItemId = null) }
        openItemJob = viewModelScope.launch {
            val target = resolveBookOpen(item.book.key)
            ensureActive()
            when (target) {
                is SavedBookOpenTarget.Open -> {
                    updateState { it.copy(unavailableItemId = null) }
                    pendingJump.set(target.bookUuid, item.id)
                    onOpenReader(target.serverId, target.bookUuid, target.bookType)
                }
                is SavedBookOpenTarget.Download -> {
                    pendingItemId = item.id
                    updateState {
                        it.copy(unavailableItemId = null, downloadPrompt = DownloadPrompt(target.serverId, target.bookUuid, target.title))
                    }
                }
                SavedBookOpenTarget.Unavailable -> updateState { it.copy(unavailableItemId = item.id) }
            }
        }
    }
}

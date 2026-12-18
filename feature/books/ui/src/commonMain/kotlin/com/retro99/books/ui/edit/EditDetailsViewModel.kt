package com.retro99.books.ui.edit

import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.get
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.BookDetailsField
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.bookDetailsOverride
import com.retro99.books.domain.formatSeriesNumber
import com.retro99.books.domain.savesDetailsToServer
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.home
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.validateBookDetails
import com.retro99.books.ui.detail.plainTextDescription
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Provided

@KoinViewModel
class EditDetailsViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    @InjectedParam private val onDone: () -> Unit,
    @Provided private val getBook: GetBookByUuidUseCase,
    @Provided private val overrides: BookOverridesRepository,
    @Provided private val serverDetails: ServerBookDetailsRepository,
    @Provided private val servers: ServerRegistry,
    private val linkedEdits: LinkedEditHolder,
    @Provided private val getBooks: GetBooksUseCase,
) : BaseViewModel<EditDetailsViewState, EditDetailsIntent>(EditDetailsViewState()) {

    init {
        viewModelScope.launch { load() }
        // The Series field suggests the names the library already uses; a slow server never holds up the form.
        viewModelScope.launch {
            val books = runCatching { getBooks(groupLinked = false).first().get() }.getOrNull().orEmpty()
            updateState { s -> s.copy(knownSeries = books.flatMap { book -> book.series.map { it.name } }.filter(String::isNotBlank).distinct()) }
        }
    }

    private suspend fun load() {
        // A Parrot Cloud book not on this device: the library holds back "not found" until the cloud session is restored.
        val original = getBook(serverId, bookUuid, original = true).first().get()
        val shown = getBook(serverId, bookUuid).first().get()
        if (original == null || shown == null) {
            updateState { it.copy(isLoading = false, loadFailed = true) }
            return
        }
        val stored = runCatching { overrides.get(serverId, bookUuid) }.getOrNull()
        val initial = shown.detailsFields()
        val savesToServer = original.serverType.savesDetailsToServer()
        updateState {
            it.copy(
                isLoading = false,
                original = original.detailsFields(),
                initial = initial,
                fields = initial,
                originalCoverUrl = original.coverUrl,
                initialCoverUrl = shown.coverUrl,
                hadCoverEdit = stored?.hasCover == true,
                hasEdits = stored != null,
                // A downloaded server book is a LibraryBook; it still saves to its server, so it names it.
                sourceName = if (savesToServer) original.serverType?.displayName
                else (original as? BookDomainModel.StorytellerBook)?.serverType?.displayName,
                savesToServer = savesToServer,
                isStoryteller = original.serverType == ServerType.Storyteller,
            )
        }
        // The form shows at once; a missing permission turns it read-only when the server answers.
        if (!savesToServer && original is BookDomainModel.LibraryBook && original.home == BookHome.ParrotCloud) {
            val signedIn = runCatching { servers.isAuthenticated(PARROT_CLOUD_SERVER_ID) }.getOrDefault(false)
            updateState { it.copy(syncsToCloud = signedIn) }
        }
        if (savesToServer) {
            val permission = runCatching { serverDetails.permission(serverId) }.getOrNull()
            updateState { it.copy(permission = permission) }
        }
    }

    override fun onIntent(intent: EditDetailsIntent) {
        val state = viewState.value
        when (intent) {
            is EditDetailsIntent.OnFieldsChanged -> updateState { s ->
                // An error goes once its field is fixed; new ones wait for leaving the field or Save.
                val now = validateBookDetails(intent.fields)
                s.copy(fields = intent.fields, errors = s.errors.filterKeys { it in now }.mapValues { now.getValue(it.key) })
            }
            is EditDetailsIntent.OnFieldLeft -> updateState { s ->
                val now = validateBookDetails(s.fields)
                val related = if (intent.field == BookDetailsField.SeriesNumber) listOf(intent.field, BookDetailsField.SeriesName) else listOf(intent.field)
                s.copy(errors = s.errors.filterKeys { it in now } + now.filterKeys { it in related })
            }
            is EditDetailsIntent.OnCoverPicked -> updateState { s ->
                if (intent.cover == null) s.copy(coverError = true)
                else s.copy(cover = CoverEdit.Picked(intent.cover), coverError = false)
            }
            EditDetailsIntent.OnUseOriginalCover -> updateState { s -> s.copy(cover = CoverEdit.Original, coverError = false) }
            EditDetailsIntent.OnSave -> save(state)
            EditDetailsIntent.OnCancel -> if (state.changed) updateState { it.copy(dialog = EditDetailsDialog.Discard) } else onDone()
            EditDetailsIntent.OnDiscard -> onDone()
            EditDetailsIntent.OnResetClicked -> updateState { it.copy(dialog = EditDetailsDialog.Reset) }
            EditDetailsIntent.OnResetConfirmed -> viewModelScope.launch {
                updateState { it.copy(dialog = null) }
                runCatching { overrides.reset(serverId, bookUuid) }
                    .onSuccess { onDone() }
                    .onFailure { updateState { it.copy(saveFailed = true) } }
            }
            EditDetailsIntent.OnDialogDismissed -> updateState { it.copy(dialog = null, saveFailed = false) }
            EditDetailsIntent.OnSendEdits -> send()
            EditDetailsIntent.OnRetry -> if (state.retrySends) send() else save(state)
        }
    }

    private fun save(state: EditDetailsViewState) {
        if (state.isSaving || !state.changed || state.readOnly) return
        val errors = validateBookDetails(state.fields)
        if (errors.isNotEmpty()) {
            updateState {
                it.copy(errors = errors, focus = BookDetailsField.entries.first { field -> field in errors }, focusRequest = it.focusRequest + 1)
            }
            return
        }
        if (state.savesToServer) {
            writeToServer(retrySends = false, saved = state) {
                serverDetails.save(serverId, bookUuid, state.original, state.fields, state.cover)
            }
            return
        }
        updateState { it.copy(isSaving = true, saveFailed = false) }
        viewModelScope.launch {
            runCatching {
                overrides.save(serverId, bookUuid, bookDetailsOverride(state.original, state.fields), state.cover)
            }.onSuccess { done(state) }
                .onFailure { updateState { it.copy(isSaving = false, saveFailed = true) } }
        }
    }

    /** Book details then offers the same change to the book's linked copies. */
    private fun done(saved: EditDetailsViewState) {
        linkedEdits.put(
            LinkedEdit(serverId, bookUuid, saved.sourceName.takeIf { saved.savesToServer }, saved.initial, saved.fields, saved.cover),
        )
        onDone()
    }

    /** "Send your edits to <server>": this device's old edit goes to the server, as it is. */
    private fun send() {
        val state = viewState.value
        if (state.isSaving || !state.canSendEdits) return
        writeToServer(retrySends = true) { serverDetails.sendDeviceEdits(serverId, bookUuid) }
    }

    private fun writeToServer(retrySends: Boolean, saved: EditDetailsViewState? = null, write: suspend () -> ServerSaveFailure?) {
        updateState { it.copy(isSaving = true, notSaved = null, retrySends = retrySends) }
        viewModelScope.launch {
            // Nothing is kept on the device when the server doesn't take it: the form stays for Retry.
            val failure = runCatching { write() }.getOrElse { ServerSaveFailure.Refused }
            if (failure == null) saved?.let(::done) ?: onDone() else updateState { it.copy(isSaving = false, notSaved = failure) }
        }
    }
}

/** The form's fields for a book; HTML descriptions become their text. */
internal fun BookDomainModel.detailsFields(): BookDetailsFields {
    val authors = when (this) {
        is BookDomainModel.StorytellerBook -> authors.joinToString(", ") { it.name }
        is BookDomainModel.LibraryBook -> author.orEmpty()
    }
    val first = series.firstOrNull()
    return BookDetailsFields(
        title = title,
        authors = authors,
        seriesName = first?.name.orEmpty(),
        seriesNumber = formatSeriesNumber(first?.position),
        description = plainTextDescription(description.orEmpty()),
    )
}

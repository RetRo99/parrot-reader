package com.retro99.books.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.BaseViewModel
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.domain.usecase.ObserveLinkedCopiesUseCase
import com.retro99.server.api.DetailsEditPermission
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import org.koin.core.parameter.parametersOf
import resources.translations.book_detail_retry
import resources.translations.link_source_library
import resources.translations.linked_edits_also_change
import resources.translations.linked_edits_changed
import resources.translations.linked_edits_changing
import resources.translations.linked_edits_device_edits
import resources.translations.linked_edits_join
import resources.translations.linked_edits_not_allowed
import resources.translations.linked_edits_offer_body
import resources.translations.linked_edits_partly_failed
import resources.translations.linked_edits_saved_title
import resources.translations.send_edits_not_now

/**
 * An edit just saved: what the form showed before ([before]) and after. [savedTo] names the
 * server it went to; null for a library book.
 */
data class LinkedEdit(
    val serverId: String,
    val bookUuid: String,
    val savedTo: String?,
    val before: BookDetailsFields,
    val after: BookDetailsFields,
    val cover: CoverEdit,
)

/** Hands the edit Save made to book details, which offers it to the linked copies (decision 5). */
@Single
class LinkedEditHolder {
    private val pending = MutableStateFlow<LinkedEdit?>(null)

    /** Observed, not read once: the book page's offer already exists when Save puts the edit. */
    val edits: StateFlow<LinkedEdit?> = pending.asStateFlow()

    fun put(edit: LinkedEdit) { pending.value = edit }

    fun take(serverId: String, bookUuid: String): LinkedEdit? =
        pending.value?.takeIf { it.serverId == serverId && it.bookUuid == bookUuid && pending.compareAndSet(it, null) }
}

/**
 * [copies] are the linked copies not changed yet; [changed] the ones changed so far. Server copies
 * left alone: [withDeviceEdits] have an edit on this device, [notAllowed] are on a server that denies edits.
 */
data class LinkedEditsOfferState(
    val step: Step = Step.Hidden,
    val savedTo: String? = null,
    val copies: List<BookHome> = emptyList(),
    val changed: List<BookHome> = emptyList(),
    val withDeviceEdits: List<BookHome> = emptyList(),
    val notAllowed: List<BookHome> = emptyList(),
) {
    enum class Step { Hidden, Offer, Changing, Done, PartlyFailed }
}

sealed interface LinkedEditsOfferIntent : BaseIntent {
    data object OnChange : LinkedEditsOfferIntent
    data object OnNotNow : LinkedEditsOfferIntent
}

@KoinViewModel
class LinkedEditsOfferViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    private val holder: LinkedEditHolder,
    @Provided private val observeLinkedCopies: ObserveLinkedCopiesUseCase,
    @Provided private val getBook: GetBookByUuidUseCase,
    @Provided private val overrides: BookOverridesRepository,
    @Provided private val serverDetails: ServerBookDetailsRepository,
) : BaseViewModel<LinkedEditsOfferState, LinkedEditsOfferIntent>(LinkedEditsOfferState()) {

    private var edit: LinkedEdit? = null
    private var pending: List<LinkedCopy> = emptyList()

    init {
        viewModelScope.launch {
            // Each save is taken once, so it is offered once.
            holder.edits.collect {
                val edit = holder.take(serverId, bookUuid) ?: return@collect
                this@LinkedEditsOfferViewModel.edit = edit
                // A copy that Save is sure to leave alone is not offered; with none left there is no offer.
                pending = observeLinkedCopies(serverId, bookUuid).first().filterNot { copy -> copy.isLeftAlone() }
                updateState {
                    if (pending.isEmpty()) LinkedEditsOfferState()
                    else LinkedEditsOfferState(LinkedEditsOfferState.Step.Offer, edit.savedTo, pending.map { copy -> copy.home })
                }
            }
        }
    }

    override fun onIntent(intent: LinkedEditsOfferIntent) {
        when (intent) {
            LinkedEditsOfferIntent.OnNotNow -> updateState { it.copy(step = LinkedEditsOfferState.Step.Hidden) }
            LinkedEditsOfferIntent.OnChange -> change()
        }
    }

    private fun change() {
        val edit = edit ?: return
        if (viewState.value.step == LinkedEditsOfferState.Step.Changing) return
        updateState { it.copy(step = LinkedEditsOfferState.Step.Changing) }
        viewModelScope.launch {
            val outcomes = pending.groupBy { copy -> apply(copy, edit) }
            // A newer save came in meanwhile: its offer and copies stand.
            if (this@LinkedEditsOfferViewModel.edit !== edit) return@launch
            fun homes(outcome: DetailsSave) = outcomes[outcome].orEmpty().map { copy -> copy.home }
            // Only a failed save is tried again: the other outcomes would not change.
            pending = outcomes[DetailsSave.Failed].orEmpty()
            updateState {
                it.copy(
                    step = if (pending.isEmpty()) LinkedEditsOfferState.Step.Done else LinkedEditsOfferState.Step.PartlyFailed,
                    copies = homes(DetailsSave.Failed),
                    changed = it.changed + homes(DetailsSave.Saved),
                    withDeviceEdits = it.withDeviceEdits + homes(DetailsSave.HasDeviceEdit),
                    notAllowed = it.notAllowed + homes(DetailsSave.NotAllowed),
                )
            }
        }
    }

    /** A server copy on a server that denies edits, or with an edit on this device (see saveDetailsChange). */
    private suspend fun LinkedCopy.isLeftAlone(): Boolean =
        (home == BookHome.Storyteller || home == BookHome.Audiobookshelf) && (
            orNull { serverDetails.permission(serverId) } == DetailsEditPermission.Missing ||
                orNull { overrides.get(serverId, uuid) } != null
            )

    /** A failed lookup counts as unknown (the copy is still offered); a cancellation is not a failure. */
    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** The fields this edit changed go onto the copy's own details; the rest stay the copy's. */
    private suspend fun apply(copy: LinkedCopy, edit: LinkedEdit): DetailsSave =
        saveDetailsChange(getBook, overrides, serverDetails, copy.serverId, copy.uuid, edit.cover) { it.withChanges(edit) }
}

internal fun BookDetailsFields.withChanges(edit: LinkedEdit): BookDetailsFields {
    val b = edit.before
    val a = edit.after
    val seriesChanged = b.seriesName != a.seriesName || b.seriesNumber != a.seriesNumber
    return BookDetailsFields(
        title = if (b.title != a.title) a.title else title,
        authors = if (b.authors != a.authors) a.authors else authors,
        seriesName = if (seriesChanged) a.seriesName else seriesName,
        seriesNumber = if (seriesChanged) a.seriesNumber else seriesNumber,
        description = if (b.description != a.description) a.description else description,
    )
}

/** The note box on book details after Save, when the book has linked copies; nothing otherwise. */
@Composable
fun LinkedEditsOffer(
    serverId: String,
    bookUuid: String,
    viewModel: LinkedEditsOfferViewModel = koinViewModel(key = "linked-edits:$serverId:$bookUuid") {
        parametersOf(serverId, bookUuid)
    },
) {
    val state by viewModel.viewState.collectAsState()
    LinkedEditsOfferContent(state) { viewModel.onIntent(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkedEditsOfferContent(state: LinkedEditsOfferState, dispatch: (LinkedEditsOfferIntent) -> Unit) {
    val library = stringResource(StringRes.link_source_library)
    val savedTo = state.savedTo ?: library
    val copies = joinNames(state.copies.map { it.sentenceLabel(library) })
    when (state.step) {
        LinkedEditsOfferState.Step.Hidden -> Unit
        LinkedEditsOfferState.Step.Offer -> EmberMessageBox(
            title = stringResource(StringRes.linked_edits_saved_title, savedTo),
            message = stringResource(StringRes.linked_edits_offer_body, copies),
        ) {
            // Wraps on a phone, where the long first button leaves "Not now" no room.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton(stringResource(StringRes.linked_edits_also_change), onClick = { dispatch(LinkedEditsOfferIntent.OnChange) },
                    style = EmberButtonStyle.Soft, compact = true)
                EmberButton(stringResource(StringRes.send_edits_not_now), onClick = { dispatch(LinkedEditsOfferIntent.OnNotNow) },
                    style = EmberButtonStyle.Text, compact = true)
            }
        }
        LinkedEditsOfferState.Step.Changing -> EmberMessageBox(stringResource(StringRes.linked_edits_changing))
        LinkedEditsOfferState.Step.Done -> EmberMessageBox(
            listOfNotNull(
                state.changed.takeIf { it.isNotEmpty() }
                    ?.let { stringResource(StringRes.linked_edits_changed, joinNames(it.map { home -> home.sentenceLabel(library) })) },
                leftAlone(state, library),
            ).joinToString("\n"),
        )
        LinkedEditsOfferState.Step.PartlyFailed -> EmberMessageBox(
            listOfNotNull(
                stringResource(
                    StringRes.linked_edits_partly_failed,
                    joinNames((listOf(savedTo) + state.changed.map { it.sentenceLabel(library) }).distinct()),
                    copies,
                ),
                leftAlone(state, library),
            ).joinToString("\n"),
            isError = true,
        ) {
            EmberButton(stringResource(StringRes.book_detail_retry), onClick = { dispatch(LinkedEditsOfferIntent.OnChange) },
                style = EmberButtonStyle.Soft, compact = true)
        }
    }
}

/** The server copies the change was not made to, and why; null when there are none. */
@Composable
private fun leftAlone(state: LinkedEditsOfferState, library: String): String? = listOfNotNull(
    state.withDeviceEdits.takeIf { it.isNotEmpty() }
        ?.let { stringResource(StringRes.linked_edits_device_edits, joinNames(it.map { home -> home.sentenceLabel(library) })) },
    state.notAllowed.takeIf { it.isNotEmpty() }
        ?.let { stringResource(StringRes.linked_edits_not_allowed, joinNames(it.map { home -> home.sentenceLabel(library) })) },
).takeIf { it.isNotEmpty() }?.joinToString("\n")

/** Library copies, on this device or in Parrot Cloud, are "your library" in a sentence. */
private fun BookHome.sentenceLabel(library: String): String = when (this) {
    BookHome.ThisDevice, BookHome.ParrotCloud -> library
    BookHome.Storyteller -> com.retro99.server.api.ServerType.Storyteller.displayName
    BookHome.Audiobookshelf -> com.retro99.server.api.ServerType.Audiobookshelf.displayName
    BookHome.Dropbox -> com.retro99.server.api.ServerType.Dropbox.displayName
}

@Composable
private fun joinNames(names: List<String>): String {
    val distinct = names.distinct()
    if (distinct.size <= 1) return distinct.firstOrNull().orEmpty()
    return stringResource(StringRes.linked_edits_join, distinct.dropLast(1).joinToString(", "), distinct.last())
}

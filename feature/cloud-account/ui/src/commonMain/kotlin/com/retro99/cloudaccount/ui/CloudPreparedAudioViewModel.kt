package com.retro99.cloudaccount.ui

import com.retro99.base.ui.BaseIntent
import com.retro99.base.ui.BaseViewModel
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import com.retro99.cloudaccount.domain.model.CloudAuthState
import kotlinx.coroutines.flow.distinctUntilChanged
import com.retro99.cloudaccount.domain.CloudPreparedAudioDeletes
import com.retro99.cloudaccount.domain.CloudPreparedAudioRepository
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Provided

data class CloudPreparedAudioViewState(
    /** Null until the first load has worked. */
    val books: List<CloudPreparedAudioBook>? = null,
    val isLoading: Boolean = true,
    /** The first load failed: the screen shows the message and "Try again". */
    val loadFailed: Boolean = false,
    /** Not signed in to Parrot Cloud: nothing to list, and the screen says so (QA-BUG-2409). */
    val signedOut: Boolean = false,
    /** Books whose delete calls are running. */
    val deletingBookIds: Set<String> = emptySet(),
    val confirmingDelete: CloudPreparedAudioBook? = null,
    /** A delete failed: the screen shows the snackbar once, then sends [CloudPreparedAudioIntent.OnDeleteFailedShown]. */
    val deleteFailed: Boolean = false,
) {
    fun isRemoving(book: CloudPreparedAudioBook): Boolean = book.removing || book.cloudBookId in deletingBookIds

    val totalBytes: Long get() = books.orEmpty().sumOf { it.bytes }

    /** What the summary line calls "being removed". */
    val removingBytes: Long
        get() = books.orEmpty().sumOf { if (it.cloudBookId in deletingBookIds) it.bytes else it.removingBytes }
}

sealed interface CloudPreparedAudioIntent : BaseIntent {
    data object OnBackClicked : CloudPreparedAudioIntent
    data object OnRetryClicked : CloudPreparedAudioIntent
    data class OnDeleteClicked(val book: CloudPreparedAudioBook) : CloudPreparedAudioIntent
    data object OnDeleteConfirmed : CloudPreparedAudioIntent
    data object OnDeleteDismissed : CloudPreparedAudioIntent
    data object OnDeleteFailedShown : CloudPreparedAudioIntent
}

@KoinViewModel
class CloudPreparedAudioViewModel(
    @Provided private val repository: CloudPreparedAudioRepository,
    @Provided private val deletes: CloudPreparedAudioDeletes,
    @Provided private val account: CloudAccountRepository,
    @InjectedParam private val onBack: () -> Unit,
) : BaseViewModel<CloudPreparedAudioViewState, CloudPreparedAudioIntent>(CloudPreparedAudioViewState()) {
    /** Deletes this screen is waiting on; kept removing until the row has left, not just until the calls end. */
    private var awaited = emptySet<String>()

    /** Every delete this screen started; their ends are handled where they are awaited. */
    private var started = emptySet<String>()

    init {
        viewModelScope.launch {
            account.observeAuthState().distinctUntilChanged().collect { auth ->
                when (auth) {
                    CloudAuthState.RestoringSession -> Unit
                    is CloudAuthState.SignedIn, is CloudAuthState.RefreshUnavailable -> {
                        updateState { it.copy(signedOut = false) }
                        load()
                    }
                    else -> {
                        loading?.cancel()
                        updateState { it.copy(signedOut = true, isLoading = false, loadFailed = false) }
                    }
                }
            }
        }
        // A delete started before this screen opened (it was left mid-delete) still shows as removing.
        viewModelScope.launch {
            var previous = emptySet<String>()
            deletes.running.collect { running ->
                // One this screen did not start has ended: only the server knows what it left.
                val endedElsewhere = previous - running - started
                previous = running
                updateState { it.copy(deletingBookIds = running + awaited) }
                if (endedElsewhere.isNotEmpty()) load()
            }
        }
    }

    override fun onIntent(intent: CloudPreparedAudioIntent) {
        when (intent) {
            CloudPreparedAudioIntent.OnBackClicked -> onBack()
            CloudPreparedAudioIntent.OnRetryClicked -> load()
            is CloudPreparedAudioIntent.OnDeleteClicked -> updateState {
                if (it.isRemoving(intent.book)) it else it.copy(confirmingDelete = intent.book)
            }
            CloudPreparedAudioIntent.OnDeleteConfirmed -> deleteConfirmed()
            CloudPreparedAudioIntent.OnDeleteDismissed -> updateState { it.copy(confirmingDelete = null) }
            CloudPreparedAudioIntent.OnDeleteFailedShown -> updateState { it.copy(deleteFailed = false) }
        }
    }

    /** The load running now; a new one cancels it, so a list read before a delete cannot put the row back. */
    private var loading: Job? = null

    private fun load() {
        if (viewState.value.signedOut) return
        updateState { it.copy(isLoading = true, loadFailed = false) }
        loading?.cancel()
        loading = viewModelScope.launch {
            try {
                val books = repository.list()
                updateState { it.copy(books = books, isLoading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A list already on screen stays; only a first load that fails shows the message.
                updateState { it.copy(isLoading = false, loadFailed = it.books == null) }
            }
        }
    }

    private fun deleteConfirmed() {
        val book = viewState.value.confirmingDelete ?: return
        awaited = awaited + book.cloudBookId
        started = started + book.cloudBookId
        updateState { it.copy(confirmingDelete = null, deletingBookIds = it.deletingBookIds + book.cloudBookId) }
        // Runs app-wide, so leaving the screen does not stop it half way.
        val delete = deletes.delete(book)
        viewModelScope.launch {
            val deleted = try {
                delete.await()
                true
            } catch (cancelled: CancellationException) {
                // This screen going away leaves the delete running; the delete itself cancelled is a failure.
                if (!delete.isCancelled) throw cancelled
                false
            } catch (_: Exception) {
                false
            }
            awaited = awaited - book.cloudBookId
            updateState { state ->
                state.copy(
                    deletingBookIds = deletes.running.value + awaited,
                    // complete_book_file_deletion already removed the rows, so the row leaves now.
                    books = if (deleted) state.books?.filterNot { it.cloudBookId == book.cloudBookId } else state.books,
                    deleteFailed = state.deleteFailed || !deleted,
                )
            }
            // Either way the server's figures are the truth (a failure may have removed some chapters).
            load()
        }
    }
}

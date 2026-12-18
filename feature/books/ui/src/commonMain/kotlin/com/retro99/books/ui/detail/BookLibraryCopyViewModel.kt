package com.retro99.books.ui.detail

import androidx.lifecycle.viewModelScope
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.copy.AudiobookshelfCopies
import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopyStart
import com.retro99.books.domain.copy.StorytellerCopies
import com.retro99.books.domain.copy.StorytellerCopyTarget
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

/**
 * "Copy to…" for a library EPUB (R2b, R3): the active profile's Storyteller and Audiobookshelf rows, the duplicate step
 * the copy job asks for, and the copy's row in the locations card. No rights step: copies to the
 * user's own Storyteller need none (decision 2). Server books are [BookCopyViewModel]'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@KoinViewModel
class BookLibraryCopyViewModel(
    @InjectedParam private val onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    @Provided private val storyteller: StorytellerCopies,
    @Provided private val audiobookshelf: AudiobookshelfCopies,
    @Provided private val observeLinkSuggestions: ObserveLinkSuggestionsUseCase,
    @Provided private val linkBooks: LinkBooksUseCase,
    @Provided private val decideLink: DecideLinkUseCase,
    @Provided private val userRegistry: UserRegistry,
) : BaseViewModel<BookCopyViewState, BookCopyIntent>(
    BookCopyViewState(sourceKind = ServerType.ParrotCloud.displayName, targetKind = STORYTELLER),
) {
    private val source = MutableStateFlow<Pair<BookUiModel.LibraryBook, List<LinkedCopyUiModel>>?>(null)
    private val sourceKey = MutableStateFlow<CopyKey?>(null)
    private val permissions = MutableStateFlow<Map<String, Boolean?>>(emptyMap())
    private var targets: List<StorytellerCopyTarget> = emptyList()
    private var absTargets: List<AudiobookshelfCopyTarget> = emptyList()
    private var serverId: String? = null
    private var shownTarget: CopySource? = null

    /** Copies this screen saw running: when they end, "✓ Copied and linked" (N65). */
    private val seenRunning = mutableSetOf<String>()

    init {
        combine(source, storyteller.observeTargets(), audiobookshelf.observeTargets(), permissions) { book, servers, abs, allowed ->
            targets = servers
            absTargets = abs
            book?.let { (library, linked) ->
                storytellerRows(library, linked, servers, allowed) + library.copyType()?.let { type ->
                    audiobookshelfRows(abs, linked, library.mediaSizes[type], allowed, audiobookshelf.requestBodyCap)
                }.orEmpty()
            }.orEmpty()
        }
            .onEach { rows -> updateState { it.copy(servers = rows) } }
            .launchIn(viewModelScope)
        sourceKey.filterNotNull().distinctUntilChanged()
            .flatMapLatest { key ->
                // Both read the one job table in the app; each its own in tests.
                val jobs = combine(storyteller.observeJobs(), audiobookshelf.observeJobs()) { st, abs -> (st + abs).distinctBy { it.jobId } }
                combine(
                    jobs, storyteller.observeResumed(), audiobookshelf.observeRestarted(), storyteller.observeHeld(), source,
                ) { jobs, resumed, restarted, held, book ->
                    // The newest copy of this book to Storyteller or Audiobookshelf.
                    val job = jobs.filter { job -> job.request.source == key && job.request.target in SERVER_TARGETS }
                        .maxByOrNull { job -> job.createdAt }
                        ?.waitingIfHeld(held)
                    val linkedToAbs = book?.second.orEmpty().any { copy -> CopyKey.parse(copy.key)?.source == CopySource.Audiobookshelf }
                    job to when (job?.request?.target) {
                        CopySource.Audiobookshelf -> audiobookshelfProgress(job, job.jobId in restarted, linkedToAbs)
                        null -> null
                        else -> storytellerProgress(job, job.jobId in resumed)
                    }
                }.distinctUntilChanged()
            }
            .onEach { (job, progress) -> showJob(job, progress) }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: BookCopyIntent) {
        when (intent) {
            is BookCopyIntent.OnSourceChanged -> sourceChanged(intent)
            BookCopyIntent.OnCopyToClicked -> {
                updateState { it.copy(step = CopyStep.Targets, refusal = null) }
                viewModelScope.launch {
                    targets.forEach { target -> permissions.value += target.serverId to storyteller.canAddBooks(target.serverId) }
                    absTargets.forEach { target -> permissions.value += target.serverId to audiobookshelf.canUpload(target.serverId) }
                }
            }
            is BookCopyIntent.OnCopyToServerClicked -> {
                serverId = intent.serverId
                updateState { it.copy(targetKind = if (toAbs()) AUDIOBOOKSHELF else STORYTELLER) }
                viewModelScope.launch { started(start(copyAnyway = false)) }
            }
            BookCopyIntent.OnLinkToMatchClicked -> linkToMatch()
            BookCopyIntent.OnCopyAnywayClicked -> copyAnyway()
            BookCopyIntent.OnDismissed -> updateState { it.copy(step = CopyStep.Closed, refusal = null) }
            is BookCopyIntent.OnOpenCopyClicked -> {
                updateState { it.copy(step = CopyStep.Closed) }
                onNavigateToBookDetail(intent.copy.serverId, intent.copy.uuid)
            }
            BookCopyIntent.OnCancelClicked -> viewState.value.progress?.let { progress ->
                viewModelScope.launch {
                    if (shownTarget == CopySource.Audiobookshelf) audiobookshelf.cancel(progress.jobId) else storyteller.cancel(progress.jobId)
                }
            }
            BookCopyIntent.OnRetryClicked -> viewState.value.progress?.let { progress ->
                viewModelScope.launch {
                    if (shownTarget == CopySource.Audiobookshelf) audiobookshelf.retry(progress.jobId) else storyteller.retry(progress.jobId)
                }
            }
            BookCopyIntent.OnOkClicked -> viewState.value.progress?.let { progress ->
                viewModelScope.launch { audiobookshelf.dismiss(progress.jobId) }
            }
            // Parrot Cloud's steps (formats, rights) are not on this path.
            BookCopyIntent.OnCopyClicked, is BookCopyIntent.OnFormatSelected, BookCopyIntent.OnFormatsConfirmed,
            is BookCopyIntent.OnRightsAttestationChanged, BookCopyIntent.OnRightsConfirmed -> Unit
        }
    }

    private fun sourceChanged(intent: BookCopyIntent.OnSourceChanged) {
        val library = intent.book as? BookUiModel.LibraryBook
        source.value = library?.let { book -> book to intent.linkedCopies }
        sourceKey.value = library?.let { book -> CopyKey(CopySource.Library, book.libraryBookId) }
        updateState { state -> state.copy(title = intent.book.title, fromLibrary = library != null) }
    }

    private suspend fun start(copyAnyway: Boolean): CopyStart? {
        val book = source.value?.first ?: return null
        val key = sourceKey.value ?: return null
        val request = CopyRequest(
            source = key,
            sourceServerId = book.serverId,
            // The job reads a library book's file from the device, or downloads it from Parrot Cloud.
            sourceFilePath = "",
            mediaType = (book.copyType() ?: return null).value,
            title = book.title,
            sizeBytes = book.mediaSizes[book.copyType()],
            localProfileId = userRegistry.getActiveProfileIdOrDefault(),
            target = if (toAbs()) CopySource.Audiobookshelf else CopySource.Storyteller,
            targetServerId = serverId ?: return null,
            authors = book.authors,
        )
        return if (toAbs()) audiobookshelf.start(request, copyAnyway) else storyteller.start(request, copyAnyway)
    }

    private fun toAbs() = absTargets.any { target -> target.serverId == serverId }

    private suspend fun started(start: CopyStart?) {
        when (start) {
            null, is CopyStart.Started -> updateState { it.copy(step = CopyStep.Closed) }
            is CopyStart.AlreadyLinked -> updateState { state ->
                state.copy(
                    step = CopyStep.AlreadyThere,
                    alreadyThereCopy = source.value?.second?.firstOrNull { copy -> copy.key == start.target.value },
                )
            }
            is CopyStart.MatchOnTarget -> {
                val match = match(start.target)
                updateState { it.copy(step = CopyStep.Duplicate, match = match) }
            }
            is CopyStart.Refused -> updateState { it.copy(step = CopyStep.Targets, refusal = start.reason) }
            CopyStart.FolderExists -> updateState { it.copy(step = CopyStep.FolderExists) }
        }
    }

    /** The suggestion that made the job stop: the Storyteller book, and whether the ISBN matched. */
    private suspend fun match(target: CopyKey): CopyMatch {
        val key = sourceKey.value
        val book = source.value?.first
        val suggestion = observeLinkSuggestions().first().firstOrNull { suggestion ->
            setOf(suggestion.first.key, suggestion.second.key) == setOf(key, target)
        }
        val other = suggestion?.let { if (it.first.key == target) it.first else it.second }
        return CopyMatch(
            key = target.value,
            title = other?.title ?: book?.title.orEmpty(),
            authors = other?.authors ?: book?.authors.orEmpty(),
            confident = suggestion?.isConfident == true,
        )
    }

    private fun linkToMatch() {
        val key = sourceKey.value ?: return
        val match = viewState.value.match?.let { match -> CopyKey.parse(match.key) } ?: return
        viewModelScope.launch {
            linkBooks(key, match)
            updateState { it.copy(step = CopyStep.Closed) }
        }
    }

    private fun copyAnyway() {
        val key = sourceKey.value ?: return
        val match = viewState.value.match ?: return
        viewModelScope.launch {
            // N40: a suggestion copied anyway is not suggested again; a same-ISBN match stays.
            if (!match.confident) CopyKey.parse(match.key)?.let { other -> decideLink(key, other, LinkDecisionType.Never) }
            started(start(copyAnyway = true))
        }
    }

    private fun showJob(job: CopyJob?, progress: CopyProgress?) {
        shownTarget = job?.request?.target
        if (progress != null) seenRunning += progress.jobId
        val copied = job?.takeIf { it.state == CopyJobState.Done && it.jobId in seenRunning }?.targetKey?.value
        updateState { state -> state.copy(progress = progress, copiedKey = copied ?: state.copiedKey) }
    }

    private companion object {
        val STORYTELLER = ServerType.Storyteller.displayName
        val AUDIOBOOKSHELF = ServerType.Audiobookshelf.displayName
        val SERVER_TARGETS = setOf(CopySource.Storyteller, CopySource.Audiobookshelf)
    }
}

/** The file a library book copies to Storyteller or Audiobookshelf: its EPUB, or a narrated edition's read-aloud EPUB. Never to Parrot Cloud (large audio stays out of it). */
internal fun BookUiModel.LibraryBook.copyType(): BookType? = when {
    hasEbook -> BookType.EBOOK
    hasReadaloud -> BookType.READALOUD
    else -> null
}

/** The library book's Storyteller rows; none unless it has an EPUB (ebook or narrated edition). */
internal fun storytellerRows(
    book: BookUiModel.LibraryBook,
    linkedCopies: List<LinkedCopyUiModel>,
    targets: List<StorytellerCopyTarget>,
    canAdd: Map<String, Boolean?>,
): List<CopyServerTarget> {
    val type = book.copyType() ?: return emptyList()
    val linked = linkedCopies.firstOrNull { copy -> CopyKey.parse(copy.key)?.source == CopySource.Storyteller }
    val kind = ServerType.Storyteller.displayName
    return targets.map { target ->
        CopyServerTarget(
            serverId = target.serverId,
            name = if (targets.size > 1) "$kind · ${target.name}" else kind,
            sizeBytes = book.mediaSizes[type],
            status = when {
                linked?.serverId == target.serverId -> ServerTargetStatus.AlreadyThere(linked)
                canAdd[target.serverId] == false -> ServerTargetStatus.NoPermission
                else -> ServerTargetStatus.Possible
            },
        )
    }
}

/** The row a copy to Storyteller shows in the locations card; null when it shows none. */
internal fun storytellerProgress(job: CopyJob, resumed: Boolean): CopyProgress? = when (job.state) {
    CopyJobState.Queued, CopyJobState.Importing -> CopyProgress(job.jobId, CopyStage.Waiting)
    CopyJobState.Downloading -> CopyProgress(job.jobId, CopyStage.Getting)
    CopyJobState.Uploading -> CopyProgress(
        job.jobId, CopyStage.Sending, sentBytes = job.uploadedBytes ?: 0, totalBytes = job.request.sizeBytes, resumed = resumed,
    )
    // Linking takes seconds once every byte is in.
    CopyJobState.Linking -> CopyProgress(
        job.jobId, CopyStage.Sending, sentBytes = job.request.sizeBytes, totalBytes = job.request.sizeBytes, resumed = resumed,
    )
    CopyJobState.Failed -> CopyProgress(job.jobId, CopyStage.Failed, failure = job.failure)
    CopyJobState.Done, CopyJobState.Cancelled -> null
}

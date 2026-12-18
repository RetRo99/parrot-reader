package com.retro99.books.ui.detail

import androidx.lifecycle.viewModelScope
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.copy.AudiobookshelfCopies
import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyJobs
import com.retro99.books.domain.copy.CopyRefusal
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopyStart
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.CancelBookFileTransferUseCase
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveBookFileTransferUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.domain.usecase.RetryBookFileTransferUseCase
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

/**
 * "Copy to…" for one server book into Parrot Cloud (R4): which target shows, the steps
 * Target → Formats → Duplicate → Rights, and the copy's row in the locations card. A Storyteller
 * book also gets the Audiobookshelf rows (R3): Target → Formats → (Duplicate), no rights step.
 * Book details hands it the book with [BookCopyIntent.OnSourceChanged].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@KoinViewModel
class BookCopyViewModel(
    @InjectedParam private val onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    @Provided private val copyJobs: CopyJobs,
    @Provided private val audiobookshelf: AudiobookshelfCopies,
    @Provided private val observeLinkSuggestions: ObserveLinkSuggestionsUseCase,
    @Provided private val linkBooks: LinkBooksUseCase,
    @Provided private val decideLink: DecideLinkUseCase,
    @Provided private val attestations: UploadRightsAttestationRepository,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val observeTransfers: ObserveBookFileTransferUseCase,
    @Provided private val cancelTransfer: CancelBookFileTransferUseCase,
    @Provided private val retryTransfer: RetryBookFileTransferUseCase,
) : BaseViewModel<BookCopyViewState, BookCopyIntent>(BookCopyViewState()) {
    private var book: BookUiModel.StorytellerBook? = null
    private val sourceKey = MutableStateFlow<CopyKey?>(null)
    private val linked = MutableStateFlow<List<LinkedCopyUiModel>>(emptyList())
    private val permissions = MutableStateFlow<Map<String, Boolean?>>(emptyMap())
    private var absTargets: List<AudiobookshelfCopyTarget> = emptyList()

    /** The Audiobookshelf entry the user is copying to; null on Parrot Cloud's path. */
    private var absServer: String? = null
    private var shownTarget: CopySource? = null

    /** Copies this screen saw running: when they end, "✓ Copied and linked" (N65). */
    private val seenRunning = mutableSetOf<String>()

    /** Try again on a copy whose rights went out of date: the rights step retries this job. */
    private var retryAfterRights: String? = null

    init {
        combine(sourceKey, linked, audiobookshelf.observeTargets(), permissions) { key, copies, targets, allowed ->
            absTargets = targets
            val source = book?.takeIf { key?.source == CopySource.Storyteller }
            val epub = source?.let { absFormats(it).firstOrNull() }
            if (source == null || epub == null) emptyList()
            else audiobookshelfRows(targets, copies, source.mediaSizes[epub], allowed, audiobookshelf.requestBodyCap)
        }
            .onEach { rows -> updateState { it.copy(servers = rows) } }
            .launchIn(viewModelScope)
        sourceKey.filterNotNull().distinctUntilChanged()
            .flatMapLatest { key ->
                // Both read the one job table in the app; each its own in tests.
                val jobs = combine(copyJobs.observeJobs(), audiobookshelf.observeJobs()) { cloud, abs -> (cloud + abs).distinctBy { it.jobId } }
                combine(jobs, copyJobs.observeHeld()) { jobs, held ->
                    jobs.filter { job -> job.request.source == key && job.request.target in TARGETS }
                        .maxByOrNull { job -> job.createdAt }?.waitingIfHeld(held)
                }
                    .distinctUntilChanged()
                    .flatMapLatest { job ->
                        val library = job?.targetKey?.takeIf { job.state == CopyJobState.Done && job.request.target == CopySource.Library }
                        if (library == null) flowOf(job to null)
                        else observeTransfers(PARROT_CLOUD_SERVER_ID, library.id).map { transfers ->
                            job to (transfers.firstOrNull { transfer -> transfer.transferId == job.transferId }
                                ?: transfers.firstOrNull { transfer -> transfer.direction == "upload" })
                        }
                    }
            }
            // The links too: "not linked yet" goes once the book has an Audiobookshelf link.
            .combine(combine(audiobookshelf.observeRestarted(), linked) { restarted, _ -> restarted }) { (job, transfer), restarted ->
                Triple(job, transfer, restarted)
            }
            .onEach { (job, transfer, restarted) -> showJob(job, transfer, restarted) }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: BookCopyIntent) {
        when (intent) {
            is BookCopyIntent.OnSourceChanged -> sourceChanged(intent)
            BookCopyIntent.OnCopyToClicked -> {
                absServer = null
                updateState { it.copy(step = CopyStep.Targets, refusal = null, targetKind = PARROT_CLOUD) }
                viewModelScope.launch {
                    absTargets.forEach { target -> permissions.value += target.serverId to audiobookshelf.canUpload(target.serverId) }
                }
            }
            BookCopyIntent.OnCopyClicked -> {
                absServer = null
                updateState { it.copy(targetKind = PARROT_CLOUD) }
                copyClicked()
            }
            is BookCopyIntent.OnCopyToServerClicked -> absClicked(intent.serverId)
            is BookCopyIntent.OnFormatSelected -> updateState { state ->
                if (state.formats.any { option -> option.type == intent.type && option.keepable }) {
                    state.copy(selectedFormat = intent.type)
                } else state
            }
            BookCopyIntent.OnFormatsConfirmed -> if (absServer != null) absStart(copyAnyway = false) else afterFormats()
            BookCopyIntent.OnLinkToMatchClicked -> linkToMatch()
            BookCopyIntent.OnCopyAnywayClicked -> copyAnyway()
            is BookCopyIntent.OnRightsAttestationChanged -> updateState { it.copy(rightsAttested = intent.attested) }
            BookCopyIntent.OnRightsConfirmed -> rightsConfirmed()
            BookCopyIntent.OnDismissed -> {
                retryAfterRights = null
                updateState { it.copy(step = CopyStep.Closed, refusal = null) }
            }
            is BookCopyIntent.OnOpenCopyClicked -> {
                updateState { it.copy(step = CopyStep.Closed) }
                onNavigateToBookDetail(intent.copy.serverId, intent.copy.uuid)
            }
            BookCopyIntent.OnCancelClicked -> {
                val progress = viewState.value.progress ?: return
                if (shownTarget == CopySource.Audiobookshelf) {
                    viewModelScope.launch { audiobookshelf.cancel(progress.jobId) }
                    return
                }
                viewModelScope.launch {
                    progress.transfer?.let { transfer -> cancelTransfer(transfer.transferId) }
                        ?: copyJobs.cancel(progress.jobId)
                }
            }
            BookCopyIntent.OnRetryClicked -> retry()
            BookCopyIntent.OnOkClicked -> viewState.value.progress?.let { progress ->
                viewModelScope.launch { audiobookshelf.dismiss(progress.jobId) }
            }
        }
    }

    /** One EPUB goes to Audiobookshelf as the item's ebook (D8); the ebook first, then the readaloud. */
    private fun absFormats(source: BookUiModel.StorytellerBook) =
        listOf(BookType.EBOOK, BookType.READALOUD).filter { type -> source.filePath(type) != null }

    private fun absClicked(serverId: String) {
        val source = book ?: return
        absServer = serverId
        val epubs = absFormats(source)
        // D8: a Storyteller audiobook is one zip, which can't go; its row shows disabled.
        val formats = (epubs + listOfNotNull(BookType.AUDIOBOOK.takeIf { source.filePath(it) != null })).map { type ->
            CopyFormatOption(type, source.mediaSizes[type], keepable = type != BookType.AUDIOBOOK)
        }
        updateState { it.copy(formats = formats, selectedFormat = epubs.firstOrNull(), refusal = null, targetKind = AUDIOBOOKSHELF) }
        if (formats.size > 1) updateState { it.copy(step = CopyStep.Formats) } else absStart(copyAnyway = false)
    }

    private fun absStart(copyAnyway: Boolean) {
        val serverId = absServer ?: return
        viewModelScope.launch {
            val request = request(userRegistry.getActiveProfileIdOrDefault())
                ?.copy(target = CopySource.Audiobookshelf, targetServerId = serverId, authors = book?.authors.orEmpty())
                ?: return@launch
            when (val start = audiobookshelf.start(request, copyAnyway)) {
                is CopyStart.Started -> updateState { it.copy(step = CopyStep.Closed) }
                is CopyStart.AlreadyLinked -> updateState { state ->
                    state.copy(step = CopyStep.AlreadyThere, alreadyThereCopy = linked.value.firstOrNull { it.key == start.target.value })
                }
                is CopyStart.MatchOnTarget -> {
                    val suggestion = observeLinkSuggestions().first().firstOrNull { suggestion ->
                        setOf(suggestion.first.key, suggestion.second.key) == setOf(request.source, start.target)
                    }
                    val other = suggestion?.let { if (it.first.key == start.target) it.first else it.second }
                    val match = CopyMatch(start.target.value, other?.title ?: request.title, other?.authors ?: request.authors,
                        suggestion?.isConfident == true)
                    updateState { it.copy(step = CopyStep.Duplicate, match = match) }
                }
                is CopyStart.Refused -> updateState { it.copy(step = CopyStep.Targets, refusal = start.reason) }
                CopyStart.FolderExists -> updateState { it.copy(step = CopyStep.FolderExists) }
            }
        }
    }

    private fun sourceChanged(intent: BookCopyIntent.OnSourceChanged) {
        // Library books copy to Storyteller and Audiobookshelf only (R2/R3): no target yet.
        // A Dropbox book is read-only and only ever shown: nothing copies from it.
        val server = (intent.book as? BookUiModel.StorytellerBook)?.takeIf { it.serverType != ServerType.Dropbox }
        book = server
        linked.value = intent.linkedCopies
        sourceKey.value = server?.let { source ->
            CopyKey(if (source.serverType == ServerType.Audiobookshelf) CopySource.Audiobookshelf else CopySource.Storyteller, source.uuid)
        }
        updateState { state ->
            state.copy(
                title = intent.book.title,
                sourceKind = intent.book.serverType?.displayName.orEmpty(),
                target = server?.let { source -> parrotCloudTarget(source, intent.linkedCopies, intent.parrotActive) },
            )
        }
    }

    private fun copyClicked() {
        val source = book ?: return
        val target = viewState.value.target as? CopyTarget.Possible ?: return
        val formats = COPY_FORMATS.filter { type -> source.filePath(type) != null }.map { type ->
            CopyFormatOption(type, source.mediaSizes[type], keepable = type != BookType.AUDIOBOOK)
        }
        updateState { it.copy(formats = formats, selectedFormat = target.format, refusal = null) }
        if (formats.size > 1) updateState { it.copy(step = CopyStep.Formats) } else afterFormats()
    }

    private fun afterFormats() {
        val key = sourceKey.value ?: return
        viewModelScope.launch {
            val match = observeLinkSuggestions().first().firstNotNullOfOrNull { suggestion ->
                val other = when (key) {
                    suggestion.first.key -> suggestion.second
                    suggestion.second.key -> suggestion.first
                    else -> null
                }
                other?.takeIf { candidate -> candidate.source == CopySource.Library }?.let { candidate ->
                    CopyMatch(candidate.key.value, candidate.title, candidate.authors, suggestion.isConfident)
                }
            }
            if (match != null) updateState { it.copy(step = CopyStep.Duplicate, match = match) } else toRights()
        }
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
            if (absServer != null) absStart(copyAnyway = true) else toRights()
        }
    }

    private fun toRights() = updateState { it.copy(step = CopyStep.Rights, rightsAttested = false) }

    private fun rightsConfirmed() {
        val state = viewState.value
        if (!state.rightsAttested || state.step != CopyStep.Rights) return
        viewModelScope.launch {
            val profileId = userRegistry.getActiveProfileIdOrDefault()
            try {
                if (attestations.requiresReattestation(profileId)) attestations.record(profileId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                toRights()
                return@launch
            }
            retryAfterRights?.let { jobId ->
                retryAfterRights = null
                copyJobs.retry(jobId)
                updateState { it.copy(step = CopyStep.Closed) }
                return@launch
            }
            val request = request(profileId) ?: return@launch
            when (val start = copyJobs.start(request)) {
                is CopyStart.Started -> updateState { it.copy(step = CopyStep.Closed) }
                is CopyStart.AlreadyLinked -> updateState { it.copy(step = CopyStep.AlreadyThere) }
                // Only copies to another server answer with a match on the target; not Parrot Cloud's.
                is CopyStart.MatchOnTarget -> updateState { it.copy(step = CopyStep.Closed) }
                is CopyStart.Refused -> if (start.reason == CopyRefusal.RightsAttestationRequired) toRights()
                    else updateState { it.copy(step = CopyStep.Targets, refusal = start.reason) }
                // Only copies to Audiobookshelf answer it.
                CopyStart.FolderExists -> updateState { it.copy(step = CopyStep.Closed) }
            }
        }
    }

    private fun request(profileId: String): CopyRequest? {
        val source = book ?: return null
        val key = sourceKey.value ?: return null
        val format = viewState.value.selectedFormat ?: return null
        return CopyRequest(
            source = key,
            sourceServerId = source.serverId,
            sourceFilePath = source.filePath(format) ?: return null,
            mediaType = format.value,
            title = source.title,
            sizeBytes = source.mediaSizes[format],
            localProfileId = profileId,
        )
    }

    private fun retry() {
        val progress = viewState.value.progress ?: return
        val transfer = progress.transfer
        when {
            shownTarget == CopySource.Audiobookshelf -> viewModelScope.launch { audiobookshelf.retry(progress.jobId) }
            transfer != null -> viewModelScope.launch {
                try {
                    retryTransfer(transfer.transferId)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    // Not queued (a stopped audiobook, or backup off): the row stays failed and shows it.
                }
            }
            progress.failure == CopyJobFailure.RightsAttestationRequired -> {
                retryAfterRights = progress.jobId
                toRights()
            }
            else -> viewModelScope.launch { copyJobs.retry(progress.jobId) }
        }
    }

    private fun showJob(job: CopyJob?, transfer: BookFileTransfer?, restarted: Set<String>) {
        shownTarget = job?.request?.target
        val linkedToAbs = linked.value.any { copy -> CopyKey.parse(copy.key)?.source == CopySource.Audiobookshelf }
        val progress = job?.let {
            if (it.request.target == CopySource.Audiobookshelf) audiobookshelfProgress(it, it.jobId in restarted, linkedToAbs)
            else copyProgress(it, transfer)
        }
        if (progress != null) seenRunning += progress.jobId
        val copied = job?.takeIf { it.state == CopyJobState.Done && progress == null && it.jobId in seenRunning }
            ?.targetKey?.value
        updateState { state -> state.copy(progress = progress, copiedKey = copied ?: state.copiedKey) }
    }

    private companion object {
        val COPY_FORMATS = listOf(BookType.EBOOK, BookType.READALOUD, BookType.AUDIOBOOK)
        val PARROT_CLOUD = ServerType.ParrotCloud.displayName
        val AUDIOBOOKSHELF = ServerType.Audiobookshelf.displayName

        /** Parrot Cloud's own copies and, for a Storyteller book, Audiobookshelf's: the newest shows. */
        val TARGETS = setOf(CopySource.Library, CopySource.Audiobookshelf)
    }
}

/** The Parrot Cloud row for a server book; null when "Copy to…" has nothing to show. */
internal fun parrotCloudTarget(
    book: BookUiModel.StorytellerBook,
    linkedCopies: List<LinkedCopyUiModel>,
    parrotActive: Boolean,
): CopyTarget? {
    // Signed out, nothing says Parrot Cloud holds a copy, so no row claims it (QA-BUG-2288).
    if (!parrotActive) return null
    linkedCopies.firstOrNull { copy -> CopyKey.parse(copy.key)?.source == CopySource.Library }
        ?.let { copy -> return CopyTarget.AlreadyThere(copy) }
    // The readaloud first: it holds the ebook's text too, and Parrot Cloud keeps one EPUB per copy.
    val ebook = listOf(BookType.READALOUD, BookType.EBOOK).firstOrNull { type -> book.filePath(type) != null }
    val audiobook = book.filePath(BookType.AUDIOBOOK) != null
    return when {
        ebook != null -> CopyTarget.Possible(ebook, book.mediaSizes[ebook], audiobookLeftOut = audiobook)
        audiobook -> CopyTarget.AudiobookNotYet
        else -> null
    }
}

/** E2: a copy held until Parrot is in front shows "Waiting to copy", whatever state an earlier run left it in. */
internal fun CopyJob.waitingIfHeld(held: Set<String>): CopyJob =
    if (jobId in held && !state.isFinished) copy(state = CopyJobState.Queued) else this

/** The row a copy job shows in the locations card; null when it shows none. */
internal fun copyProgress(job: CopyJob, transfer: BookFileTransfer?): CopyProgress? = when (job.state) {
    CopyJobState.Queued -> CopyProgress(job.jobId, CopyStage.Waiting)
    CopyJobState.Downloading -> CopyProgress(job.jobId, CopyStage.Getting)
    CopyJobState.Importing, CopyJobState.Linking, CopyJobState.Uploading -> CopyProgress(job.jobId, CopyStage.UploadQueued)
    CopyJobState.Failed -> CopyProgress(job.jobId, CopyStage.Failed, failure = job.failure)
    CopyJobState.Cancelled -> null
    // The engine has the upload: its transfer shows until it ends.
    CopyJobState.Done -> when (transfer?.state) {
        "pending" -> CopyStage.UploadQueued
        "transferring" -> CopyStage.Uploading
        "verifying", "finalizing" -> CopyStage.Finishing
        "failed" -> CopyStage.Failed
        else -> null
    }?.let { stage -> CopyProgress(job.jobId, stage, transfer = transfer) }
}

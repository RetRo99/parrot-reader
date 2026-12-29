package com.retro99.books.ui.detail

import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.FeatureUsageAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.UsageOperation
import com.retro99.analytics.api.UsageAction
import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.logFeatureUsage
import com.retro99.analytics.api.trackUsageOperation
import com.retro99.analytics.api.BookAnalyticsEvent
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.base.result.runCatchingAsAppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.log
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.ui.BaseViewModel
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.linkedCopyIds
import com.retro99.books.domain.usecase.CancelBookFileTransferUseCase
import com.retro99.books.domain.usecase.DeleteBookFromDeviceUseCase
import com.retro99.books.ui.list.queueable
import com.retro99.books.domain.usecase.ForgetReadAloudPlaceUseCase
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.books.domain.usecase.RemoveFromParrotCloudUseCase
import com.retro99.books.domain.usecase.ObserveBookFileTransferUseCase
import com.retro99.books.domain.usecase.RetryBookFileTransferUseCase
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.books.domain.usecase.StartBookFileDownloadUseCase
import com.retro99.books.domain.usecase.RemoveBookFileDownloadUseCase
import com.retro99.reader.domain.tts.PreparedAudioStorage
import org.koin.mp.KoinPlatform.getKoin
import com.retro99.reader.domain.tts.deleteWithPreparationStopped
import com.retro99.reader.domain.tts.preparedAudioGoesWithDeletedBook
import com.retro99.reader.domain.tts.preparedAudioGoesWithRemovedDownload
import com.retro99.books.domain.usecase.ObserveFavoriteUseCase
import com.retro99.books.domain.usecase.ObserveLinkedCopiesUseCase
import com.retro99.books.domain.usecase.UnlinkCopyUseCase
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.usecase.ToggleFavoriteUseCase
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.books.ui.model.toUiModel
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.DownloadState
import com.retro99.reader.domain.usecase.CancelDownloadUseCase
import com.retro99.reader.domain.usecase.DeleteMediaCacheUseCase
import com.retro99.reader.domain.usecase.DownloadMediaUseCase
import com.retro99.reader.domain.usecase.ObserveBookWithProgressUseCase
import com.retro99.reader.domain.usecase.ObserveDownloadStateUseCase
import com.retro99.reader.domain.usecase.FindLinkedResumeUseCase
import com.retro99.reader.domain.usecase.ResolveLinkedResumeUseCase
import com.retro99.reader.domain.usecase.ResolvePositionConflictUseCase
import com.retro99.reader.domain.usecase.GetReadingProgressWithConflictUseCase
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.books.ui.components.ConflictSide
import com.retro99.books.ui.components.conflictSourceName
import com.github.michaelbull.result.getOrElse
import com.retro99.server.api.ParrotCloudLibraryState
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.positionDeviceName
import com.retro99.user.api.UserRegistry
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.usecase.ObserveSyncStatusUseCase
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import com.retro99.translations.StringRes
import resources.translations.book_detail_delete_failed
import resources.translations.cloud_content_notice_dismiss_failed

@KoinViewModel
class BookDetailViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    @InjectedParam private val onNavigateToReader: (
        serverId: String,
        bookUuid: String,
        bookType: BookType,
        bookTitle: String,
        linkedResumeResolved: Boolean,
        listenMode: Boolean,
    ) -> Unit,
    @InjectedParam private val onNavigateToSeriesDetail: (seriesUuid: String, seriesName: String) -> Unit,
    @InjectedParam private val onBack: () -> Unit,
    @InjectedParam private val onNavigateToLinkPicker: (serverId: String, bookUuid: String) -> Unit,
    @InjectedParam private val onNavigateToBookDetail: (serverId: String, bookUuid: String) -> Unit,
    @InjectedParam private val onNavigateToPositions: (serverId: String, bookUuid: String, bookTitle: String) -> Unit,
    @Provided private val observeBookWithProgressUseCase: ObserveBookWithProgressUseCase,
    @Provided private val downloadMediaUseCase: DownloadMediaUseCase,
    @Provided private val cancelDownloadUseCase: CancelDownloadUseCase,
    @Provided private val observeDownloadStateUseCase: ObserveDownloadStateUseCase,
    @Provided private val deleteMediaCacheUseCase: DeleteMediaCacheUseCase,
    @Provided private val toggleFavoriteUseCase: ToggleFavoriteUseCase,
    @Provided private val observeFavoriteUseCase: ObserveFavoriteUseCase,
    @Provided private val resolvePositionConflictUseCase: ResolvePositionConflictUseCase,
    @Provided private val getReadingProgressWithConflictUseCase: GetReadingProgressWithConflictUseCase,
    @Provided private val syncNowUseCase: SyncNowUseCase,
    @Provided private val observeSyncStatusUseCase: ObserveSyncStatusUseCase,
    @Provided private val deleteBookFromDeviceUseCase: DeleteBookFromDeviceUseCase,
    @Provided private val forgetReadAloudPlace: ForgetReadAloudPlaceUseCase,
    @Provided private val importEpubUseCase: ImportEpubUseCase,
    @Provided private val removeFromParrotCloudUseCase: RemoveFromParrotCloudUseCase,
    @Provided private val bookFileTransferManager: BookFileTransferManager,
    @Provided private val cloudBookStorage: CloudBookStorage,
    @Provided private val observeBookFileTransferUseCase: ObserveBookFileTransferUseCase,
    @Provided private val startBookFileUploadUseCase: StartBookFileUploadUseCase,
    @Provided private val cancelBookFileTransferUseCase: CancelBookFileTransferUseCase,
    @Provided private val retryBookFileTransferUseCase: RetryBookFileTransferUseCase,
    @Provided private val startBookFileDownloadUseCase: StartBookFileDownloadUseCase,
    @Provided private val removeBookFileDownloadUseCase: RemoveBookFileDownloadUseCase,
    @Provided private val uploadRightsAttestationRepository: UploadRightsAttestationRepository,
    @Provided private val parrotCloudLibraryState: ParrotCloudLibraryState,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val analytics: Analytics,
    @Provided private val observeLinkedCopiesUseCase: ObserveLinkedCopiesUseCase,
    @Provided private val bookLinksRepository: BookLinksRepository,
    @Provided private val unlinkCopyUseCase: UnlinkCopyUseCase,
    @Provided private val findLinkedResumeUseCase: FindLinkedResumeUseCase,
    @Provided private val resolveLinkedResumeUseCase: ResolveLinkedResumeUseCase,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val dropboxLibraries: com.retro99.server.dropbox.DropboxLibraries,
    @Provided private val installationDeviceIdentity: com.retro99.server.api.InstallationDeviceIdentity,
    @Provided private val finishMarksRepository: com.retro99.books.domain.BookFinishMarksRepository,
    @Provided private val readBookFileLength: com.retro99.reader.domain.usecase.ReadBookFileLengthUseCase,
    @Provided private val readerSettingsRepository: com.retro99.reader.domain.ReaderSettingsRepository,
    @Provided private val audiobookQueue: com.retro99.reader.domain.queue.AudiobookQueue,
    @Provided dropboxPreparedAudio: com.retro99.books.domain.DropboxPreparedAudioAvailability? = null,
) : BaseViewModel<BookDetailViewState, BookDetailIntent>(
    BookDetailViewState(),
) {
    private val dropboxAudio = DropboxAudioOnPage(dropboxPreparedAudio)
    private var transferObservationJob: Job? = null
    private var noticeObservationJob: Job? = null
    private var observedTransferKey: String? = null

    // A deleted book both reports success and stops existing; leave once, or two screens pop.
    private var left = false
    private fun leave() {
        if (left) return
        left = true
        onBack()
    }
    private var parrotActive = false

    private fun queueThisBook(playNext: Boolean) {
        val book = viewState.value.book?.takeIf { it.hasAudiobook } ?: return
        if (!book.queueable()) {
            // A Parrot Cloud book that is not on this device would only be dropped when its turn came.
            updateState { it.copy(queueNotice = QueueNotice(playNext, book.title, notOnDevice = true)) }
            return
        }
        val entry = com.retro99.reader.domain.queue.QueuedAudiobook(serverId, bookUuid)
        if (playNext) audiobookQueue.playNext(entry) else audiobookQueue.add(entry)
        updateState { it.copy(queueNotice = QueueNotice(playNext, book.title)) }
    }
    private var bookObservationJob: Job? = null
    private val goneCheck = BookGoneCheck(
        scope = viewModelScope,
        syncRunning = observeSyncStatusUseCase().map { status -> status is SyncStatus.Running },
        lookUpAgain = { observeBookWithProgressUseCase(serverId, bookUuid).first().getError() },
        onGone = ::leave,
    )

    init {
        observeBookWithProgress()
        observeDownloadStates()
        observeFavoriteState()
        observeParrotCloudState()
        observeLinkedCopies()
        viewModelScope.launch { val has = dropboxAudio.available(bookUuid, serverId); updateState { it.copy(dropboxAudio = has) } }
        finishMarksRepository.observe(bookUuid)
            .onEach { mark -> updateState { it.copy(finishMark = mark).withFinishState() } }
            .launchIn(viewModelScope)
        readerSettingsRepository.getReaderSettings()
            .onEach { settings -> updateState { it.copy(audiobookSpeed = com.retro99.reader.domain.audio.audiobookPlayableSpeed(settings.audiobookSpeed)) } }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: BookDetailIntent) {
        when (intent) {
            is BookDetailIntent.OnPromptVisible -> analytics.logFeatureUsage(FeatureUsageAnalyticsEvent.Operation(
                intent.operation, UsageAction.Shown, "book_detail", ProductOutcome.Succeeded,
            ))
            is BookDetailIntent.OnFeatureVisible -> analytics.logFeatureUsage(
                ProductAnalyticsEvent.FeatureExposed(intent.feature, "book_detail", intent.available),
            )
            BookDetailIntent.OnDropboxAudioDownload -> viewModelScope.launch {
                val shown = viewState.value.dropboxAudio ?: return@launch
                updateState { it.copy(dropboxAudioDownloading = true) }
                val still = dropboxAudio.download(bookUuid, serverId, shown)
                updateState { it.copy(dropboxAudio = still, dropboxAudioDownloading = false) }
            }
            BookDetailIntent.OnReturnedToDetail -> {
                updateState { state -> state.returnFromPositionComparison() }
            }
            is BookDetailIntent.OnListenClicked -> handleReadClick(intent.bookType, listenMode = true)
            BookDetailIntent.OnBackClicked -> {
                onBack()
            }

            BookDetailIntent.OnRetryClicked -> {
                observeBookWithProgress()
            }

            is BookDetailIntent.OnTagClicked -> {
                // TODO: Navigate to tag filter
            }

            is BookDetailIntent.OnSeriesClicked -> {
                val series = viewState.value.book?.series?.find { it.uuid == intent.seriesUuid }
                if (series != null) {
                    onNavigateToSeriesDetail(series.uuid, series.name)
                }
            }

            BookDetailIntent.OnReadEbookClicked -> {
                handleReadClick(BookType.EBOOK)
            }

            BookDetailIntent.OnPlayAudiobookClicked -> {
                handleReadClick(BookType.AUDIOBOOK)
            }

            BookDetailIntent.OnReadReadaloudClicked -> {
                handleReadClick(BookType.READALOUD)
            }

            is BookDetailIntent.OnDownloadClicked -> {
                toggleDownload(intent.bookType)
            }

            is BookDetailIntent.OnDeleteCacheClicked -> {
                updateState { it.copy(deleteConfirmationBookType = intent.bookType) }
            }

            BookDetailIntent.OnDeleteCacheConfirmed -> {
                viewState.value.deleteConfirmationBookType?.let { bookType ->
                    deleteMediaCache(bookType)
                }
                updateState { it.copy(deleteConfirmationBookType = null) }
            }

            BookDetailIntent.OnDeleteCacheDismissed -> {
                updateState { it.copy(deleteConfirmationBookType = null) }
            }

            BookDetailIntent.OnFavoriteClicked -> {
                toggleFavorite()
            }

            BookDetailIntent.OnDeleteLocalBookClicked -> {
                updateState { it.copy(showDeleteLocalBookConfirmation = true) }
            }

            BookDetailIntent.OnDeleteLocalBookConfirmed -> {
                deleteLocalBook()
                updateState { it.copy(showDeleteLocalBookConfirmation = false) }
            }

            BookDetailIntent.OnDeleteLocalBookErrorShown -> {
                updateState { it.copy(deleteLocalBookError = null) }
            }

            BookDetailIntent.OnDeleteLocalBookDismissed -> {
                updateState { it.copy(showDeleteLocalBookConfirmation = false) }
            }

            // The same file attaches to this book by its hash and the shelf updates; another one is a new book.
            is BookDetailIntent.OnImportAgainPicked -> viewModelScope.launch {
                importEpubUseCase(intent.file).onFailure { error ->
                    error.log(analytics, DiagnosticContext(screen = "book_detail", operation = "import_again", outcome = "failed"))
                }
            }

            BookDetailIntent.OnBackupClicked -> {
                updateState {
                    it.copy(
                        showBackupConfirmation = true,
                        backupRightsAttested = false,
                        bookFileTransferError = null,
                    )
                }
            }

            is BookDetailIntent.OnBackupAttestationChanged -> {
                updateState { it.copy(backupRightsAttested = intent.attested) }
            }

            BookDetailIntent.OnBackupConfirmed -> startBookBackup()

            BookDetailIntent.OnBackupDismissed -> {
                updateState { it.copy(showBackupConfirmation = false, backupRightsAttested = false) }
            }

            BookDetailIntent.OnRemoveFromParrotClicked -> {
                updateState { it.copy(showRemoveFromParrotConfirmation = true) }
            }

            BookDetailIntent.OnRemoveFromParrotConfirmed -> removeFromParrotCloud()
            is BookDetailIntent.OnDismissCloudContentNoticeClicked -> dismissCloudContentNotice(intent.noticeId)

            BookDetailIntent.OnRemoveFromParrotDismissed -> {
                updateState { it.copy(showRemoveFromParrotConfirmation = false) }
            }

            is BookDetailIntent.OnCancelBookFileTransferClicked -> cancelBookTransfer(intent.transferId)

            is BookDetailIntent.OnRetryBookBackupClicked -> retryBookBackup(intent.transferId)

            is BookDetailIntent.OnReplaceBackupClicked -> {
                val transfer = viewState.value.bookFileTransfers.firstOrNull {
                    it.transferId == intent.transferId
                }
                if (transfer?.direction == "upload" &&
                    transfer.state == "failed" &&
                    transfer.lastError == "file_exists"
                ) {
                    updateState { it.copy(replaceBackupConfirmationTransferId = intent.transferId) }
                }
            }

            BookDetailIntent.OnReplaceBackupConfirmed -> replaceCloudBackup()

            BookDetailIntent.OnReplaceBackupDismissed -> {
                updateState { it.copy(replaceBackupConfirmationTransferId = null) }
            }

            BookDetailIntent.OnUseLocalPositionClicked -> {
                resolveConflictWithLocal()
            }

            BookDetailIntent.OnUseRemotePositionClicked -> {
                resolveConflictWithRemote()
            }

            BookDetailIntent.OnConflictResolutionErrorDismissed -> {
                updateState { it.copy(conflictResolutionError = null) }
            }

            BookDetailIntent.OnConflictDialogDismissed -> {
                if (!viewState.value.isResolvingConflict) {
                    updateState { it.copy(pendingOpenBookType = null, positionConflict = null) }
                }
            }

            BookDetailIntent.OnLinkedResumeContinueClicked -> answerLinkedResume(accept = true)

            BookDetailIntent.OnLinkedResumeStayClicked -> answerLinkedResume(accept = false)

            BookDetailIntent.OnLinkedResumeCompareClicked -> {
                if (viewState.value.isResolvingConflict) return
                // Comparing isn't an answer: nothing is recorded, and the book doesn't open.
                updateState { state ->
                    state.beginPositionComparison()
                }
                onNavigateToPositions(serverId, bookUuid, viewState.value.book?.title.orEmpty())
            }

            BookDetailIntent.OnReadingPositionsClicked -> onNavigateToPositions(serverId, bookUuid, viewState.value.book?.title.orEmpty())
            is BookDetailIntent.OnMarkFinishedClicked -> viewModelScope.launch {
                // The Library's own mark, so either place shows what the other set.
                // Continue reading leaves a finished book out by the shared rule and offers the next one.
                finishMarksRepository.mark(listOf(bookUuid), intent.finished)
            }

            BookDetailIntent.OnPlayNextClicked -> queueThisBook(playNext = true)
            BookDetailIntent.OnAddToQueueClicked -> queueThisBook(playNext = false)
            BookDetailIntent.OnQueueNoticeShown -> updateState { it.copy(queueNotice = null) }

            BookDetailIntent.OnSameBookAsClicked -> onNavigateToLinkPicker(serverId, bookUuid)

            is BookDetailIntent.OnOpenBookPageClicked -> onNavigateToBookDetail(intent.serverId, intent.bookId)

            is BookDetailIntent.OnOpenLinkedCopyClicked ->
                onNavigateToBookDetail(intent.copy.serverId, intent.copy.uuid)

            is BookDetailIntent.OnNotSameBookClicked -> {
                updateState { state -> state.copy(unlinkConfirmationCopy = intent.copy) }
            }

            BookDetailIntent.OnNotSameBookConfirmed -> unlinkConfirmedCopy()

            is BookDetailIntent.OnUnlinkClicked -> updateState { state -> state.copy(unlinkAskCopy = intent.copy) }

            BookDetailIntent.OnUnlinkConfirmed -> {
                val copy = viewState.value.unlinkAskCopy ?: return
                updateState { state -> state.copy(unlinkAskCopy = null) }
                unlink(copy, blockSuggestions = false)
            }

            BookDetailIntent.OnUnlinkDismissed -> updateState { state -> state.copy(unlinkAskCopy = null) }

            BookDetailIntent.OnNotSameBookDismissed -> {
                updateState { state -> state.copy(unlinkConfirmationCopy = null) }
            }
        }
    }

    private fun observeLinkedCopies() {
        combine(
            observeLinkedCopiesUseCase(serverId, bookUuid),
            serverRegistry.observeAllServers(),
        ) { copies, servers ->
            copies.map { copy ->
                val server = servers.firstOrNull { candidate -> candidate.id == copy.serverId }
                copy.toUiModel().copy(serverLabel = server?.baseUrl
                    ?.substringAfter("://")?.substringBefore('/')?.takeIf { host ->
                        host.isNotBlank()
                    })
            }
        }
            .onEach { copies ->
                updateState { state ->
                    state.copy(linkedCopies = copies)
                }
            }
            .launchIn(viewModelScope)
    }

    /** "Not the same book": takes the chosen copy out of this book's link. */
    private fun unlinkConfirmedCopy() {
        val copy = viewState.value.unlinkConfirmationCopy ?: return
        updateState { state -> state.copy(unlinkConfirmationCopy = null) }
        unlink(copy, blockSuggestions = true)
    }

    private fun unlink(copy: LinkedCopyUiModel, blockSuggestions: Boolean) {
        val key = CopyKey.parse(copy.key) ?: return
        viewModelScope.launch {
            analytics.trackUsageOperation(
                UsageOperation.Link, UsageAction.Unlink, "book_detail",
                outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
            ) { unlinkCopyUseCase(key, blockSuggestions) }.onFailure { error ->
                error.log(analytics, DiagnosticContext(screen = "book_detail", operation = "unlink_copy", outcome = "failed"))
            }
        }
    }

    private fun deleteLocalBook() {
        val book = viewState.value.book as? BookUiModel.LibraryBook ?: return
        if (viewState.value.libraryBookActions?.deleteFromDevice != true) return
        updateState { it.copy(deleteLocalBookError = null) }
        viewModelScope.launch {
            val result = Unit.runCatchingAsAppError {
                deleteWithPreparedAudio(preparedAudioStorage, book.libraryBookId) {
                    deleteBookFromDeviceUseCase(book.libraryBookId, bookUuid = book.uuid)
                }
            }.andThen { it }
            result
                .onSuccess {
                    // A book that is gone cannot play: it leaves Up next.
                    audiobookQueue.remove(com.retro99.reader.domain.queue.QueuedAudiobook(serverId, bookUuid))
                    // Navigate back after successful deletion
                    leave()
                }
                .onFailure { error ->
                    error.log(analytics, DiagnosticContext(screen = "book_detail", operation = "delete_local_book", outcome = "failed"))
                    updateState { it.copy(deleteLocalBookError = StringRes.book_detail_delete_failed) }
                }
        }
    }

    /**
     * App-wide, like the prepared store it reaches, and resolved lazily from Koin so this
     * screen's constructor keeps the shape its tests build — the pattern
     * `SettingsViewModel` uses for the same interface.
     */
    private val preparedAudioStorage: PreparedAudioStorage by lazy {
        runCatching { getKoin().getOrNull<PreparedAudioStorage>() }.getOrNull()
            ?: PreparedAudioStorage.None
    }

    private fun resolveConflictWithLocal() {
        resolveConflict(useLocal = true)
    }

    private fun resolveConflictWithRemote() {
        resolveConflict(useLocal = false)
    }

    private fun resolveConflict(useLocal: Boolean) {
        if (viewState.value.isResolvingConflict) return
        updateState {
            it.copy(
                isResolvingConflict = true,
                conflictResolutionError = null,
                resolvingConflictSide = if (useLocal) ConflictSide.Local else ConflictSide.Remote,
            )
        }
        viewModelScope.launch {
            // Inline progress actions are shown without first opening the dialog.
            val conflict = viewState.value.positionConflict ?: run {
                val progress = getReadingProgressWithConflictUseCase(serverId, bookUuid)
                    .getOrElse { error ->
                        updateState { it.copy(isResolvingConflict = false, conflictResolutionError = error) }
                        return@launch
                    }
                (progress as? ReadingProgressResult.Conflict) ?: run {
                    updateState { it.copy(isResolvingConflict = false) }
                    return@launch
                }
            }
            val pendingBookType = viewState.value.pendingOpenBookType
            val bookTitle = viewState.value.book?.title ?: ""
            // The dialog showed the cached server place; "server" means the server's place now.
            val live = if (useLocal) null else getReadingProgressWithConflictUseCase.liveRemote(serverId, bookUuid)
            analytics.trackUsageOperation(
                UsageOperation.Conflict, if (useLocal) UsageAction.Local else UsageAction.Remote, "book_detail",
                outcome = { if (it.isOk) {
                    if (useLocal) ProductOutcome.Queued else ProductOutcome.Succeeded
                } else ProductOutcome.Failed },
            ) {
                if (useLocal) resolvePositionConflictUseCase.useLocal(conflict)
                else resolvePositionConflictUseCase.useRemote(conflict, live)
            }
                .onSuccess {
                    updateState { it.copy(positionConflict = null) }
                    if (useLocal) viewModelScope.launch {
                        syncNowUseCase(SyncRequest(
                            reason = SyncTriggerReason.READER_CHECKPOINT,
                            scope = SyncScope.Books(setOf(bookUuid)),
                            urgency = SyncUrgency.URGENT,
                        ))
                        observeBookWithProgress()
                    }
                    // Navigate to reader if user was trying to open a book
                    pendingBookType?.let { bookType ->
                        updateState { it.copy(pendingOpenBookType = null) }
                        // Either choice settled the opening prompt. Do not ask again in
                        // the reader while the selected position is still syncing.
                        navigateToReader(bookType, bookTitle, linkedResumeResolved = true)
                    }
                }
                .onFailure { error ->
                    error.log(analytics, DiagnosticContext(screen = "book_detail", operation = "resolve_position_conflict", outcome = "failed"))
                    val refreshed = getReadingProgressWithConflictUseCase(serverId, bookUuid)
                        .getOrElse { null } as? ReadingProgressResult.Conflict
                    updateState { it.copy(
                        conflictResolutionError = error,
                        positionConflict = refreshed ?: conflict,
                    ) }
                }
            updateState { it.copy(isResolvingConflict = false) }
        }
    }

    private fun toggleFavorite() {
        val currentIsFavorite = viewState.value.isFavorite
        viewModelScope.launch {
            toggleFavoriteUseCase(bookUuid).onSuccess {
                analytics.logEvent(
                    FeatureUsed(
                        feature = FeatureName.Favorites,
                        action = if (currentIsFavorite) FeatureAction.Removed else FeatureAction.Added,
                        screen = AppScreen.BookDetail,
                    ),
                )
            }
        }
    }

    private fun observeFavoriteState() {
        observeFavoriteUseCase(bookUuid)
            .onEach { isFavorite ->
                updateState { it.copy(isFavorite = isFavorite) }
            }
            .launchIn(viewModelScope)
    }

    /** What this device calls itself in position wording ("This phone"); empty if unavailable. */
    private fun thisDeviceName(): String = installationDeviceIdentity.positionDeviceName()

    private fun handleReadClick(bookType: BookType, listenMode: Boolean = false) {
        updateState { state -> state.copy(pendingListenMode = listenMode) }
        analytics.logEvent(
            BookAnalyticsEvent.ReadButtonClicked(
                bookUuid = bookUuid,
                bookType = bookType.name.lowercase(),
            )
        )

        val currentState = viewState.value
        val downloadState = when (bookType) {
            BookType.EBOOK -> currentState.ebookDownloadState
            BookType.AUDIOBOOK -> currentState.audiobookDownloadState
            BookType.READALOUD -> currentState.readaloudDownloadState
        }

        val streams = bookType == BookType.AUDIOBOOK && currentState.book?.streamsAudiobook() == true
        if (downloadState is DownloadState.Cached || streams) {
            viewModelScope.launch {
                // A newer file that will not open stops here; the next press opens the old copy.
                if (!updateStaleDropboxCopy(bookType)) return@launch
                // A newer reading in a linked copy is offered instead of the same-copy
                // conflict: it already weighs this copy's local and remote positions.
                val downloaded = downloadState is DownloadState.Cached
                val offer = findLinkedResumeUseCase(serverId, bookUuid)
                val state = viewState.value
                val progress = if (downloaded) getReadingProgressWithConflictUseCase.downloaded(serverId, bookUuid)
                else getReadingProgressWithConflictUseCase(serverId, bookUuid)
                val decision = progress.getOrElse { error ->
                        updateState { it.copy(conflictResolutionError = error) }
                        return@launch
                    }
                val conflict = decision as? ReadingProgressResult.Conflict
                // Only the ambiguous conflict opens a prompt (spec §1); a self-settling
                // decision (newer+further, or under one percent) yields to the reader,
                // which shows the quiet bar for it.
                val hasConflict = conflict?.decision?.isInteractive == true
                when (bookDetailOpenPrompt(offer, hasConflict)) {
                    BookDetailOpenPrompt.LinkedResume -> {
                        updateState { current ->
                            current.copy(linkedResumeOffer = offer, pendingOpenBookType = bookType)
                        }
                    }
                    // Check for conflict - show dialog for user to resolve first.
                    // Only the ambiguous conflicts open it (spec §1); obvious ones
                    // settle themselves when the reader opens.
                    BookDetailOpenPrompt.SameCopyConflict -> {
                        val serverName = conflictSourceName(serverId, serverRegistry)
                        updateState { current -> current.copy(
                            pendingOpenBookType = bookType, positionConflict = conflict,
                            conflictResolutionError = null,
                            conflictServerName = serverName,
                            thisDeviceName = thisDeviceName(),
                        ) }
                    }
                    BookDetailOpenPrompt.None -> navigateToReader(bookType, state.book?.title ?: "")
                }
            }
        }
        // If not cached, user should click download first
    }

    /**
     * A newer file in Dropbox replaces the old copy when the book is opened. A failure (offline
     * included) keeps the old copy, which then opens as it is. False when the newer file is protected
     * or damaged: the page says so first, and pressing again opens the old copy.
     */
    private suspend fun updateStaleDropboxCopy(bookType: BookType): Boolean {
        if (bookType != BookType.EBOOK || viewState.value.book?.serverType != com.retro99.server.api.ServerType.Dropbox) return true
        if (viewState.value.dropboxNotice.let { it == DropboxBookNotice.Protected || it == DropboxBookNotice.Damaged }) return true
        val library = dropboxLibraries.library(serverId) ?: return true
        if (library.copyState(bookUuid) != com.retro99.server.dropbox.DropboxCopyState.Stale) return true
        updateState { it.copy(dropboxUpdating = true, dropboxNotice = null) }
        val result = try {
            library.updateCopy(bookUuid)
        } finally {
            updateState { it.copy(dropboxUpdating = false) }
        }
        val notice = (result as? com.retro99.server.dropbox.DropboxUpdateResult.Failed)?.let { dropboxNoticeFor(it.error) }
            ?.takeIf { it == DropboxBookNotice.Protected || it == DropboxBookNotice.Damaged }
        updateState { it.copy(dropboxNotice = notice) }
        return notice == null
    }

    /** The book left the Dropbox folder but its copy on this device is still here. */
    private suspend fun refreshDropboxGone() {
        val library = dropboxLibraries.library(serverId) ?: return
        val gone = library.copyState(bookUuid) == com.retro99.server.dropbox.DropboxCopyState.Gone
        updateState {
            when {
                gone && it.dropboxNotice == null -> it.copy(dropboxNotice = DropboxBookNotice.Gone)
                !gone && it.dropboxNotice == DropboxBookNotice.Gone -> it.copy(dropboxNotice = null)
                else -> it
            }
        }
    }

    private fun answerLinkedResume(accept: Boolean) {
        if (viewState.value.isResolvingConflict) return
        val offer = viewState.value.linkedResumeOffer ?: return
        val bookType = viewState.value.pendingOpenBookType
        updateState { state -> state.copy(isResolvingConflict = true, conflictResolutionError = null) }
        viewModelScope.launch {
            if (accept) {
                val result = analytics.trackUsageOperation(
                    UsageOperation.LinkedResume, UsageAction.Accept, "book_detail",
                    outcome = { if (it.isOk) ProductOutcome.Succeeded else ProductOutcome.Failed },
                ) { resolveLinkedResumeUseCase.continueFrom(offer) }
                result.onFailure { error ->
                    updateState { it.linkedResumeSaveFailed(error) }
                    error.log(
                        analytics,
                        DiagnosticContext(screen = "book_detail", operation = "continue_from_linked_copy", outcome = "failed"),
                    )
                }
                if (result.isErr) return@launch
            } else {
                analytics.trackUsageOperation(
                    UsageOperation.LinkedResume, UsageAction.Decline, "book_detail",
                    outcome = { ProductOutcome.Succeeded },
                ) { resolveLinkedResumeUseCase.stayHere(offer) }
            }
            updateState { it.copy(isResolvingConflict = false, linkedResumeOffer = null, pendingOpenBookType = null) }
            bookType?.let { type ->
                val bookTitle = viewState.value.book?.title ?: ""
                navigateToReader(type, bookTitle, linkedResumeResolved = true)
            }
        }
    }

    /**
     * Observes book data with progress information.
     * Uses database-driven reactivity for reliable updates even when the screen is recreated.
     * This replaces the separate fetchBook() and observeProgressChanges() methods.
     */
    private fun observeBookWithProgress() {
        bookObservationJob?.cancel()
        bookObservationJob = observeBookWithProgressUseCase(serverId, bookUuid)
            .onStart {
                updateState { it.copy(isLoading = true, error = null) }
            }
            .onEach { result ->
                result
                    .onSuccess { bookWithProgress ->
                        goneCheck.found()
                        val uiModel = bookWithProgress.book.toUiModel()
                        observeBookFileTransfers(uiModel)
                        readFileLength(uiModel)
                        co.touchlab.kermit.Logger.d(tag = "BookLength") { "saved place for $bookUuid: totalDurationMs=${bookWithProgress.progressInfo?.totalDurationMs} bookAudioMs=${uiModel.audioDurationMs} chapter=${bookWithProgress.progressInfo?.chapterIndex}" }
                        updateState {
                            it.copy(
                                book = uiModel,
                                progressInfo = bookWithProgress.progressInfo?.toUiModel(),
                                isLoading = false,
                                error = null,
                            ).withFinishState().withLibraryActions().withCloudTransferStates()
                        }
                    }
                    .onFailure { error ->
                        if (viewState.value.leavesOnLoadFailure(error)) {
                            goneCheck.missed()
                            return@onFailure
                        }
                        error.log(analytics, DiagnosticContext(screen = "book_detail", operation = "load_book_details", outcome = "failed"))
                        updateState {
                            it.copy(
                                isLoading = false,
                                error = error,
                            )
                        }
                    }
            }
            .launchIn(viewModelScope)
    }

    private var lengthFiles: Map<BookType, String>? = null
    private var lengthJob: Job? = null

    /** The length from the book's file, read again only when its files on this device change. */
    private fun readFileLength(book: BookUiModel) {
        val files = (book as? BookUiModel.LibraryBook)?.let { library ->
            listOf(BookType.EBOOK, BookType.READALOUD).mapNotNull { type -> library.filePath(type)?.let { type to it } }.toMap()
        }.orEmpty()
        if (files == lengthFiles) return
        lengthFiles = files
        // A newer set of files wins: the older read must not finish last and overwrite it.
        lengthJob?.cancel()
        lengthJob = readBookFileLength.observe(bookUuid, files)
            .onEach { length ->
                co.touchlab.kermit.Logger.d(tag = "BookLength") { "file length for $bookUuid: pages=${length?.pages} narrationMs=${length?.audioDurationMs}" }
                updateState { it.copy(fileLength = length) }
            }
            .launchIn(viewModelScope)
    }

    private fun observeParrotCloudState() {
        // Sync-only mode: the "Add to Parrot Cloud" actions come and go with the server's flag.
        cloudBookStorage.enabled
            .onEach { updateState { current -> current.withLibraryActions() } }
            .launchIn(viewModelScope)
        parrotCloudLibraryState.observeIsActive()
            .onEach { active ->
                val isActive = active == true
                parrotActive = isActive
                updateState { current ->
                    current.copy(parrotActive = isActive).withLibraryActions()
                }
            }
            .launchIn(viewModelScope)
    }

    /** Derives every library-book action from the rules in [LibraryBookActions]. */
    private fun BookDetailViewState.withLibraryActions(): BookDetailViewState {
        val libraryBook = book as? BookUiModel.LibraryBook
            ?: return copy(
                supportsBookBackup = false,
                libraryMediaActions = emptyMap(),
                libraryBookActions = null,
                // Server books keep today's cache delete for any cached type.
                removableDownloadTypes = BookType.entries.toSet(),
            )
        val uploadsSupported = bookFileTransferManager.supportsUpload(PARROT_CLOUD_SERVER_ID) &&
            cloudBookStorage.enabled.value
        val mediaActions = libraryBook.mediaResources.mapNotNull { resource ->
            val bookType = BookType.entries.firstOrNull { type -> type.value == resource.mediaType }
                ?: return@mapNotNull null
            val actions = resource.libraryActions(parrotActive)
            // A device that keeps no audiobook folders (the web) neither fetches nor sends one.
            val filesKept = bookType != BookType.AUDIOBOOK || bookFileTransferManager.supportsAudiobookFiles()
            bookType to actions.copy(
                addToParrot = actions.addToParrot && uploadsSupported && filesKept,
                download = actions.download && filesKept,
            )
        }.toMap()
        return copy(
            supportsBookBackup = mediaActions.values.any { actions -> actions.addToParrot },
            libraryMediaActions = mediaActions,
            libraryBookActions = libraryBook.bookActions(),
            removableDownloadTypes = mediaActions
                .filterValues { actions -> actions.removeDownload }
                .keys,
        )
    }

    private fun removeFromParrotCloud() {
        val book = viewState.value.book as? BookUiModel.LibraryBook ?: return
        updateState { it.copy(showRemoveFromParrotConfirmation = false) }
        if (viewState.value.libraryBookActions?.removeFromParrot != true) return
        val parrotMediaTypes = book.mediaResources
            .filter { resource -> resource.cloudBookFileId != null }
            .map { resource -> resource.mediaType }
        viewModelScope.launch {
            try {
                removeFromParrotCloudUseCase(book.libraryBookId, parrotMediaTypes)
                goneCheck.removalFinished()
            } catch (exception: CancellationException) {
                throw exception
            } catch (error: Exception) {
                updateState {
                    it.copy(bookFileTransferError = error.message ?: "Could not remove from Parrot Cloud")
                }
            }
        }
    }

    private fun observeBookFileTransfers(book: BookUiModel) {
        // Only books in your library have Parrot Cloud files.
        val libraryBookId = (book as? BookUiModel.LibraryBook)?.libraryBookId
        val transferServerId = PARROT_CLOUD_SERVER_ID
        val key = libraryBookId?.let { "$transferServerId:$it" }
        if (key == observedTransferKey) return
        observedTransferKey = key
        transferObservationJob?.cancel()
        noticeObservationJob?.cancel()
        if (libraryBookId == null) {
            updateState { it.copy(bookFileTransfers = emptyList(), cloudContentNotices = emptyList()) }
            return
        }
        transferObservationJob = observeBookFileTransferUseCase(transferServerId, libraryBookId)
            .onEach { transfers -> updateState { it.copy(bookFileTransfers = transfers).withCloudTransferStates() } }
            .launchIn(viewModelScope)
        noticeObservationJob = bookFileTransferManager.observeContentNotices(libraryBookId)
            .onEach { notices -> updateState { it.copy(cloudContentNotices = notices) } }
            .launchIn(viewModelScope)
    }

    private fun dismissCloudContentNotice(noticeId: String) {
        updateState { it.copy(cloudContentNoticeError = null) }
        viewModelScope.launch {
            try {
                bookFileTransferManager.dismissContentNotice(PARROT_CLOUD_SERVER_ID, noticeId)
                // A book kept on the shelf only for its notice leaves with it; don't strand this page on "not found".
                if (viewState.value.leavesWithNotice(noticeId)) leave()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                updateState { it.copy(cloudContentNoticeError = StringRes.cloud_content_notice_dismiss_failed) }
            }
        }
    }

    private fun startBookBackup() {
        val book = viewState.value.book as? BookUiModel.LibraryBook ?: return
        if (!viewState.value.backupRightsAttested || !viewState.value.supportsBookBackup) return
        val mediaTypes = viewState.value.libraryMediaActions
            .filterValues { actions -> actions.addToParrot }
            .keys
            .map { bookType -> bookType.value }
        viewModelScope.launch {
            try {
                val localProfileId = userRegistry.getActiveProfileIdOrDefault()
                if (!parrotActive) {
                    updateState { it.copy(showBackupConfirmation = false, backupRightsAttested = false) }
                    return@launch
                }
                recordUploadAttestationIfRequired(localProfileId)
                mediaTypes.forEach { mediaType ->
                    startBookFileUploadUseCase(
                        serverId = PARROT_CLOUD_SERVER_ID,
                        libraryBookId = book.libraryBookId,
                        mediaType = mediaType,
                        localProfileId = localProfileId,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                updateState {
                    it.copy(bookFileTransferError = exception.message ?: "Could not start backup")
                }
            }
            updateState { it.copy(showBackupConfirmation = false, backupRightsAttested = false) }
        }
    }

    private suspend fun recordUploadAttestationIfRequired(localProfileId: String) {
        if (uploadRightsAttestationRepository.requiresReattestation(localProfileId)) {
            uploadRightsAttestationRepository.record(localProfileId)
        }
    }

    private fun cancelBookTransfer(transferId: String) {
        viewModelScope.launch {
            runCatching { cancelBookFileTransferUseCase(transferId) }
                .onFailure { error -> updateState { it.copy(bookFileTransferError = error.message) } }
        }
    }

    private fun retryBookBackup(transferId: String) {
        viewModelScope.launch {
            runCatching { retryBookFileTransferUseCase(transferId) }
                .onFailure { error -> updateState { it.copy(bookFileTransferError = error.message) } }
        }
    }

    private fun replaceCloudBackup() {
        val transferId = viewState.value.replaceBackupConfirmationTransferId ?: return
        val transfer = viewState.value.bookFileTransfers.firstOrNull { item ->
            item.transferId == transferId &&
                item.direction == "upload" &&
                item.state == "failed" &&
                item.lastError == "file_exists"
        } ?: run {
            updateState { it.copy(replaceBackupConfirmationTransferId = null) }
            return
        }
        updateState {
            it.copy(
                replaceBackupConfirmationTransferId = null,
                replacingBackupTransferId = transferId,
                bookFileTransferError = null,
            )
        }
        viewModelScope.launch {
            try {
                bookFileTransferManager.deleteRemoteBackup(
                    serverId = transfer.serverId,
                    libraryBookId = transfer.libraryBookId,
                    mediaType = transfer.mediaType,
                )
                // Retry the persisted upload so its original rights attestation is
                // retained. The delete and retry steps can safely be resumed.
                retryBookFileTransferUseCase(transferId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (error: Exception) {
                updateState {
                    it.copy(
                        bookFileTransferError = (error as? BookFileTransferRejectedException)?.reason
                            ?: "replace_failed",
                    )
                }
            } finally {
                updateState {
                    if (it.replacingBackupTransferId == transferId) {
                        it.copy(replacingBackupTransferId = null)
                    } else {
                        it
                    }
                }
            }
        }
    }

    private fun observeDownloadStates() {
        combine(
            observeDownloadStateUseCase(bookUuid, BookType.EBOOK),
            observeDownloadStateUseCase(bookUuid, BookType.AUDIOBOOK),
            observeDownloadStateUseCase(bookUuid, BookType.READALOUD),
        ) { ebookState, audiobookState, readaloudState ->
            Triple(ebookState, audiobookState, readaloudState)
        }
            .onEach { (ebookState, audiobookState, readaloudState) ->
                val previousState = viewState.value
                trackDownloadStateChange(
                    BookType.EBOOK,
                    previousState.ebookDownloadState,
                    ebookState,
                )
                trackDownloadStateChange(
                    BookType.AUDIOBOOK,
                    previousState.audiobookDownloadState,
                    audiobookState,
                )
                trackDownloadStateChange(
                    BookType.READALOUD,
                    previousState.readaloudDownloadState,
                    readaloudState,
                )
                updateState {
                    it.copy(
                        ebookDownloadState = ebookState,
                        audiobookDownloadState = audiobookState,
                        readaloudDownloadState = readaloudState,
                        dropboxNotice = when {
                            it.book?.serverType == com.retro99.server.api.ServerType.Dropbox && ebookState is DownloadState.Failed ->
                                dropboxNoticeFor(ebookState.error)
                            ebookState is DownloadState.Downloading -> null
                            else -> it.dropboxNotice
                        },
                    ).withCloudTransferStates()
                }
                viewModelScope.launch { refreshDropboxGone() }
            }
            .launchIn(viewModelScope)
    }

    private fun trackDownloadStateChange(
        bookType: BookType,
        previousState: DownloadState,
        newState: DownloadState,
    ) {
        // Only track transitions from Downloading state
        if (previousState !is DownloadState.Downloading) return

        when (newState) {
            is DownloadState.Cached -> {
                analytics.logEvent(
                    BookAnalyticsEvent.BookDownloadCompleted(
                        bookUuid = bookUuid,
                        downloadDurationMs = 0L, // Duration not tracked at this level
                    )
                )
            }

            is DownloadState.Failed -> {
                analytics.logEvent(
                    BookAnalyticsEvent.BookDownloadFailed(
                        bookUuid = bookUuid,
                        errorType = "download_failed",
                    )
                )
            }

            else -> { /* No tracking needed for other transitions */
            }
        }
    }

    private fun toggleDownload(bookType: BookType) {
        val book = viewState.value.book ?: return
        val currentState = when (bookType) {
            BookType.EBOOK -> viewState.value.ebookDownloadState
            BookType.AUDIOBOOK -> viewState.value.audiobookDownloadState
            BookType.READALOUD -> viewState.value.readaloudDownloadState
        }

        // If currently downloading, cancel it
        if (currentState is DownloadState.Downloading) {
            analytics.logEvent(
                BookAnalyticsEvent.BookDownloadCancelled(bookUuid = bookUuid)
            )
            val cloudTransfer = cloudDownloadTransfer(bookType)
            viewModelScope.launch {
                if (cloudTransfer != null) {
                    cancelBookFileTransferUseCase(cloudTransfer.transferId)
                } else {
                    cancelDownloadUseCase(bookUuid, bookType)
                }
            }
            return
        }

        if (book is BookUiModel.LibraryBook) {
            // A library book downloads from Parrot Cloud, never into the reader cache (I6).
            val canDownload = viewState.value.libraryMediaActions[bookType]?.download == true
            if (!canDownload || !bookFileTransferManager.supportsDownload(PARROT_CLOUD_SERVER_ID)) {
                return
            }
            viewModelScope.launch {
                runCatching {
                    startBookFileDownloadUseCase(
                        PARROT_CLOUD_SERVER_ID,
                        book.libraryBookId,
                        bookType.value,
                    )
                }.onFailure { error ->
                    updateState { it.copy(bookFileTransferError = error.message ?: "Could not download book") }
                }
            }
            return
        }

        // Otherwise, start the download
        val filePath = book.filePath(bookType) ?: return

        analytics.logEvent(
            BookAnalyticsEvent.BookDownloadStarted(
                bookUuid = bookUuid,
                bookType = bookType.name.lowercase(),
            )
        )
        viewModelScope.launch {
            downloadMediaUseCase(bookUuid, bookType, filePath, book.title, serverId)
        }
    }

    private fun deleteMediaCache(bookType: BookType) {
        // Sent once the copy is gone, never on the attempt.
        val removed = {
            analytics.logEvent(
                FeatureUsed(
                    feature = FeatureName.OfflineCopy,
                    action = FeatureAction.Removed,
                    screen = AppScreen.BookDetail,
                    mediaType = bookType.value,
                ),
            )
        }
        val detail = viewState.value
        if (bookType !in detail.removableDownloadTypes) return
        val book = detail.book
        val libraryBook = book as? BookUiModel.LibraryBook
        viewModelScope.launch {
            if (libraryBook != null) {
                // Design decision 8, the conditional half: a book kept in two formats is
                // still readable when one goes, and its audio was made from its text, so
                // the folder goes only when nothing readable is left.
                val remaining = libraryBook.mediaResources
                    .filter { resource -> resource.localPath != null && resource.mediaType != bookType.value }
                    .map { resource -> resource.mediaType }
                // RA-42: and its preparation stops before the file goes.
                val remove: suspend () -> Unit = {
                    removeBookFileDownloadUseCase(
                        PARROT_CLOUD_SERVER_ID,
                        libraryBook.libraryBookId,
                        bookType.value,
                    )
                }
                if (preparedAudioGoesWithRemovedDownload(remaining)) {
                    // A throw means the file stayed, so its queued chapters carry on.
                    preparedAudioStorage.deleteWithPreparationStopped(libraryBook.libraryBookId, gone = { true }, delete = remove)
                    // Nothing readable left on the device: its read aloud place goes too (round 3).
                    forgetDownloadedReadAloudPlace(libraryBook.uuid, libraryBook)
                } else {
                    remove()
                }
                removed()
            } else {
                if (deleteMediaCacheUseCase(bookUuid, bookType)) {
                    removed()
                    // A server book's ebook left the device: its read aloud place goes with it (round 3).
                    if (bookType == BookType.EBOOK) forgetDownloadedReadAloudPlace(bookUuid, book)
                }
            }
            // Download state will be updated via the observer
        }
    }

    private suspend fun forgetDownloadedReadAloudPlace(uuid: String, book: BookUiModel?) {
        val source = when (book) {
            is BookUiModel.LibraryBook -> CopySource.Library
            is BookUiModel.StorytellerBook ->
                if (book.serverType == ServerType.Audiobookshelf) CopySource.Audiobookshelf else CopySource.Storyteller
            null -> null
        }
        val copyIds = source?.let { bookLinksRepository.linkedCopyIds(CopyKey(it, uuid)) }.orEmpty() +
            listOfNotNull((book as? BookUiModel.StorytellerBook)?.libraryBookId)
        forgetReadAloudPlace(uuid, copyIds = copyIds)
    }

    private fun cloudDownloadTransfer(bookType: BookType) = viewState.value.bookFileTransfers
        .firstOrNull { transfer ->
            transfer.direction == "download" &&
                transfer.mediaType.equals(bookType.value, ignoreCase = true) &&
                transfer.isActive
        }

    private fun navigateToReader(
        bookType: BookType,
        bookTitle: String,
        linkedResumeResolved: Boolean = false,
    ) {
        onNavigateToReader(
            serverId, bookUuid, bookType, bookTitle, linkedResumeResolved,
            viewState.value.pendingListenMode,
        )
    }

    /**
     * A library book's media type is on the device when it has a device file, and is
     * downloading while a Parrot Cloud download runs. The reader cache isn't asked (I6).
     */
    private fun BookDetailViewState.withCloudTransferStates(): BookDetailViewState {
        val libraryBook = book as? BookUiModel.LibraryBook ?: return this

        fun stateFor(bookType: BookType): DownloadState {
            if (libraryBook.mediaResource(bookType)?.localPath != null) return DownloadState.Cached
            val transfer = bookFileTransfers.firstOrNull { item ->
                item.direction == "download" &&
                    item.mediaType.equals(bookType.value, ignoreCase = true) &&
                    item.isActive
            } ?: return DownloadState.Idle
            return when (transfer.state) {
                "pending" -> DownloadState.Downloading(0f)
                "transferring" -> DownloadState.Downloading(
                    if (transfer.totalBytes > 0) {
                        (transfer.bytesTransferred.toFloat() / transfer.totalBytes).coerceIn(0f, 1f)
                    } else null,
                )
                else -> DownloadState.Downloading(1f)
            }
        }

        return copy(
            ebookDownloadState = stateFor(BookType.EBOOK),
            audiobookDownloadState = stateFor(BookType.AUDIOBOOK),
            readaloudDownloadState = stateFor(BookType.READALOUD),
        )
    }
}

/**
 * RA-42 and design decision 8: a book leaves the device with its prepared audio. Its
 * preparation stops first, so it ends as a cancel and not on a missing file; its queue rows
 * and audio go only after the book, so a failed delete leaves its queue carrying on, and a
 * failure to delete the audio cannot stop the deletion the user asked for.
 */
internal suspend fun <T> deleteWithPreparedAudio(
    storage: PreparedAudioStorage,
    libraryBookId: String,
    delete: suspend () -> AppResult<T>,
): AppResult<T> =
    storage.deleteWithPreparationStopped(libraryBookId, gone = { it.isOk && preparedAudioGoesWithDeletedBook() }, delete = delete)

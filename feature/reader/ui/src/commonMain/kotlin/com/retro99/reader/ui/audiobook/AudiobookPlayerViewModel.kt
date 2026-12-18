package com.retro99.reader.ui.audiobook

import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onSuccess
import com.retro99.base.nowMillis
import com.retro99.base.ui.BaseViewModel
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ReaderOpenTracker
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.api.ProductUsage
import com.retro99.analytics.api.UsageMode
import com.retro99.analytics.api.ContinueReadingOpenOperation
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenOutcome
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenReasonCode
import com.retro99.analytics.api.completeContinueReadingOpen
import com.retro99.analytics.api.continueReadingOpenOperation as createContinueReadingOpenOperation
import com.retro99.analytics.api.diagnosticContext
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.base.network.MobileDataAnswers
import com.retro99.reader.domain.audio.GetAudioTrackDurationsUseCase
import com.retro99.reader.domain.audio.audioTrackFileOrder
import com.retro99.reader.domain.audio.audiobookPlayableSpeed
import com.retro99.reader.domain.audio.audiobookResumeTarget
import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.domain.audio.chooseTrackDurations
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.queue.AudiobookQueue
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.domain.usecase.GetReadingProgressWithConflictUseCase
import com.retro99.reader.domain.usecase.ObserveArrivedPositionUseCase
import com.retro99.reader.domain.usecase.ResolvePositionConflictUseCase
import com.retro99.books.ui.components.conflictSourceName
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.audio.ChapterTimeline
import com.retro99.server.api.positionDeviceName
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.playback.AudioExtrasSettings
import com.retro99.reader.ui.playback.SleepTimer
import com.retro99.reader.ui.reader.ReaderOpenTrace
import com.retro99.reader.ui.reader.sleepTimerLengthBucket
import com.retro99.reader.ui.reader.sleepTimerStarted
import com.retro99.reader.ui.reader.completionOf
import com.retro99.sync.domain.RoutineSyncScheduler
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlin.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided

@KoinViewModel
class AudiobookPlayerViewModel(
    @InjectedParam private val serverId: String,
    @InjectedParam private val bookUuid: String,
    @InjectedParam private val readerOpenTrace: ReaderOpenTrace,
    @InjectedParam private val onClose: () -> Unit,
    @InjectedParam private val startPlaying: Boolean,
    @Provided private val playbackHost: AudiobookPlaybackHost,
    @Provided private val downloads: BookDownloadManager,
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
    @Provided private val saveReadingProgressUseCase: SaveReadingProgressUseCase,
    @Provided private val propagateToLinkedCopiesUseCase: PropagateToLinkedCopiesUseCase,
    @Provided private val syncNowUseCase: SyncNowUseCase,
    @Provided private val getReadingProgressWithConflictUseCase: GetReadingProgressWithConflictUseCase,
    @Provided private val getBookByUuidUseCase: GetBookByUuidUseCase,
    @Provided private val getAudioTrackDurationsUseCase: GetAudioTrackDurationsUseCase,
    @Provided private val analytics: Analytics,
    @Provided private val sleepTimer: SleepTimer,
    @Provided private val productUsage: ProductUsage,
    @Provided private val resolvePositionConflictUseCase: ResolvePositionConflictUseCase,
    @Provided private val observeArrivedPositionUseCase: ObserveArrivedPositionUseCase,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
    @Provided private val audiobookQueue: AudiobookQueue,
    @Provided private val queueRunner: AudiobookQueueRunner,
    @Provided private val audioExtrasSettings: AudioExtrasSettings,
    @Provided private val finishMarks: BookFinishMarksRepository,
    @Provided private val chapterLoader: AudiobookChapterLoader,
) : BaseViewModel<AudiobookPlayerViewState, AudiobookPlayerIntent>(
    AudiobookPlayerViewState(bookUuid = bookUuid)
) {

    private val openTracker = ReaderOpenTracker(analytics, "audiobook", readerOpenTrace.entryPoint ?: "book_detail")

    private var player: AudiobookTrackPlayer? = null
    private var positionUpdateJob: Job? = null
    private var hasRestoredPosition = false

    /** The queue started another book on the player: this screen no longer owns what plays. */
    private var handedOverToQueue = false
    private var pendingAudioFiles: List<String> = emptyList()
    private var loadedBookDetails: BookDomainModel? = null

    /** Streamed tracks (web): a closing tab says nothing, so the place is saved while playing too. */
    private var savesWhilePlaying = false

    /** Each file's length from the server, used until the player's timeline knows them all. */
    private var cachedTrackDurationsMs: List<Long>? = null
    private var continueReadingOpenOperation: ContinueReadingOpenOperation? = createContinueReadingOpenOperation(
        entryPoint = readerOpenTrace.entryPoint,
        mediaType = BookType.AUDIOBOOK.value,
        correlationId = readerOpenTrace.correlationId,
    )
    private var continueReadingOpenResolved = false
    private val routineSyncScheduler = RoutineSyncScheduler(
        scope = viewModelScope,
        nowMillis = ::nowMillis,
        requestSync = { routineSchedule ->
            syncNowUseCase(
                SyncRequest(
                    reason = SyncTriggerReason.ROUTINE_PROGRESS,
                    scope = SyncScope.Books(setOf(bookUuid)),
                    urgency = SyncUrgency.ROUTINE,
                    routineSchedule = routineSchedule,
                ),
            )
        },
    )

    /** The dialog and bars about a position from somewhere else (spec: "Where and when the person sees it"). */
    private val prompt = AudiobookPositionPrompt(
        resolveLocal = resolvePositionConflictUseCase::useLocal,
        resolveRemote = resolvePositionConflictUseCase::useRemote,
        withCurrentGeneration = observeArrivedPositionUseCase::withCurrentGeneration,
        remoteName = "",
        thisDeviceName = "",
        isDecided = { openDecided.isCompleted },
        latestArrival = { observeArrivedPositionUseCase.latestArrival(serverId, bookUuid) },
        currentPlace = { player?.let(::buildProgress) ?: resumeTarget },
    )

    /** Where to start from; set by the open decision, then by the person's answer. */
    private var resumeTarget: PositionDomainModel? = null

    /** A finished book opened to listen again: its mark goes with the first Play, as the queue's start does. */
    private var clearFinishMarkOnPlay = false
    private val openDecided = CompletableDeferred<Unit>()

    /** The saved place has been put on the player (or there was none to put). */
    private var positionRestored = CompletableDeferred<Unit>()
    private val playerStart = Mutex()
    private var playWhenReady = startPlaying
    private var canUseFirstRemotePlace = !startPlaying
    private var showing = true

    init {
        prompt.state.onEach { promptState -> updateState { it.copy(prompt = promptState) } }.launchIn(viewModelScope)
        sleepTimer.state.onEach { timer ->
            updateState {
                it.copy(
                    sleepRemainingMs = timer?.remainingMs,
                    sleepChosenMs = timer?.chosenMs,
                    sleepWarning = timer?.warning == true,
                    sleepFading = timer != null && timer.remainingMs <= SleepTimer.FADE_MS && sleepTimer.fadeOut.value,
                    sleepEndAnnouncement = if (timer != null) false else it.sleepEndAnnouncement,
                    sleepCustomMinutes = sleepTimer.lastCustomMinutes,
                )
            }
        }.launchIn(viewModelScope)
        sleepTimer.expiredBook.onEach { expired ->
            if (expired == bookUuid) updateState { it.copy(sleepEndAnnouncement = true) }
        }.launchIn(viewModelScope)
        queueRunner.advanced.onEach(::onQueueAdvanced).launchIn(viewModelScope)
        showQueue()
        updateState { it.copy(canSkipSilence = playbackHost.supportsSkipSilence, canBoostVolume = playbackHost.supportsVolumeBoost) }
        audioExtrasSettings.state.onEach { extras -> updateState { it.copy(audioExtras = extras) } }.launchIn(viewModelScope)
        loadBookInfoAndAudioFiles()
    }

    /** The queue's books by name, kept up to date; a book that cannot be read is shown by its id. */
    private fun showQueue() {
        val names = mutableMapOf<QueuedAudiobook, QueueRowModel>()
        combine(audiobookQueue.entries, queueRunner.status) { entries, status ->
            entries.map { entry ->
                val row = names[entry] ?: queueRow(entry).also { row -> if (row.title.isNotEmpty()) names[entry] = row }
                row.copy(note = status?.takeIf { it.book == entry }?.hold?.let(::queueNote))
            }
        }.onEach { rows -> updateState { it.copy(queue = rows) } }.launchIn(viewModelScope)
        queueRunner.notices.onEach { notice ->
            if (notice is QueueNotice.Dropped) updateState { it.copy(queueDropped = names[notice.book]?.title.orEmpty()) }
        }.launchIn(viewModelScope)
    }

    private fun queueNote(hold: QueueHold) = when (hold) {
        QueueHold.GettingReady -> QueueRowNote.GettingReady
        QueueHold.NeedsMobileData -> QueueRowNote.NeedsMobileData
        QueueHold.TimedOut -> QueueRowNote.TimedOut
    }

    private suspend fun queueRow(entry: QueuedAudiobook): QueueRowModel {
        val book = try {
            getBookByUuidUseCase(entry.serverId, entry.bookUuid).first().getOrElse { null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return QueueRowModel(entry, book?.title.orEmpty(), book?.authorLine())
    }

    /** This book ended and the queue put the next one on the player: let go of it, the screen follows. */
    private fun onQueueAdvanced(advance: QueueAdvance) {
        if (advance.from.serverId != serverId || advance.from.bookUuid != bookUuid) return
        handedOverToQueue = true
        player?.setListener(null)
        player = null
        stopPositionUpdates()
        updateState { it.copy(advancedTo = advance.to) }
    }

    private fun loadBookInfoAndAudioFiles(retryingDownload: Boolean = false) {
        viewModelScope.launch {
            try {
                val bookResult = getBookByUuidUseCase(serverId, bookUuid).first()
                val book = bookResult.getOrElse { null }
                loadedBookDetails = book
                updateState {
                    it.copy(
                        bookTitle = book?.title ?: "",
                        bookCoverUrl = book?.coverUrl,
                        bookAuthor = book?.authorLine(),
                    )
                }

                cachedTrackDurationsMs = loadCachedTrackDurations(serverId, bookUuid)
                val savedSpeed = try {
                    audiobookPlayableSpeed(readerSettingsRepository.getReaderSettings().first().audiobookSpeed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    1.0f
                }
                updateState { it.copy(trackDurationsMs = cachedTrackDurationsMs, playbackSpeed = savedSpeed) }
                val downloaded = loadAudioFiles(book, retryingDownload)

                if (viewState.value.trackCount > 0 && viewState.value.error == null) {
                    openTracker.complete(ProductOutcome.Succeeded)
                    loadOpenDecision(downloaded).also { showPlace(resumeTarget) }?.totalProgression?.let { progress ->
                        // An audiobook's progress is by time, so a stored word or page count does not apply: the shared 98%.
                        completionOf(progress, null)?.let { productUsage.observeCompletion("$serverId:$bookUuid", it, UsageMode.Audiobook, initial = true) }
                    }
                    completeContinueReadingOpen(ContinueReadingOpenOutcome.Succeeded)
                } else {
                    openTracker.complete(ProductOutcome.Failed, "audio_content_unavailable")
                    completeContinueReadingOpen(
                        outcome = ContinueReadingOpenOutcome.Failed,
                        reasonCode = ContinueReadingOpenReasonCode.AudioContentUnavailable,
                    )
                }

                openDecided.complete(Unit)
                if (playbackHost.playerFor(bookUuid) != null) {
                    reconnectToExistingPlayback()
                    // Already playing: only a rule-2 move is made on open, never a jump otherwise.
                    prompt.state.value.settleBar?.takeIf { it.movedToOther && !it.whileOpen }
                        ?.let { resumeTarget?.let(::seekToPosition) }
                }
                if (player?.hasPlaybackError == true) {
                    resumeTarget = player?.let(::buildProgress)
                    updateState { it.copy(error = AudiobookProblem.Playback, isPlaying = false) }
                    if (playWhenReady) retry()
                } else startIfRequested()
            } catch (cancellation: CancellationException) {
                openTracker.complete(ProductOutcome.Cancelled, "reader_open_cancelled")
                completeContinueReadingOpen(
                    outcome = ContinueReadingOpenOutcome.Cancelled,
                    reasonCode = ContinueReadingOpenReasonCode.ReaderOpenCancelled,
                )
                throw cancellation
            } catch (error: Exception) {
                openTracker.complete(ProductOutcome.Failed, "audio_content_unavailable")
                val operation = continueReadingOpenOperation
                completeContinueReadingOpen(
                    outcome = ContinueReadingOpenOutcome.Failed,
                    reasonCode = ContinueReadingOpenReasonCode.AudioContentUnavailable,
                )
                if (operation != null) {
                    analytics.logException(
                        error,
                        operation.diagnosticContext(
                            screen = "reader",
                            stage = "initialization",
                            outcome = "failed",
                            reasonCode = ContinueReadingOpenReasonCode.AudioContentUnavailable.value,
                        ),
                    )
                }
                updateState { it.copy(error = AudiobookProblem.Playback, isLoading = false) }
            } finally {
                openDecided.complete(Unit)
            }
        }
    }

    private fun completeContinueReadingOpen(
        outcome: ContinueReadingOpenOutcome,
        reasonCode: ContinueReadingOpenReasonCode? = null,
    ) {
        val operation = continueReadingOpenOperation ?: return
        if (continueReadingOpenResolved) return
        analytics.completeContinueReadingOpen(operation, outcome, reasonCode)
        continueReadingOpenResolved = true
    }

    private fun reconnectToExistingPlayback() {
        val servicePlayer = playbackHost.playerFor(bookUuid) ?: return
        player = servicePlayer
        attachPlayerListener()

        updateState {
            it.copy(
                isLoading = false,
                isPlaying = servicePlayer.isPlaying,
                totalDurationMs = servicePlayer.currentTrackDurationMs,
                currentPositionMs = servicePlayer.currentPositionMs,
                currentTrackIndex = servicePlayer.currentTrackIndex,
                trackCount = servicePlayer.trackCount,
                isBuffering = servicePlayer.isBuffering,
                playbackSpeed = servicePlayer.speed,
                trackDurationsMs = trackDurations(servicePlayer, cachedTrackDurationsMs) ?: it.trackDurationsMs,
            )
        }

        hasRestoredPosition = true
        positionRestored.complete(Unit)
        publishChapters()

        playbackHost.updateNowPlayingBookInfo(
            bookUuid = bookUuid,
            bookTitle = viewState.value.bookTitle,
            coverUrl = viewState.value.bookCoverUrl,
            author = viewState.value.bookAuthor,
        )

        startPositionUpdates()
    }

    private suspend fun loadAudioFiles(book: BookDomainModel?, retryingDownload: Boolean = false): Boolean {
        playbackHost.streamTracks(serverId, book)?.let { streamed ->
            val urls = streamed.getOrElse {
                updateState { it.copy(error = AudiobookProblem.StreamUnavailable, isLoading = false) }
                return false
            }
            if (urls.isEmpty()) {
                updateState { it.copy(error = AudiobookProblem.MissingFiles, isLoading = false) }
                return false
            }
            pendingAudioFiles = urls
            savesWhilePlaying = true
            val titles = streamedTrackTitles(urls.size)
            updateState { it.copy(trackTitles = titles, trackCount = urls.size, isLoading = false) }
            loadChapters(book, urls, titles)
            return false
        }
        suspend fun cachedPath() = readerSettingsRepository.prepareEbook(bookUuid, "", BookType.AUDIOBOOK).getOrElse { null }
        val serverBook = book as? BookDomainModel.StorytellerBook
        val filePath = serverBook?.audiobook?.filepath
        val hasDataPermission = !playbackHost.isMetered() ||
            MobileDataAnswers.Session.isAccepted(MobileDataAnswers.AUDIOBOOK_DOWNLOAD_KIND)
        val folder = audiobookFolder(book, ::cachedPath) ?: if (
            retryingDownload && serverBook != null && filePath != null && hasDataPermission &&
            fetchForQueue(downloads, bookUuid, filePath, serverBook.title, serverId)
        ) cachedPath() else null
        if (folder == null) {
            updateState { it.copy(error = if (book is BookDomainModel.StorytellerBook) AudiobookProblem.DownloadUnavailable else AudiobookProblem.MissingFiles, isLoading = false) }
            return false
        }

        val trackFiles = playbackHost.listTrackFiles(folder)
        if (trackFiles == null) {
            updateState { it.copy(error = AudiobookProblem.MissingFiles, isLoading = false) }
            return false
        }

        // Files are named by their 1-based index; number order keeps file 100 after file 99.
        val audioFiles = trackFiles.sortedWith(compareBy<String, String>(audioTrackFileOrder) { path -> path.fileName() })

        if (audioFiles.isEmpty()) {
            updateState { it.copy(error = AudiobookProblem.MissingFiles, isLoading = false) }
            return false
        }

        pendingAudioFiles = audioFiles

        val trackTitles = audioFiles.map { path -> trackTitleFromFileName(path.fileName()) }

        updateState {
            it.copy(
                trackTitles = trackTitles,
                trackCount = audioFiles.size,
                isLoading = false,
            )
        }
        loadChapters(book, audioFiles, trackTitles)
        return true
    }

    /** The book's chapters, found while the screen shows its files: they take the files' place once they are here. */
    private fun loadChapters(book: BookDomainModel?, files: List<String>, titles: List<String>) {
        viewModelScope.launch {
            val chapters = chapterLoader.load(book, serverId, bookUuid, files, titles, cachedTrackDurationsMs)
            if (chapters.isEmpty()) return@launch
            updateState { it.copy(chapters = chapters) }
            publishChapters()
        }
    }

    /** The chapters in effect now (null: the files), as the chapter view and its buttons both take them. */
    private fun activeTimeline(): ChapterTimeline? {
        val s = viewState.value
        val p = player
        return activeChapterTimeline(
            s.chapters,
            s.trackDurationsMs,
            s.trackCount,
            p?.currentTrackIndex ?: s.currentTrackIndex,
            p?.currentPositionMs ?: s.currentPositionMs,
        )
    }

    /** Hands the chapters (or their absence) to the player, for the lock screen. */
    private fun publishChapters() {
        player?.setChapters(activeTimeline(), viewState.value.bookTitle, viewState.value.bookAuthor)
    }

    // Quick taps before the player exists share one start, so the service's player is set up once.
    private suspend fun ensureServiceAndPlayer(): AudiobookTrackPlayer? = playerStart.withLock { startServiceAndPlayer() }

    private suspend fun startServiceAndPlayer(): AudiobookTrackPlayer? {
        player?.let { return it }

        if (pendingAudioFiles.isEmpty()) {
            updateState { it.copy(isLoading = true) }
            return null
        }

        playbackHost.playerFor(bookUuid)?.let { servicePlayer ->
            player = servicePlayer
            attachPlayerListener()
            return servicePlayer
        }

        // Play never waits on or refuses over the notification permission; the ask runs alongside (RA-27).
        viewModelScope.launch { playbackHost.ensurePermission() }

        saveOtherBookProgressIfNeeded()

        val servicePlayer = playbackHost.start().getOrElse {
            updateState { it.copy(error = AudiobookProblem.Playback, isLoading = false) }
            return null
        }

        player = servicePlayer
        attachPlayerListener()

        servicePlayer.setTracks(pendingAudioFiles)
        servicePlayer.setSpeed(viewState.value.playbackSpeed)

        playbackHost.setCurrentBook(
            serverId = serverId,
            bookUuid = bookUuid,
            bookTitle = viewState.value.bookTitle,
            coverUrl = viewState.value.bookCoverUrl,
            author = viewState.value.bookAuthor,
        )

        servicePlayer.prepare()
        publishChapters()

        return servicePlayer
    }

    private suspend fun saveOtherBookProgressIfNeeded() {
        val currentBook = playbackHost.currentBook ?: return
        if (currentBook.bookUuid == bookUuid) return

        val p = playbackHost.currentPlayer() ?: return

        val cachedDurations = loadCachedTrackDurations(currentBook.serverId, currentBook.bookUuid)
        val progress = buildProgressFor(
            p = p,
            bookUuid = currentBook.bookUuid,
            serverId = currentBook.serverId,
            cachedDurationsMs = cachedDurations,
        )
        withContext(NonCancellable) {
            try {
                saveReadingProgressUseCase(progress)
            } catch (e: Exception) {
                Logger.e(e) { "Failed to save other book audiobook progress" }
            }
        }
    }

    private fun attachPlayerListener() {
        val p = player ?: return
        playbackHost.saveWhileClosed(null)

        p.setListener(object : AudiobookTrackPlayer.Listener {
            override fun onReady() {
                updateState {
                    it.copy(
                        isLoading = false,
                        totalDurationMs = p.currentTrackDurationMs,
                        trackCount = p.trackCount,
                        trackDurationsMs = trackDurations(p, cachedTrackDurationsMs) ?: it.trackDurationsMs,
                    )
                }
                publishChapters()
                if (!hasRestoredPosition) {
                    hasRestoredPosition = true
                    restoreProgress()
                }
            }

            override fun onBufferingChanged(isBuffering: Boolean) {
                updateState { it.copy(isBuffering = isBuffering) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateState { it.copy(isPlaying = isPlaying, autoplayBlocked = !isPlaying && it.autoplayBlocked, sleepEndAnnouncement = !isPlaying && it.sleepEndAnnouncement) }
                if (isPlaying) {
                    startPositionUpdates()
                    if (clearFinishMarkOnPlay) {
                        clearFinishMarkOnPlay = false
                        viewModelScope.launch { runCatching { finishMarks.mark(listOf(bookUuid), finished = false) } }
                    }
                } else {
                    stopPositionUpdates()
                    // Pausing ends a listening stretch: move the other linked copies here too.
                    player?.let(::buildProgress)?.let { progress ->
                        if (prompt.shouldSave(progress)) persistProgress(progress)
                        if (prompt.shouldPropagate(progress)) viewModelScope.launch(NonCancellable) { propagateToLinkedCopies(progress) }
                    }
                }
            }

            override fun onTrackChanged(trackIndex: Int) {
                showPlayerPlace(p, trackIndex)
                if (positionRestored.isCompleted && viewState.value.error == null) saveProgress()
            }

            override fun onAutoplayBlocked() {
                updateState { it.copy(autoplayBlocked = true, isLoading = false, isBuffering = false) }
            }

            override fun onError(message: String?) {
                positionRestored.complete(Unit)
                if (hasRestoredPosition) resumeTarget = buildProgress(p)
                stopPositionUpdates()
                updateState { it.copy(error = AudiobookProblem.Playback, isLoading = false, isPlaying = false, isBuffering = false) }
            }
        })
    }

    private fun restoreProgress() {
        viewModelScope.launch {
            try {
                val totalDuration = player?.currentTrackDurationMs ?: return@launch
                if (totalDuration <= 0) return@launch

                openDecided.await()
                seekToPosition(resumeTarget ?: return@launch)
            } catch (e: Exception) {
                Logger.w(e) { "Failed to restore audiobook progress" }
            } finally {
                positionRestored.complete(Unit)
            }
        }
    }

    /**
     * [action] on the player. A screen opened without an active session has no player until it is needed: it is started here and put at the saved place first, so a
     * track tap, Previous or Next does what it says instead of nothing (N3). Until the saved place
     * is restored every action waits, in order, so the restore never seeks over a tap.
     */
    private fun withPlayer(action: (AudiobookTrackPlayer) -> Unit) {
        canUseFirstRemotePlace = false
        player?.takeIf { positionRestored.isCompleted }?.let { return action(it) }
        viewModelScope.launch {
            openDecided.await()
            if (!showing) return@launch
            ensureServiceAndPlayer() ?: return@launch
            positionRestored.await()
            player?.let(action)
        }
    }

    /** Show the track, its position and its clock together after a seek or a track transition. */
    private fun showPlayerPlace(p: AudiobookTrackPlayer, trackIndex: Int = p.currentTrackIndex) {
        updateState {
            it.copy(
                currentTrackIndex = trackIndex,
                currentPositionMs = p.currentPositionMs,
                totalDurationMs = p.currentTrackDurationMs.takeIf { duration -> duration > 0 }
                    ?: it.trackDurationsMs?.getOrNull(trackIndex)
                    ?: 0L,
            )
        }
    }

    /** Puts the player at [position]: the book time when the files' lengths are known, else the saved file and offset. */
    private fun seekToPosition(position: PositionDomainModel) {
        val p = player ?: return
        val target = audiobookResumeTarget(
            saved = position,
            trackDurationsMs = trackDurations(p, cachedTrackDurationsMs),
            trackCount = p.trackCount,
        ) ?: return
        val (trackIndex, offsetMs) = target
        p.restoreTo(trackIndex, offsetMs)
        updateState { state -> state.copy(currentTrackIndex = trackIndex, currentPositionMs = offsetMs) }
    }

    /**
     * What opening the book calls for: the dialog on Ask, a bar on keep-this and move-to-other. Where the
     * player starts is returned by the prompt; playback never starts or jumps because of it.
     */
    private var earlyPlace: PositionDomainModel? = null

    private suspend fun loadOpenDecision(downloaded: Boolean): PositionDomainModel? = try {
        if (!downloaded) syncBeforeStreaming()
        prompt.names(conflictSourceName(serverId, serverRegistry), installationDeviceIdentity.positionDeviceName())
        val sync = if (downloaded) suspend {
            openDecided.await()
            Logger.d(tag = "BookOpenSync") { "Audiobook opened with saved position; starting background sync" }
            syncNowUseCase.forBookOpen(bookUuid)
            Unit
        } else null
        val finishMark = finishMarks.observe(bookUuid).first()
        // Subscribe before reading the initial decision to keep later arrivals visible in the player.
        observeArrivedPositionUseCase(serverId, bookUuid, afterInitialPositions = sync)
            .onEach { arrived ->
                if (downloaded) openDecided.await()
                if (downloaded && canAdoptFirstRemotePlace()) {
                    val plan = openStartPlan(arrived, finishMarks.observe(bookUuid).first())
                    if (canAdoptFirstRemotePlace()) {
                        canUseFirstRemotePlace = false
                        prompt.restored(arrived)
                        resumeTarget = plan.resumeFrom
                        clearFinishMarkOnPlay = plan.clearFinishMark
                        showPlace(resumeTarget)
                        return@onEach
                    }
                }
                prompt.arrived(player?.let(::buildProgress) ?: resumeTarget, arrived)
            }
            .launchIn(viewModelScope)
        val progress = if (downloaded) getReadingProgressWithConflictUseCase.downloaded(serverId, bookUuid)
        else getReadingProgressWithConflictUseCase(serverId, bookUuid)
        // A failed read is not "nothing saved": it keeps the early place (QA-BUG-0417).
        val result = progress.getOrElse { error("The saved place could not be read") }
        // The place shown to the person stays the saved one for the completion check; a finished book plays from its start.
        prompt.open(result).also { target ->
            if (target != null) canUseFirstRemotePlace = false
            val plan = openStartPlan(target, finishMark)
            resumeTarget = plan.resumeFrom
            clearFinishMarkOnPlay = plan.clearFinishMark
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        resumeTarget = resumeAfterOpenRead(readFailed = true, decided = null, early = earlyPlace)
        null
    }

    private fun canAdoptFirstRemotePlace(): Boolean =
        canUseFirstRemotePlace && showing && player == null && !playWhenReady

    private suspend fun syncBeforeStreaming() {
        try {
            withTimeoutOrNull(EARLY_PLACE_TIMEOUT_MS) { getReadingProgressWithConflictUseCase(serverId, bookUuid).getOrElse { null } }
                .localPlace()
                ?.let { openStartPlan(it, finishMarks.observe(bookUuid).first()).resumeFrom }
                ?.let { early -> earlyPlace = early; showPlace(early) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The final decision below still reads the stored place.
        }
        try {
            syncNowUseCase.forBookOpen(bookUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An unavailable sync destination does not prevent playback.
        }
    }

    private fun choosePosition(useLocal: Boolean, shown: PositionSettleUi? = null) {
        viewModelScope.launch {
            val chosen = prompt.choose(useLocal, shown) ?: return@launch
            if (!showing) return@launch
            resumeTarget = chosen
            if (hasRestoredPosition) seekToPosition(chosen) else showPlace(chosen)
            startIfRequested()
        }
    }

    private fun startIfRequested() {
        if (!showing || !playWhenReady || viewState.value.error != null || prompt.state.value.conflict != null) return
        playWhenReady = false
        withPlayer { if (showing && viewState.value.error == null && !it.isPlaying) it.play() }
    }

    private fun retry() {
        val state = viewState.value
        if (state.error == null) return
        updateState { it.copy(error = null, isLoading = true) }
        playWhenReady = true
        val current = player
        if (current == null || pendingAudioFiles.isEmpty()) {
            loadBookInfoAndAudioFiles(retryingDownload = state.error == AudiobookProblem.DownloadUnavailable)
            return
        }
        viewModelScope.launch {
            if (savesWhilePlaying) {
                loadAudioFiles(loadedBookDetails)
                if (viewState.value.error != null || !showing) return@launch
            }
            hasRestoredPosition = false
            positionRestored = CompletableDeferred()
            current.setTracks(pendingAudioFiles)
            current.prepare()
            publishChapters()
            startIfRequested()
        }
    }

    /** Before the player exists (Play starts it): shows the file and time Play will start from. */
    private fun showPlace(position: PositionDomainModel?) {
        val trackCount = viewState.value.trackCount
        val durations = cachedTrackDurationsMs?.takeIf { lengths -> lengths.size == trackCount }
        val (trackIndex, offsetMs) = placeToShow(position, durations, trackCount)
        updateState { state ->
            state.copy(
                currentTrackIndex = trackIndex,
                currentPositionMs = offsetMs,
                totalDurationMs = durations?.getOrNull(trackIndex) ?: state.totalDurationMs,
            )
        }
    }

    private fun startPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = viewModelScope.launch {
            var tick = 0
            while (true) {
                val p = player ?: break
                val position = p.currentPositionMs
                updateState { it.copy(currentPositionMs = position) }
                // Only while playing: a reconnect to a paused player runs this loop too. Pausing saves once (onIsPlayingChanged).
                if (savesWhilePlaying && p.isPlaying && ++tick % SAVE_WHILE_PLAYING_TICKS == 0) saveProgress()
                delay(POSITION_UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    private fun saveProgress() {
        val p = player ?: return

        saveProgress(buildProgress(p))
    }

    private fun buildProgress(p: AudiobookTrackPlayer): PositionDomainModel =
        buildProgressFor(p, bookUuid, serverId, cachedTrackDurationsMs)

    /**
     * The file offset and index (to resume exactly) plus the book-level time, length and
     * progress, which stay null while the files' lengths aren't known.
     */
    private fun buildProgressFor(
        p: AudiobookTrackPlayer,
        bookUuid: String,
        serverId: String,
        cachedDurationsMs: List<Long>?,
    ): PositionDomainModel = buildAudiobookPosition(
        bookUuid = bookUuid,
        serverId = serverId,
        trackIndex = p.currentTrackIndex,
        offsetMs = p.currentPositionMs,
        trackCount = p.trackCount,
        trackDurationsMs = trackDurations(p, cachedDurationsMs),
        timestamp = nowMillis(),
    )

    private fun trackDurations(p: AudiobookTrackPlayer, cachedDurationsMs: List<Long>?): List<Long>? =
        chooseTrackDurations(p.trackDurationsMs(), cachedDurationsMs, p.trackCount)

    private suspend fun loadCachedTrackDurations(serverId: String, bookUuid: String): List<Long>? =
        try {
            getAudioTrackDurationsUseCase(serverId, bookUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "Failed to read the audiobook's file lengths" }
            null
        }

    private fun saveProgress(progress: PositionDomainModel) {
        if (prompt.shouldSave(progress)) persistProgress(progress)
    }

    private fun persistProgress(progress: PositionDomainModel) {
        progress.totalProgression?.let { completionOf(it, null) }?.let { productUsage.observeCompletion("$serverId:$bookUuid", it, UsageMode.Audiobook) }
        viewModelScope.launch(NonCancellable) {
            try {
                saveReadingProgressUseCase(progress)
                    .onSuccess { routineSyncScheduler.markDirty() }
            } catch (e: Exception) {
                Logger.w(e) { "Failed to save audiobook progress" }
            }
        }
    }

    private fun withPlayerNavigation(action: (AudiobookTrackPlayer) -> Unit) = withPlayer { p ->
        if (isWebPlatform()) prompt.dismissBar()
        action(p)
    }

    override fun onIntent(intent: AudiobookPlayerIntent) {
        when (intent) {
            is AudiobookPlayerIntent.StartSleepTimer -> {
                analytics.logEvent(sleepTimerStarted(sleepTimerLengthBucket(intent.durationMs)))
                sleepTimer.start(intent.durationMs)
            }
            is AudiobookPlayerIntent.StartCustomSleepTimer -> {
                analytics.logEvent(sleepTimerStarted(sleepTimerLengthBucket(intent.minutes * SleepTimer.MS_PER_MINUTE)))
                sleepTimer.startCustom(intent.minutes)
            }
            AudiobookPlayerIntent.ExtendSleepTimer -> sleepTimer.extend(AUDIOBOOK_SLEEP_EXTEND_MINUTES * SleepTimer.MS_PER_MINUTE)
            AudiobookPlayerIntent.CancelSleepTimer -> {
                analytics.logEvent(FeatureUsed(FeatureName.SleepTimer, FeatureAction.Cancelled, AppScreen.Reader))
                sleepTimer.cancel()
            }
            AudiobookPlayerIntent.DismissSleepTimerWarning -> sleepTimer.dismissWarning()
            AudiobookPlayerIntent.Retry -> retry()
            AudiobookPlayerIntent.PlayPauseClicked -> {
                val p = player
                if (p != null) {
                    if (p.isPlaying) {
                        p.pause()
                    } else {
                        p.play()
                    }
                } else {
                    playWhenReady = true
                    startIfRequested()
                }
            }

            AudiobookPlayerIntent.SkipForwardClicked -> withPlayerNavigation { p ->
                p.seekForward()
                showPlayerPlace(p)
            }

            AudiobookPlayerIntent.SkipBackwardClicked -> withPlayerNavigation { p ->
                p.seekBack()
                showPlayerPlace(p)
            }

            // With chapters the chapter is the step (the files' Next and Previous otherwise).
            AudiobookPlayerIntent.NextTrackClicked -> withPlayerNavigation { p ->
                val chapters = activeTimeline()
                if (chapters == null) p.seekToNextTrack()
                else chapters.next(p.currentTrackIndex, p.currentPositionMs)?.let { (track, offset) -> p.seekTo(track, offset) }
                showPlayerPlace(p)
            }

            AudiobookPlayerIntent.PreviousTrackClicked -> withPlayerNavigation { p ->
                val chapters = activeTimeline()
                if (chapters != null) {
                    chapters.previous(p.currentTrackIndex, p.currentPositionMs, TRACK_RESET_THRESHOLD_MS)?.let { (track, offset) -> p.seekTo(track, offset) }
                } else if (p.currentPositionMs > TRACK_RESET_THRESHOLD_MS) {
                    p.seekTo(0)
                } else {
                    p.seekToPreviousTrack()
                }
                showPlayerPlace(p)
            }

            is AudiobookPlayerIntent.SeekTo -> withPlayerNavigation { p ->
                p.seekTo(intent.positionMs)
                showPlayerPlace(p)
                saveProgress()
            }

            // The chapter bar: the position is within the chapter the drag began in, whatever plays now.
            is AudiobookPlayerIntent.SeekInChapter -> {
                val p = player
                val target = activeTimeline()?.placeWithin(intent.chapterIndex, intent.positionMs)
                if (p != null && target != null) {
                    if (isWebPlatform()) prompt.dismissBar()
                    p.seekTo(target.first, target.second)
                    showPlayerPlace(p)
                }
            }

            // As Android always did: a tapped track plays from its start; a tapped chapter likewise.
            is AudiobookPlayerIntent.SelectTrack -> withPlayerNavigation { p ->
                val chapters = activeTimeline()
                if (chapters != null) {
                    chapters.startOf(intent.trackIndex)?.let { (track, offset) ->
                        p.seekTo(track, offset)
                        showPlayerPlace(p)
                        p.play()
                    }
                } else if (intent.trackIndex in 0 until p.trackCount) {
                    p.seekTo(intent.trackIndex, 0)
                    p.play()
                }
            }

            AudiobookPlayerIntent.UseLocalPosition -> choosePosition(useLocal = true)
            AudiobookPlayerIntent.UseRemotePosition -> choosePosition(useLocal = false)
            is AudiobookPlayerIntent.ChooseSettlePosition -> choosePosition(intent.shown.movedToOther, intent.shown)
            is AudiobookPlayerIntent.DismissSettleBar -> prompt.dismissBar(intent.shown)
            is AudiobookPlayerIntent.QueueMove -> audiobookQueue.move(intent.from, intent.to)
            is AudiobookPlayerIntent.QueueRemove -> audiobookQueue.remove(intent.book)
            AudiobookPlayerIntent.QueueClear -> audiobookQueue.clear()
            is AudiobookPlayerIntent.QueueAllowMobileData -> queueRunner.allowMobileData(intent.book)
            AudiobookPlayerIntent.QueueNoticeSeen -> updateState { it.copy(queueDropped = null) }

            is AudiobookPlayerIntent.AudioExtrasChanged -> {
                val extras = intent.extras
                val before = audioExtrasSettings.state.value
                if (extras.skipSilence != before.skipSilence) audioExtrasSettings.setSkipSilence(extras.skipSilence)
                if (extras.volumeBoostDb != before.volumeBoostDb) audioExtrasSettings.setVolumeBoostDb(extras.volumeBoostDb)
                if (extras.smartRewind != before.smartRewind) audioExtrasSettings.setSmartRewind(extras.smartRewind)
            }

            is AudiobookPlayerIntent.PlaybackSpeedChanged -> {
                player?.setSpeed(intent.speed)
                updateState { it.copy(playbackSpeed = intent.speed) }
                viewModelScope.launch {
                    try {
                        val settings = readerSettingsRepository.getReaderSettings().first()
                        readerSettingsRepository.saveReaderSettings(settings.copy(audiobookSpeed = intent.speed))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(e) { "Failed to save the audiobook speed" }
                    }
                }
            }
        }
    }

    fun close(navigate: () -> Unit = onClose) {
        if (!showing) return
        showing = false
        openTracker.complete(ProductOutcome.Cancelled, "closed_before_content")
        completeContinueReadingOpen(
            outcome = ContinueReadingOpenOutcome.Cancelled,
            reasonCode = ContinueReadingOpenReasonCode.ClosedBeforeContent,
        )
        if (handedOverToQueue) {
            routineSyncScheduler.close()
            navigate()
            return
        }
        val p = player
        val finalProgress = p?.takeIf { hasRestoredPosition && viewState.value.error == null }?.let(::buildProgress)
        val toSave = finalProgress?.takeIf { prompt.shouldSave(it) }
        val toPropagate = finalProgress?.takeIf { prompt.shouldPropagate(it) }
        viewModelScope.launch(NonCancellable) {
            toSave?.let { saveProgressAndWait(it) }
            toPropagate?.let { propagateToLinkedCopies(it) }
            routineSyncScheduler.close()
            syncNowUseCase(
                SyncRequest(
                    reason = SyncTriggerReason.READER_CHECKPOINT,
                    scope = SyncScope.Books(setOf(bookUuid)),
                    urgency = SyncUrgency.URGENT,
                ),
            )
        }

        if (playbackHost.playerFor(bookUuid) != null) {
            playbackHost.saveWhileClosed(::saveAfterClose)
        }

        p?.setListener(null)
        player = null
        stopPositionUpdates()

        navigate()
    }

    override fun onCleared() {
        openTracker.complete(ProductOutcome.Cancelled, "reader_cleared")
        routineSyncScheduler.close()
        super.onCleared()
        stopPositionUpdates()
        // The queue's book plays on: the player is not this screen's to release or save for.
        if (handedOverToQueue) return
        player?.setListener(null)

        if (player != null && playbackHost.playerFor(bookUuid) != null) {
            playbackHost.saveWhileClosed(::saveAfterClose)
        }
        player = null
    }

    /** The place reached after the screen closed, saved as close() saves it. */
    private suspend fun saveAfterClose(p: AudiobookTrackPlayer) {
        val progress = buildProgress(p)
        if (!prompt.shouldSave(progress)) return
        withContext(NonCancellable) {
            saveProgressAndWait(progress)
            if (prompt.shouldPropagate(progress)) propagateToLinkedCopies(progress)
            syncNowUseCase(
                SyncRequest(
                    reason = SyncTriggerReason.READER_CHECKPOINT,
                    scope = SyncScope.Books(setOf(bookUuid)),
                    urgency = SyncUrgency.URGENT,
                ),
            )
        }
    }

    /** Never blocks or fails playback (P5). */
    private suspend fun propagateToLinkedCopies(progress: PositionDomainModel) {
        try {
            propagateToLinkedCopiesUseCase(
                serverId = progress.serverId,
                bookUuid = progress.bookUuid,
                position = progress.copy(observedAt = Clock.System.now().toString()),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "Failed to update linked copies" }
        }
    }

    private suspend fun saveProgressAndWait(progress: PositionDomainModel) {
        try {
            saveReadingProgressUseCase(progress)
        } catch (e: Exception) {
            Logger.w(e) { "Failed to save final audiobook progress" }
        }
    }

    private fun String.fileName(): String = substringAfterLast('/')

    companion object {
        /** The early look at the saved place gives up after this: the decision shows it anyway. */
        private const val EARLY_PLACE_TIMEOUT_MS = 1_500L
        private const val POSITION_UPDATE_INTERVAL_MS = 500L
        private const val TRACK_RESET_THRESHOLD_MS = 3_000L
        private const val SAVE_WHILE_PLAYING_TICKS = 20 // 10 s
    }
}

/** A library audiobook plays from its own folder; any other book from the reader's download cache. */
internal suspend fun audiobookFolder(book: BookDomainModel?, cachedPath: suspend () -> String?): String? =
    (book as? BookDomainModel.LibraryBook)?.deviceFilePath(BookType.AUDIOBOOK) ?: cachedPath()

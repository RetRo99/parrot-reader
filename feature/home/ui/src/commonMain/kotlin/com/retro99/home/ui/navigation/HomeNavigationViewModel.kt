package com.retro99.home.ui.navigation

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ContinueReadingEntryPoint
import com.retro99.analytics.api.ContinueReadingMediaType
import com.retro99.analytics.api.ContinueReadingOpenOperation
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.NavigationAnalyticsEvent
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenOutcome
import com.retro99.analytics.api.NavigationAnalyticsEvent.ContinueReadingOpenReasonCode
import com.retro99.analytics.api.beginContinueReadingOpen
import com.retro99.analytics.api.completeContinueReadingOpen
import com.retro99.base.ui.BaseViewModel
import com.github.michaelbull.result.getOrElse
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.home.ui.deeplink.DeepLinkDestination
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.GetUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.ObserveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.usecase.ClearCurrentlyReadingUseCase
import com.retro99.reader.domain.usecase.GetCurrentlyReadingUseCase
import com.retro99.reader.domain.usecase.ObserveCurrentlyReadingUseCase
import com.retro99.reader.domain.usecase.PrepareEbookUseCase
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.usecase.ObserveCloudAuthStateUseCase
import com.retro99.reader.ui.playback.NowPlayingProvider
import com.retro99.reader.ui.reader.ListenTrouble
import com.retro99.reader.ui.reader.listensWithoutReader
import com.retro99.reader.ui.reader.ListeningStopped
import com.retro99.reader.ui.playback.stopForServer
import com.retro99.user.api.UserRegistry
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.retro99.books.domain.DeviceLibraryRepository
import com.retro99.books.domain.copy.LibraryCopyFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import androidx.lifecycle.ViewModelStoreOwner
import com.retro99.catalogue.domain.CatalogueAcquisitionManager
import com.retro99.catalogue.domain.CatalogueAddition
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Provided

/**
 * ViewModel for Home screen that handles non-navigation UI concerns.
 *
 * Navigation state is now managed by [HomeNavigationStateHolder] in the composable layer
 * using Nav3's [rememberNavBackStack] for automatic persistence across process death.
 *
 * This ViewModel handles:
 * - Currently reading book state
 * - Bubble position persistence
 * - Deep link navigation requests (emitted as [HomeNavigationEvent])
 * - "Open last book on launch" feature (emitted as [HomeNavigationEvent])
 * - Analytics for tab switches
 */
@KoinViewModel
class HomeNavigationViewModel(
    deepLinkHandler: DeepLinkHandler,
    @Provided val analytics: Analytics,
    @Provided private val getCurrentlyReadingUseCase: GetCurrentlyReadingUseCase,
    @Provided private val observeCurrentlyReadingUseCase: ObserveCurrentlyReadingUseCase,
    @Provided private val clearCurrentlyReadingUseCase: ClearCurrentlyReadingUseCase,
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val getUserPreferenceUseCase: GetUserPreferenceUseCase,
    @Provided private val observeUserPreferenceUseCase: ObserveUserPreferenceUseCase,
    @Provided private val saveUserPreferenceUseCase: SaveUserPreferenceUseCase,
    @Provided private val nowPlayingProvider: NowPlayingProvider,
    @Provided private val prepareEbookUseCase: PrepareEbookUseCase,
    @Provided private val getBookByUuidUseCase: GetBookByUuidUseCase,
    @Provided private val observeCloudAuthState: ObserveCloudAuthStateUseCase,
    @Provided private val deviceLibrary: DeviceLibraryRepository,
    @Provided private val libraryFiles: LibraryCopyFiles,
    @Provided private val acquisitionManager: CatalogueAcquisitionManager,
    private val listenReading: ListenReadingService,
) : BaseViewModel<HomeUiState, HomeNavigationIntent>(
    HomeUiState(),
) {

    private val _navigationEvents = MutableSharedFlow<HomeNavigationEvent>(replay = 1, extraBufferCapacity = 1)

    internal val ordinaryLibraryOwner: ViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
    private val pendingAdditions = MutableStateFlow<List<CatalogueAddition>>(emptyList())
    internal val catalogueAdditions: StateFlow<List<CatalogueAddition>> = pendingAdditions
    internal fun editionsSeen(ids: List<String>) = pendingAdditions.update { pending -> pending.filterNot { it.libraryBookId in ids } }

    private val logger = Logger.withTag("HomeNavigationViewModel")
    private var hasCheckedOpenLastBookOnLaunch = false
    private var failedBubblePosition: BubblePositionModel? = null
    private var pendingAudiobookStart: HomeDestination.Reader? = null

    internal fun onNavigationApplied(event: HomeNavigationEvent, destination: HomeDestination?) {
        pendingAudiobookStart = if (event is HomeNavigationEvent.NavigateTo && event.startAudiobook) {
            destination as? HomeDestination.Reader
        } else null
    }

    internal fun consumeAudiobookStart(destination: HomeDestination.Reader): Boolean {
        if (pendingAudiobookStart != destination) return false
        pendingAudiobookStart = null
        return true
    }

    /** Stops an active media session only when it belongs to the server being logged out. */
    fun stopPlaybackForServer(serverId: String, operationContext: DiagnosticContext) {
        val stopped = try {
            nowPlayingProvider.stopForServer(serverId) {
                analytics.logBreadcrumb(
                    operationContext.copy(stage = "playback_stop", outcome = "started"),
                )
            }
        } catch (error: Exception) {
            analytics.logBreadcrumb(
                operationContext.copy(
                    stage = "playback_stop",
                    outcome = "failed",
                    reasonCode = "playback_stop_failed",
                ),
            )
            throw error
        }

        if (stopped) {
            analytics.logBreadcrumb(
                operationContext.copy(stage = "playback_stop", outcome = "succeeded"),
            )
        }
    }

    /**
     * Navigation events that should be consumed by the composable to perform navigation.
     * These are one-shot events for deep links and "open last book on launch".
     * Uses replay = 1 to ensure events emitted during init (like "open last book on launch")
     * are received by collectors that start after the event was emitted.
     */
    val navigationEvents: SharedFlow<HomeNavigationEvent> = _navigationEvents.asSharedFlow()

    /**
     * Clears the replay cache after an event has been consumed.
     * This prevents the same event from being replayed on recomposition.
     */
    fun clearNavigationEventReplayCache() {
        _navigationEvents.resetReplayCache()
    }

    /**
     * The ids of every book in the library, the ones the shelf hides for now included (Parrot
     * Cloud not active, a re-upload): a book whose id is missing is deleted, and its pages must not
     * be resumed in any tab (DeviceLibraryRepository.observeLibraryBookIds). An error does not end
     * the observation.
     */
    val libraryBookIds: Flow<Set<String>> = deviceLibrary.observeLibraryBookIds()
        .retryAfterErrors(pause = 5.seconds) { error -> logger.w(error) { "Library ids not observed; trying again" } }

    private val _userProfileChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Emits when the active user profile changes.
     * Used to reset navigation state when switching users.
     */
    val userProfileChanged: SharedFlow<Unit> = _userProfileChanged.asSharedFlow()

    // Home's Listen (QA-BUG-0860, QA-BUG-0901): its one request lives here, so a rotation keeps it; a process death loses it
    // with everything it started (nothing is saved), and the hidden reader's view store is kept by the request's id.
    private val listens = ListenCoordinator(
        scope = viewModelScope,
        nowPlayingBook = nowPlayingProvider.nowPlayingInfo.map { it?.bookUuid },
        playbackOwner = { nowPlayingProvider.playbackOwner },
        revokePlayback = { id -> nowPlayingProvider.revokePlayback(id) },
        showVisibleReader = { destination -> emitNavigationEvent(HomeNavigationEvent.NavigateTo(destination, userInitiated = false)) },
        ended = ::onListenEnded,
        voicePlayed = { request -> listenReading.voiceStarted(request.destination.bookUuid, request.destination.bookType) },
        allowsUnownedMediaPreparation = nowPlayingProvider.showsUnownedMediaPreparation,
    )
    val listenRequest: StateFlow<ListenRequest?> = listens.requests.current
    private val listenOperations = mutableMapOf<Long, ContinueReadingOpenOperation?>()
    private val hiddenListenStores = mutableMapOf<Long, ViewModelStore>()

    // Before init: observeNowPlaying() reads it from the first emission on (HomeNavigationViewModelInitTest builds the view model to pin it).
    private val nowPlayingRule = NowPlayingReaderRule()
    internal var miniPlayerExpanded = false

    init {
        observeDeepLinks(deepLinkHandler)
        observeUserProfileChanges()
        acquisitionManager.additions.onEach { added ->
            if (added.profileId == userRegistry.getActiveProfileIdOrDefault()) pendingAdditions.update { pending ->
                val current = pending.filter { it.profileId == added.profileId }
                if (current.any { it.libraryBookId == added.libraryBookId }) current else current + added
            }
        }.launchIn(viewModelScope)
        observeCurrentlyReading()
        observeBubblePosition()
        observeShowContinueReading()
        observeNowPlaying()
    }

    /**
     * Observes user profile changes and emits events to reset navigation.
     * Uses drop(1) to skip the initial emission when the ViewModel is created.
     */
    private fun observeUserProfileChanges() {
        userRegistry.observeActiveProfile()
            .map { it?.id }
            .distinctUntilChanged()
            .drop(1) // Skip initial value to avoid resetting on first load
            .onEach { profileId ->
                ordinaryLibraryOwner.viewModelStore.clear()
                pendingAdditions.update { pending -> pending.filter { it.profileId == (profileId ?: UserRegistry.DEFAULT_USER_ID) } }
                ListeningStopped.clear()
                // Emit event to reset navigation
                _userProfileChanged.emit(Unit)
            }
            .launchIn(viewModelScope)
        observeCloudAuthState()
            .onEach { if (it == CloudAuthState.SignedOut) ListeningStopped.clear() }
            .catch { }
            .launchIn(viewModelScope)
    }

    private fun observeCurrentlyReading() {
        var correlationId: String? = null
        var reasonCode = "initial_load"
        var stateResolved = false
        observeProfileScopedPreference(
            activeProfileIds = userRegistry.observeActiveProfile().map { it?.id },
            observePreference = { observeCurrentlyReadingUseCase() },
        )
            .onEach { snapshot ->
                if (!snapshot.isResolved) {
                    correlationId = newContinueReadingProfileCorrelationId()
                    reasonCode = if (snapshot.isProfileSwitch) "profile_switch" else "initial_load"
                    stateResolved = false
                    updateState { it.copy(currentlyReading = null) }
                    analytics.logBreadcrumb(
                        continueReadingProfileContext(
                            correlationId = correlationId,
                            stage = "started",
                            outcome = "started",
                            reasonCode = reasonCode,
                        ),
                    )
                } else {
                    updateState { it.copy(currentlyReading = snapshot.value?.toUiModel()) }
                    if (snapshot.isFirstValue && !stateResolved) {
                        stateResolved = true
                        val outcome = if (snapshot.value == null) "unavailable" else "available"
                        analytics.logEvent(
                            NavigationAnalyticsEvent.ContinueReadingProfileStateResolved(
                                isAvailable = snapshot.value != null,
                                isProfileSwitch = snapshot.isProfileSwitch,
                            ),
                        )
                        analytics.logBreadcrumb(
                            continueReadingProfileContext(
                                correlationId = correlationId,
                                stage = "terminal",
                                outcome = outcome,
                                reasonCode = reasonCode,
                            ),
                        )
                    }
                }
            }
            .catch { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                val failureContext = continueReadingProfileContext(
                    correlationId = correlationId ?: newContinueReadingProfileCorrelationId(),
                    stage = "terminal",
                    outcome = "failed",
                    reasonCode = "current_book_observation_failed",
                )
                analytics.logException(error, failureContext)
                updateState { it.copy(currentlyReading = null) }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Checks if the "Open Last Book on Launch" setting is enabled and
     * emits a navigation event to open the reader if there's a currently reading book.
     */
    /**
     * Runs after saveable navigation state is restored to avoid replacing an existing Reader. [afterSetup]: Home was opened by
     * "Open my library" at the end of setup, which is not an app launch, so the last book stays closed (QA-BUG-2661).
     */
    fun checkOpenLastBookOnLaunch(restoredDestination: HomeDestination?, afterSetup: Boolean = false) {
        if (hasCheckedOpenLastBookOnLaunch) return
        hasCheckedOpenLastBookOnLaunch = true
        if (afterSetup) return

        val isEnabled = preferences.getBoolean(
            PreferencesKey.OpenLastBookOnLaunch,
            defaultValue = false,
        )
        if (!isEnabled) return

        val currentlyReading = getCurrentlyReadingUseCase()
        if (currentlyReading == null) {
            analytics.logEvent(
                NavigationAnalyticsEvent.LastBookLaunchCompleted(
                    screen = "home",
                    outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Skipped,
                    reasonCode = "no_current_book",
                ),
            )
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = "home",
                    sourceScreen = "splash",
                    entryPoint = "app_launch",
                    action = "open_last_book",
                    operation = "reader_open",
                    stage = "terminal",
                    outcome = "skipped",
                    reasonCode = "no_current_book",
                ),
            )
            return
        }

        val isMatchingRestoredReader = restoredDestination.isReaderFor(
            serverId = currentlyReading.serverId,
            bookUuid = currentlyReading.bookUuid,
            bookType = currentlyReading.bookType,
        )
        if (isMatchingRestoredReader) {
            reportLastBookRouteAlreadyRestored(
                bookType = currentlyReading.bookType,
                readerWillResolveOutcome = restoredDestination.isLastBookLaunchReaderFor(
                    serverId = currentlyReading.serverId,
                    bookUuid = currentlyReading.bookUuid,
                    bookType = currentlyReading.bookType,
                ),
            )
            return
        }

        viewModelScope.launch { openLastBook(currentlyReading) }
    }

    private suspend fun missingLocalReadingFile(book: CurrentlyReadingDomainModel): Boolean = try {
        libraryFiles.deviceFile(book.bookUuid, book.bookType.value) == null &&
            !deviceLibrary.isInParrotCloud(book.bookUuid)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private suspend fun openLastBook(currentlyReading: CurrentlyReadingDomainModel) {
        // A missing local book opens the Library instead. Nothing is cleared here: after a restore or a sync the book may only be late,
        // and the entry goes where the book is deleted (DeleteBookFromDeviceUseCase). A failed lookup keeps the old behaviour: the reader opens.
        // QA-BUG-2109: a book a restore or sync has not inserted yet gets a short grace period to appear before the Library opens instead.
        val libraryIds = runCatching {
            val ids = deviceLibrary.observeLibraryBookIds()
            val first = ids.first()
            if (!lastBookIsGone(currentlyReading.serverId, currentlyReading.bookUuid, first)) {
                first
            } else {
                withTimeoutOrNull(LAST_BOOK_GRACE_MS) { ids.firstOrNull { !lastBookIsGone(currentlyReading.serverId, currentlyReading.bookUuid, it) } } ?: first
            }
        }.getOrNull()
        val localReadingFile = currentlyReading.serverId == LOCAL_SERVER_ID &&
            (currentlyReading.bookType == BookType.EBOOK || currentlyReading.bookType == BookType.READALOUD)
        val skipReason = when {
            libraryIds == null -> null
            lastBookIsGone(currentlyReading.serverId, currentlyReading.bookUuid, libraryIds) -> "book_not_in_library"
            localReadingFile && missingLocalReadingFile(currentlyReading) -> "book_file_missing"
            else -> null
        }
        if (skipReason != null) {
            analytics.logEvent(
                NavigationAnalyticsEvent.LastBookLaunchCompleted(
                    screen = "home",
                    outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Skipped,
                    reasonCode = skipReason,
                ),
            )
            return
        }
        analytics.logEvent(
            NavigationAnalyticsEvent.LastBookLaunchAttempted(
                bookType = currentlyReading.bookType.name.lowercase(),
            ),
        )
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "home",
                sourceScreen = "splash",
                entryPoint = "app_launch",
                action = "open_last_book",
                operation = "reader_open",
                stage = "navigation",
                outcome = "started",
                mediaType = currentlyReading.bookType.name.lowercase(),
            ),
        )

        emitNavigationEvent(
            HomeNavigationEvent.NavigateToReaderReplacing(
                serverId = currentlyReading.serverId,
                bookUuid = currentlyReading.bookUuid,
                bookType = currentlyReading.bookType,
                tab = HomeTab.READER_LINK,
                isLastBookOnLaunch = true,
            )
        )
    }

    /** Records that a restored Reader route already satisfies the app-launch destination. */
    fun reportLastBookRouteAlreadyRestored(
        bookType: BookType,
        readerWillResolveOutcome: Boolean,
        attemptAlreadyRecorded: Boolean = false,
    ) {
        if (!attemptAlreadyRecorded) {
            analytics.logEvent(
                NavigationAnalyticsEvent.LastBookLaunchAttempted(
                    bookType = bookType.name.lowercase(),
                ),
            )
        }
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "home",
                sourceScreen = "splash",
                entryPoint = "app_launch",
                action = "open_last_book",
                operation = "reader_open",
                stage = "route_restored",
                outcome = "started",
                reasonCode = "reader_route_restored",
                mediaType = bookType.name.lowercase(),
            ),
        )
        if (!readerWillResolveOutcome) {
            analytics.logEvent(
                NavigationAnalyticsEvent.LastBookLaunchCompleted(
                    screen = "reader",
                    outcome = NavigationAnalyticsEvent.LastBookLaunchOutcome.Skipped,
                    reasonCode = "reader_route_restored",
                    bookType = bookType.name.lowercase(),
                ),
            )
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = "reader",
                    sourceScreen = "home",
                    entryPoint = "app_launch",
                    action = "open_last_book",
                    operation = "reader_open",
                    stage = "terminal",
                    outcome = "skipped",
                    reasonCode = "reader_route_restored",
                    mediaType = bookType.name.lowercase(),
                ),
            )
        }
    }

    private fun observeBubblePosition() {
        observeProfileScopedPreference(
            activeProfileIds = userRegistry.observeActiveProfile().map { it?.id },
            observePreference = {
                observeUserPreferenceUseCase<BubblePositionModel>(PreferencesKey.BubblePosition)
            },
        )
            .onEach { snapshot ->
                if (!snapshot.isResolved) {
                    failedBubblePosition = null
                    updateState {
                        it.copy(
                            bubblePosition = null,
                            bubblePositionSaveFailureCount = 0,
                        )
                    }
                } else {
                    updateState {
                        it.copy(bubblePosition = snapshot.value ?: BubblePositionModel.DEFAULT)
                    }
                }
            }
            .catch { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                analytics.logException(
                    error,
                    DiagnosticContext(
                        screen = "home",
                        action = "observe_bubble_position",
                        operation = "bubble_position_observation",
                        stage = "terminal",
                        outcome = "failed",
                        reasonCode = "bubble_position_observation_failed",
                    ),
                )
                failedBubblePosition = null
                updateState { it.copy(bubblePosition = null) }
            }
            .launchIn(viewModelScope)
    }

    private fun saveBubblePosition(position: BubblePositionModel, isRetry: Boolean): Boolean {
        val succeeded = executeBubblePositionSave(
            analytics = analytics,
            side = position.toBubbleSide(),
            isRetry = isRetry,
            persist = { saveUserPreferenceUseCase(PreferencesKey.BubblePosition, position) },
        )
        if (succeeded) {
            failedBubblePosition = null
            updateState { it.copy(bubblePositionSaveFailureCount = 0) }
        } else {
            failedBubblePosition = position
            updateState {
                it.copy(bubblePositionSaveFailureCount = it.bubblePositionSaveFailureCount + 1)
            }
        }
        return succeeded
    }

    private fun saveBubblePosition(side: BubbleSide, yFraction: Float) {
        saveBubblePosition(
            position = BubblePositionModel.fromBubbleSide(side, yFraction),
            isRetry = false,
        )
    }

    private fun observeShowContinueReading() {
        preferences.observeBoolean(PreferencesKey.ShowContinueReading, defaultValue = true)
            .onEach { showContinueReading ->
                updateState { it.copy(showContinueReading = showContinueReading) }
            }
            .launchIn(viewModelScope)
    }

    /**
     * Observes now-playing state from the playback system.
     * Updates the UI state for the mini-player display.
     * Also navigates to the reader when a different book starts playing
     * (e.g., when user selects a book from Android Auto).
     */
    private fun observeNowPlaying() {
        combine(
            nowPlayingProvider.nowPlayingInfo,
            nowPlayingProvider.isPlaying,
        ) { info, isPlaying ->
            info to isPlaying
        }
            .onEach { (info, isPlaying) ->
                val previousInfo = viewState.value.nowPlayingInfo
                logger.d {
                    "observeNowPlaying: info=${info?.bookTitle}, isPlaying=$isPlaying, " +
                        "prevBook=${previousInfo?.bookUuid}, newBook=${info?.bookUuid}"
                }

                // Check if a different book was selected (e.g., from Android Auto)
                // Navigate to that book's reader to keep phone in sync
                // Note: We check BEFORE updating state, and don't require isPlaying
                // because the book change and play state come in separate emissions
                val bookChanged = nowPlayingRule.startedPlaying(info?.bookUuid)

                updateState { it.copy(nowPlayingInfo = info, isAudioPlaying = isPlaying) }

                // Home's Listen icon starts the voice on purpose and stays on Home: no reader opens for the playback
                // it started, once (QA-BUG-0901). If Listening is open over a tab, a replacement
                // closes the panel there instead of taking the person into the replacement book.
                if (bookChanged && !listens.claimPlayback(info!!.bookUuid, nowPlayingProvider.playbackOwner) && !miniPlayerExpanded) {
                    logger.d {
                        "observeNowPlaying: NAVIGATING to reader for ${info?.bookTitle} " +
                            "(owner=${nowPlayingProvider.playbackOwner}, listen=${listens.requests.current.value})"
                    }
                    emitNavigationEvent(
                        HomeNavigationEvent.NavigateToReaderReplacing(
                            serverId = info!!.serverId,
                            bookUuid = info.bookUuid,
                            bookType = info.bookType,
                            tab = HomeTab.READER_LINK,
                        )
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observeDeepLinks(deepLinkHandler: DeepLinkHandler) {
        deepLinkHandler.navigationEvents
            .onEach { destination ->
                handleDeepLinkDestination(destination)
            }
            .launchIn(viewModelScope)
    }

    private fun handleDeepLinkDestination(destination: DeepLinkDestination) {
        when (destination) {
            is DeepLinkDestination.Reader -> {
                // The app was opened for this book (open-with, widget, notification). A launch check
                // that runs later (a cold start behind the lock screen) must not replace it with the
                // last book: navigationEvents replays one event, so the deep link would be lost.
                hasCheckedOpenLastBookOnLaunch = true
                viewModelScope.launch { openDeepLinkedReader(destination) }
            }
        }
    }

    private suspend fun openDeepLinkedReader(destination: DeepLinkDestination.Reader) {
        val book = if (destination.serverId != LOCAL_SERVER_ID) null else withTimeoutOrNull(BOOK_LOOKUP_TIMEOUT_MS) {
            getBookByUuidUseCase(LOCAL_SERVER_ID, destination.bookUuid)
                .catch { error -> logger.w(error) { "Could not read the opened book's type" } }
                .firstOrNull()?.getOrElse { null }
        }
        val bookType = deepLinkTypeToOpen(destination.serverId, destination.bookType, book)
        logger.d { "Deep link opens ${destination.bookUuid} as $bookType (link said ${destination.bookType})" }
        emitNavigationEvent(
            HomeNavigationEvent.NavigateToReaderReplacing(
                serverId = destination.serverId,
                bookUuid = destination.bookUuid,
                bookType = bookType,
                tab = HomeTab.READER_LINK,
                isDeepLink = true,
            ),
        )
    }

    override fun onIntent(intent: HomeNavigationIntent) {
        when (intent) {
            // UI state intents
            is HomeNavigationIntent.UpdateBubblePosition -> saveBubblePosition(intent.side, intent.yFraction)
            HomeNavigationIntent.RetryBubblePositionSave -> {
                failedBubblePosition?.let { saveBubblePosition(it, isRetry = true) }
            }
            HomeNavigationIntent.DismissBubblePositionSaveError -> {
                failedBubblePosition = null
            }
            HomeNavigationIntent.ClearCurrentlyReading -> {
                clearCurrentlyReadingUseCase()
            }

            // Navigation intents - emit corresponding events
            is HomeNavigationIntent.NavigateTo -> {
                cancelListen()
                emitNavigationEvent(
                    HomeNavigationEvent.NavigateTo(intent.destination, intent.fromListPane, startAudiobook = intent.startAudiobook),
                )
            }
            is HomeNavigationIntent.SwitchTab -> handleTabSwitch(intent)
            is HomeNavigationIntent.GoBack -> handleGoBack(intent)

            // Reader navigation with conflict check
            is HomeNavigationIntent.RequestOpenReader -> handleRequestOpenReaderChecked(intent)
            is HomeNavigationIntent.RequestOpenLibraryBook -> viewModelScope.launch {
                handleRequestOpenReaderChecked(openImportedBookIntent(intent.bookUuid, localBookType(intent.bookUuid)))
            }
            is HomeNavigationIntent.OpenReader -> {
                cancelListen()
                navigateToReader(intent.serverId, intent.bookUuid, intent.bookType)
            }

            // Mini-player intents
            HomeNavigationIntent.ToggleMiniPlayerPlayPause -> {
                nowPlayingProvider.togglePlayPause()
            }
            HomeNavigationIntent.StopMiniPlayerPlayback -> {
                nowPlayingProvider.stop()
            }

            // Playback conflict dialog intents
            HomeNavigationIntent.PlaybackConflictStopAndOpen -> {
                handleStopAndOpenNewBook()
            }
            HomeNavigationIntent.PlaybackConflictDismiss -> {
                dismissPlaybackConflictDialog()
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun handleTabSwitch(intent: HomeNavigationIntent.SwitchTab) {
        val sourceTab = intent.sourceTab.name.lowercase()
        val destinationTab = intent.tab.name.lowercase()
        // A reselected tab is reported as a screen_view by the navigation owner.
        if (intent.sourceTab == intent.tab) return
        cancelListen()

        val correlationId = Uuid.random().toString()
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = destinationTab,
                sourceScreen = sourceTab,
                entryPoint = "bottom_navigation",
                action = "switch_tab",
                operation = "tab_navigation",
                stage = "navigation",
                outcome = "started",
                correlationId = correlationId,
            ),
        )
        emitNavigationEvent(
            HomeNavigationEvent.SwitchTab(
                sourceTab = intent.sourceTab,
                tab = intent.tab,
                correlationId = correlationId,
            ),
        )
    }

    /** Records the terminal tab outcome only after the navigation owner applies the selection. */
    fun reportTabSwitchApplied(
        sourceTab: HomeTab,
        destinationTab: HomeTab,
        correlationId: String,
        applied: Boolean,
    ) {
        val source = sourceTab.name.lowercase()
        val destination = destinationTab.name.lowercase()
        val outcome = if (applied) "succeeded" else "failed"

        val context = DiagnosticContext(
            screen = destination,
            sourceScreen = source,
            entryPoint = "bottom_navigation",
            action = "switch_tab",
            operation = "tab_navigation",
            stage = "terminal",
            outcome = outcome,
            reasonCode = if (applied) null else "tab_selection_not_applied",
            correlationId = correlationId,
        )
        analytics.logBreadcrumb(context)
        if (!applied) {
            analytics.logException(
                IllegalStateException("Tab navigation did not select the requested destination."),
                context,
            )
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun handleGoBack(intent: HomeNavigationIntent.GoBack) {
        cancelListen()
        val sourceScreen = intent.sourceScreen
        val destinationScreen = intent.destinationScreen
        val entryPoint = intent.entryPoint
        val context = if (sourceScreen != null && destinationScreen != null && entryPoint != null) {
            HomeNavigationBackContext(
                sourceScreen = sourceScreen,
                destinationScreen = destinationScreen,
                entryPoint = entryPoint,
                correlationId = Uuid.random().toString(),
            )
        } else {
            null
        }

        if (context != null) {
            analytics.logBreadcrumb(
                backNavigationDiagnosticContext(
                    context = context,
                    stage = "navigation",
                    outcome = "started",
                ),
            )
        }
        emitNavigationEvent(HomeNavigationEvent.GoBack(context))
    }

    /** Completes Back telemetry only after the navigation owner applies the requested pop. */
    fun reportBackNavigationApplied(context: HomeNavigationBackContext, applied: Boolean) {
        val diagnosticContext = backNavigationDiagnosticContext(
            context = context,
            stage = "terminal",
            outcome = if (applied) "succeeded" else "failed",
            reasonCode = if (applied) null else "back_navigation_not_applied",
        )
        analytics.logBreadcrumb(diagnosticContext)
        if (!applied) {
            analytics.logException(
                IllegalStateException("Back navigation did not apply the requested destination."),
                diagnosticContext,
            )
        }
    }

    private fun backNavigationDiagnosticContext(
        context: HomeNavigationBackContext,
        stage: String,
        outcome: String,
        reasonCode: String? = null,
    ) = DiagnosticContext(
        screen = context.sourceScreen,
        sourceScreen = context.sourceScreen,
        destinationScreen = context.destinationScreen,
        entryPoint = context.entryPoint,
        action = "back",
        operation = "navigation_back",
        stage = stage,
        outcome = outcome,
        reasonCode = reasonCode,
        correlationId = context.correlationId,
    )

    /** Leaves a breadcrumb once the navigation owner reports this route as visible. */
    fun reportAppSettingsViewed(sourceScreen: String, entryPoint: String) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "app_settings",
                sourceScreen = sourceScreen,
                entryPoint = entryPoint,
                action = "screen_view",
                operation = "app_settings_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    /** Leaves a breadcrumb once the navigation owner reports Reader Settings as visible. */
    fun reportReaderSettingsViewed(sourceScreen: String, entryPoint: String) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "reader_settings",
                sourceScreen = sourceScreen,
                entryPoint = entryPoint,
                action = "screen_view",
                operation = "reader_settings_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    /** Leaves a breadcrumb once the navigation owner reports Statistics as visible. */
    fun reportStatisticsViewed(sourceScreen: String, entryPoint: String) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "statistics",
                sourceScreen = sourceScreen,
                entryPoint = entryPoint,
                action = "screen_view",
                operation = "statistics_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    /** Leaves a breadcrumb once the navigation owner reports this route as visible. */
    fun reportServerManagementViewed(sourceScreen: String, entryPoint: String) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "server_management",
                sourceScreen = sourceScreen,
                entryPoint = entryPoint,
                action = "screen_view",
                operation = "server_management_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    /** Leaves a breadcrumb once the navigation owner reports Sync & Backup as visible. */
    fun reportSyncAndBackupViewed(sourceScreen: String, entryPoint: String) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "sync_and_backup",
                sourceScreen = sourceScreen,
                entryPoint = entryPoint,
                action = "screen_view",
                operation = "sync_and_backup_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    private suspend fun localBookType(bookUuid: String): BookType {
        val book = getBookByUuidUseCase(LOCAL_SERVER_ID, bookUuid)
            .catch { error -> logger.w(error) { "Could not read the local book type" } }
            .firstOrNull()?.getOrElse { null }
        return libraryBookTypeToOpen(book)
    }

    internal suspend fun openSetupBook(bookUuid: String) {
        val type = withTimeoutOrNull(BOOK_LOOKUP_TIMEOUT_MS) { localBookType(bookUuid) } ?: BookType.EBOOK
        logger.d { "Opening setup book with type=$type" }
        handleRequestOpenReaderChecked(openImportedBookIntent(bookUuid, type))
    }

    private var resumeCheck: Job? = null

    // Only Resume from Continue Reading checks for the file first (a network read for a server book
    // with no cached row); every other way in opens straight, and a tap during a check is ignored.
    private fun handleRequestOpenReaderChecked(intent: HomeNavigationIntent.RequestOpenReader) {
        // Opening any book other than by Listen cancels a Listen that still loads: one reader at most.
        if (!intent.homeListen) cancelListen()
        // Home's Listen carries its own resume check inside its request (round 4, item 1), so Back and a tab switch reach it.
        if (listensHidden(intent)) return handleRequestOpenReader(intent)
        if (intent.continueReadingEntryPoint == null) return handleRequestOpenReader(intent)
        if (resumeCheck?.isActive == true) return
        resumeCheck = viewModelScope.launch {
            if (needsDownloadFirst(intent.continueReadingEntryPoint, intent.serverId, intent.bookUuid, intent.bookType)) {
                emitNavigationEvent(HomeNavigationEvent.NavigateTo(HomeDestination.BookDetail(intent.serverId, intent.bookUuid), userInitiated = false))
            } else {
                handleRequestOpenReader(intent)
            }
        }
    }

    private fun listensHidden(intent: HomeNavigationIntent.RequestOpenReader): Boolean =
        intent.homeListen && listensWithoutReader(
            listenMode = intent.listenMode,
            requested = true,
            opensPlayer = readerDestination(intent.serverId, intent.bookUuid, intent.bookType).opensAudiobookPlayer(),
        )

    private suspend fun needsDownloadFirst(entryPoint: String?, serverId: String, bookUuid: String, bookType: BookType): Boolean =
        resumeNeedsDownloadFirst(
            entryPoint,
            bookType,
            // A lookup that hangs (no network) opens the reader as before, so Resume never looks dead.
            isServerBook = {
                withTimeoutOrNull(BOOK_LOOKUP_TIMEOUT_MS) { getBookByUuidUseCase(serverId, bookUuid).first() }
                    ?.getOrElse { null } is BookDomainModel.StorytellerBook
            },
            isCached = { prepareEbookUseCase(bookUuid, "", bookType).isOk },
        )

    /**
     * Handles the request to open a reader.
     * Checks if there's a playback conflict and shows dialog if needed.
     */
    private fun handleRequestOpenReader(intent: HomeNavigationIntent.RequestOpenReader) {
        val continueReadingOpenOperation = beginContinueReadingOpen(intent.continueReadingEntryPoint, intent.bookType)
        val currentlyPlaying = nowPlayingProvider.nowPlayingInfo.value

        // Check if there's a different book currently playing
        if (currentlyPlaying != null && currentlyPlaying.bookUuid != intent.bookUuid) {
            // Show conflict dialog
            updateState {
                it.copy(
                    playbackConflictDialog = PlaybackConflictDialogState(
                        currentlyPlayingTitle = currentlyPlaying.bookTitle,
                        targetBookTitle = intent.bookTitle,
                        targetServerId = intent.serverId,
                        targetBookUuid = intent.bookUuid,
                        targetBookType = intent.bookType,
                        continueReadingOpenOperation = continueReadingOpenOperation,
                        linkedResumeResolved = intent.linkedResumeResolved,
                        listenMode = intent.listenMode,
                        homeListen = intent.homeListen,
                        resumeEntryPoint = intent.continueReadingEntryPoint,
                    )
                )
            }
        } else {
            // No conflict, navigate directly
            navigateToReader(
                intent.serverId,
                intent.bookUuid,
                intent.bookType,
                continueReadingOpenOperation = continueReadingOpenOperation,
                linkedResumeResolved = intent.linkedResumeResolved,
                listenMode = intent.listenMode,
                homeListen = intent.homeListen,
                resumeEntryPoint = intent.continueReadingEntryPoint,
            )
        }
    }

    /**
     * Stops current playback and opens the new book.
     */
    private fun handleStopAndOpenNewBook() {
        val dialogState = viewState.value.playbackConflictDialog ?: return

        // Stop current playback
        nowPlayingProvider.stop()

        // Confirm the source-attributed attempt instead of recording conflict cancellation.
        updateState { it.copy(playbackConflictDialog = null) }
        navigateToReader(
            dialogState.targetServerId,
            dialogState.targetBookUuid,
            dialogState.targetBookType,
            continueReadingOpenOperation = dialogState.continueReadingOpenOperation,
            linkedResumeResolved = dialogState.linkedResumeResolved,
            listenMode = dialogState.listenMode,
            homeListen = dialogState.homeListen,
            resumeEntryPoint = dialogState.resumeEntryPoint,
        )
    }

    private fun dismissPlaybackConflictDialog() {
        viewState.value.playbackConflictDialog?.continueReadingOpenOperation?.let { operation ->
            analytics.completeContinueReadingOpen(
                operation = operation,
                outcome = ContinueReadingOpenOutcome.Cancelled,
                reasonCode = ContinueReadingOpenReasonCode.PlaybackConflictDismissed,
            )
        }
        updateState { it.copy(playbackConflictDialog = null) }
    }

    private fun navigateToReader(
        serverId: String,
        bookUuid: String,
        bookType: BookType,
        continueReadingOpenOperation: ContinueReadingOpenOperation? = null,
        linkedResumeResolved: Boolean = false,
        listenMode: Boolean = false,
        homeListen: Boolean = false,
        resumeEntryPoint: String? = null,
    ) {
        val destination = readerDestination(
            serverId, bookUuid, bookType, continueReadingOpenOperation, linkedResumeResolved, listenMode,
            listenWithDeviceVoice = homeListen,
        )
        if (homeListen && listensWithoutReader(listenMode = listenMode, requested = true, opensPlayer = destination.opensAudiobookPlayer())) {
            // Home's Listen: the reader loads out of sight, behind Home; no navigation. The request exists from now on,
            // the resume check (a server lookup of up to BOOK_LOOKUP_TIMEOUT_MS) runs inside it, so Back cancels both.
            val request = listens.listen(
                destination,
                needsDownload = resumeEntryPoint?.let { entryPoint -> { needsDownloadFirst(entryPoint, serverId, bookUuid, bookType) } },
                onDownloadFirst = {
                    emitNavigationEvent(HomeNavigationEvent.NavigateTo(HomeDestination.BookDetail(serverId, bookUuid), userInitiated = false))
                },
            )
            if (request == null) {
                // A second tap on the same book: the first request carries on.
                continueReadingOpenOperation?.let { completeListenOperation(it) }
            } else {
                listenOperations[request.id] = continueReadingOpenOperation
            }
            return
        }
        emitNavigationEvent(HomeNavigationEvent.NavigateTo(destination, startAudiobook = destination.opensAudiobookPlayer()))
    }

    /** The user left while nothing sounds yet (Back, another tab or book): the Listen and its check are cancelled, and its reader goes. True when one was. */
    fun cancelListen(): Boolean = listens.cancel() != null

    private fun onListenEnded(request: ListenRequest, end: ListenEnd) {
        logger.d { "Listen ${request.id}: $end" }
        val operation = listenOperations.remove(request.id) ?: return
        // Failed and Done hand the open on (the visible reader, or the hidden reader that completed it); the rest ended it.
        if (end == ListenEnd.Cancelled || end == ListenEnd.Displaced || end == ListenEnd.DownloadFirst) completeListenOperation(operation)
    }

    private fun completeListenOperation(operation: ContinueReadingOpenOperation) {
        analytics.completeContinueReadingOpen(
            operation = operation,
            outcome = ContinueReadingOpenOutcome.Cancelled,
            reasonCode = ContinueReadingOpenReasonCode.ReaderOpenCancelled,
        )
    }

    /** The hidden reader got the voice going; the request ends once the mini-player shows the book (a moment later). */
    fun onListenStarted(id: Long) = listens.started(id)

    /**
     * The hidden reader cannot go on without the user (a position conflict, a linked copy offer) or failed, or nothing
     * came in time: the visible reader opens at once, in listen mode, so the voice starts there as it always did. Only
     * before the voice reached the mini-player: after that it is normal read aloud.
     */
    fun onListenTrouble(id: Long, trouble: ListenTrouble) = listens.trouble(id, trouble)

    /** The view store of the hidden reader of request [id]: one per request, so a rotation keeps the reader. */
    fun hiddenListenStore(id: Long): ViewModelStore = hiddenListenStores.getOrPut(id) { ViewModelStore() }

    /** The hidden reader left the screen: its store goes unless this is a rotation (the request still goes). */
    fun hiddenListenGone(id: Long) {
        if (listens.requests.current.value?.let { it.id == id && it.hasReader } == true) return
        hiddenListenStores.remove(id)?.clear()
    }

    override fun onCleared() {
        ordinaryLibraryOwner.viewModelStore.clear()
        hiddenListenStores.values.forEach { it.clear() }
        hiddenListenStores.clear()
        super.onCleared()
    }

    private fun beginContinueReadingOpen(entryPointValue: String?, bookType: BookType): ContinueReadingOpenOperation? {
        val entryPoint = ContinueReadingEntryPoint.values().firstOrNull { it.value == entryPointValue } ?: return null
        val mediaType = ContinueReadingMediaType.values().firstOrNull { it.value == bookType.value } ?: return null
        return analytics.beginContinueReadingOpen(entryPoint, mediaType)
    }

    private fun emitNavigationEvent(event: HomeNavigationEvent) {
        viewModelScope.launch {
            _navigationEvents.emit(event)
        }
    }
}

private const val BOOK_LOOKUP_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalUuidApi::class)
private fun newContinueReadingProfileCorrelationId(): String = Uuid.random().toString()

private fun continueReadingProfileContext(
    correlationId: String?,
    stage: String,
    outcome: String,
    reasonCode: String,
): DiagnosticContext = DiagnosticContext(
    screen = "home",
    action = "resolve_continue_reading_target",
    operation = "continue_reading_profile_rebind",
    stage = stage,
    outcome = outcome,
    reasonCode = reasonCode,
    correlationId = correlationId,
)

private const val LAST_BOOK_GRACE_MS = 1_500L

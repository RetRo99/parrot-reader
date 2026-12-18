package com.retro99.home.ui.navigation

import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.NowPlayingProvider
import com.retro99.reader.ui.reader.MiniPlayerListening
import resources.translations.mini_player_listening_changed
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.base.ui.analytics.LocalScreenViewTracker
import com.retro99.base.ui.analytics.ReportScreenOverlay
import com.retro99.base.ui.analytics.ReportScreenView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalLayoutDirection
import com.retro99.base.ui.compose.siteLink
import com.retro99.base.ui.compose.PageAddress
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.LocalInListPane
import com.retro99.base.ui.compose.LocalListPaneChromeInFrame
import com.retro99.base.ui.compose.NavPlacement
import com.retro99.base.ui.compose.currentWideLayout
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigation3.runtime.entryProvider
import com.retro99.analytics.api.ContinueReadingEntryPoint
import com.retro99.books.ui.detail.BookDetailScreen
import com.retro99.books.ui.edit.EditDetailsScreen
import com.retro99.books.ui.links.LinkPickerScreen
import com.retro99.books.ui.links.LinkReviewScreen
import com.retro99.base.ui.compose.LeaveGuard
import com.retro99.base.ui.compose.LocalLeaveGuard
import com.retro99.books.ui.list.AddBooksNote
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreen
import com.retro99.books.ui.list.BooksListViewModel
import com.retro99.books.ui.positions.PositionsScreen
import com.retro99.catalogue.ui.starter.StarterBooksRow
import com.retro99.catalogue.ui.browse.CatalogueBrowseScreen
import com.retro99.dropbox.ui.DropboxFlow
import com.retro99.dropbox.ui.DropboxSignInLostNotice
import com.retro99.dropbox.ui.DropboxFirstBookStatus
import com.retro99.dropbox.ui.DropboxShelfCards
import com.retro99.dropbox.ui.DropboxShelfStrip
import com.retro99.dropbox.ui.rememberDropboxShelf
import com.retro99.catalogue.ui.CatalogueDownloadsScreen
import com.retro99.catalogue.ui.CataloguePublicationScreen
import com.retro99.catalogue.ui.sources.CatalogueSourcesScreen
import com.retro99.catalogue.ui.sources.CatalogueStandaloneAddScreen
import com.retro99.catalogue.ui.sources.ConnectSourceKind
import com.retro99.catalogue.ui.sources.ConnectSourceScreen
import com.retro99.catalogue.ui.add.catalogueWebdavAvailable
import com.retro99.base.server.ServerType
import com.retro99.catalogue.ui.settings.CatalogueRemoval
import com.retro99.catalogue.ui.settings.CatalogueSettingsScreen
import com.retro99.catalogue.ui.settings.catalogueRemovedNote
import com.retro99.books.ui.components.LibraryViewChips
import com.retro99.books.ui.components.LibraryViews
import com.retro99.books.ui.list.LibraryView
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.series.ContinueSeriesShelf
import com.retro99.books.ui.series.detail.SeriesDetailScreen
import com.retro99.cloudaccount.ui.CloudAccountScreen
import com.retro99.cloudaccount.ui.CloudPreparedAudioScreen
import com.retro99.home.ui.appsettings.AppSettingsScreen
import com.retro99.reader.ui.reader.ReaderSettingsPreview
import com.retro99.home.ui.appsettings.DiagnosticsScreen
import com.retro99.home.ui.appsettings.SettingsSubscreen
import com.retro99.reader.ui.recap.RecapSettingsPage
import com.retro99.reader.ui.recap.RecapSettingsSheet
import com.retro99.home.ui.appsettings.ProfileOperationTapShieldHolder
import com.retro99.home.ui.home.HomeScreen
import com.retro99.home.ui.series.SeriesListScreen
import com.retro99.home.ui.you.YouScreen
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.seriesBrowseKey
import com.retro99.reader.ui.audiobook.AudiobookPlayerScreen
import com.retro99.reader.ui.audiobook.AudiobookPlaybackHost
import com.retro99.reader.ui.reader.ReaderCloseSource
import com.retro99.reader.ui.reader.ReaderOpening
import com.retro99.reader.ui.reader.ReaderScreen
import com.retro99.reader.ui.reader.LocalReaderBackPlace
import com.retro99.reader.ui.reader.LocalReaderOpenAppearance
import com.retro99.reader.ui.reader.LocalReaderOpenDetails
import com.retro99.settings.ui.SettingsScreen
import com.retro99.server.api.KosyncAccounts
import org.koin.compose.koinInject
import com.retro99.settings.ui.hardcover.HardcoverScreen
import com.retro99.settings.ui.kosync.KosyncSettingsScreen
import com.retro99.settings.ui.servers.ServerManagementScreen
import com.retro99.settings.ui.sources.AddBooksSources
import com.retro99.statistics.ui.StatisticsScreen
import com.retro99.saved.ui.library.NotesHighlightsScreen
import com.retro99.saved.ui.readwise.ReadwiseScreen
import com.retro99.translations.StringRes
import com.retro99.home.ui.you.rememberConnectionsSummary
import com.retro99.home.ui.you.rememberCloudAccountStatus
import com.retro99.home.ui.you.rememberKeptIntegrations
import org.jetbrains.compose.resources.stringResource
import com.retro99.base.server.LOCAL_SERVER_ID
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import org.koin.core.parameter.parametersOf
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.app_settings_reader_settings
import resources.translations.continue_reading_position_save_failed
import resources.translations.general_retry
import resources.translations.continue_reading_resume
import resources.translations.listening_stopped
import com.retro99.reader.ui.reader.ListeningStopped
import com.retro99.base.ui.compose.clipFill

@Composable
fun HomeNavigation(
    onNavigateToLogin: (String?, Boolean) -> Unit,
    onAddServer: (AddServerEntry) -> Unit,
    openPhoneFilesRequestId: Long? = null,
    onPhoneFilesRequestConsumed: (Long) -> Unit = {},
    failedExistingServerLoginIds: Set<String> = emptySet(),
    /** Open this entry in Settings > Servers, noting it is already in Parrot. */
    showServerId: String? = null,
    onShowServerConsumed: () -> Unit = {},
    onOpenTip: (com.retro99.onboarding.domain.StepId) -> Unit = {},
    /** Opened by "Open my library" at the end of setup: Home tab, no last book (QA-BUG-2661). */
    afterSetup: Boolean = false,
    /** "Go to my library" on the last setup step: the Library tab opens on arrival. */
    openLibrary: Boolean = false,
    /** "Start reading" at the end of setup: this library book opens in the reader on arrival (nothing plays). */
    openBookId: String? = null,
    onOpenBookConsumed: () -> Unit = {},
    reportVisibleRoute: @Composable (homeTabVisible: Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: HomeNavigationViewModel = koinViewModel(),
) {
    // Navigation state managed by Nav3's rememberNavBackStack for automatic persistence
    // The last tab and when the app went to the background, kept on this device only (QA-BUG-0656).
    val localPreferences = koinInject<com.retro99.preferences.api.Preferences>()
    val startTab = remember {
        startTabFor(
            savedName = localPreferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.LastHomeTab),
            leftAtMillis = localPreferences.getLong(com.retro99.preferences.api.PreferencesKey.LastHomeTabLeftAt, -1L).takeIf { it >= 0 },
            nowMillis = kotlin.time.Clock.System.now().toEpochMilliseconds(),
            openPhoneFiles = openPhoneFilesRequestId != null,
            afterSetup = afterSetup,
            openLibrary = openLibrary,
        )
    }
    val navigationState = rememberHomeNavigationState(startTab = startTab)
    LaunchedEffect(navigationState.currentTab) {
        localPreferences.putString(com.retro99.preferences.api.PreferencesKey.LastHomeTab, navigationState.currentTab.name)
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        localPreferences.putLong(com.retro99.preferences.api.PreferencesKey.LastHomeTabLeftAt, kotlin.time.Clock.System.now().toEpochMilliseconds())
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) {
        // Back to the front after 12 hours or more: Home, as a fresh start would be (a book open in the reader stays).
        val resumeTab = tabOnWarmResume(
            currentTab = navigationState.currentTab,
            inReader = navigationState.currentDestination is HomeDestination.Reader,
            leftAtMillis = localPreferences.getLong(com.retro99.preferences.api.PreferencesKey.LastHomeTabLeftAt, -1L).takeIf { it >= 0 },
            nowMillis = kotlin.time.Clock.System.now().toEpochMilliseconds(),
        )
        if (resumeTab != navigationState.currentTab) navigationState.switchTab(resumeTab)
        localPreferences.remove(com.retro99.preferences.api.PreferencesKey.LastHomeTabLeftAt)
    }
    com.retro99.catalogue.ui.downloads.CatalogueDownloadAnnouncements()

    // UI state from ViewModel (currently reading, bubble position)
    val uiState by viewModel.viewState.collectAsState()
    val isProfileOperationTapShielded by ProfileOperationTapShieldHolder.instance.isBlocking.collectAsState()
    val cancelAutofillSession = rememberAutofillSessionCanceller()

    // Intent dispatcher for navigation actions
    val intentDispatcher: (HomeNavigationIntent) -> Unit = { viewModel.onIntent(it) }
    // A page with typed input (the catalogue form) asks before anything that leaves it; see LeaveGuard.
    val leaveGuard = remember { LeaveGuard() }
    val snackbarHostState = remember { SnackbarHostState() }
    val bubblePositionSaveFailedMessage = stringResource(StringRes.continue_reading_position_save_failed)
    val retryMessage = stringResource(StringRes.general_retry)

    LaunchedEffect(uiState.bubblePositionSaveFailureCount) {
        if (uiState.bubblePositionSaveFailureCount > 0) {
            val result = snackbarHostState.showSnackbar(
                message = bubblePositionSaveFailedMessage,
                actionLabel = retryMessage,
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
            if (result == SnackbarResult.ActionPerformed) {
                intentDispatcher(HomeNavigationIntent.RetryBubblePositionSave)
            } else {
                intentDispatcher(HomeNavigationIntent.DismissBubblePositionSaveError)
            }
        }
    }

    // Web: leaving the reader ended read aloud. Gone once the book opens again, by Resume or any other way.
    val stoppedListening by ListeningStopped.book.collectAsState()
    val listeningStoppedMessage = stringResource(StringRes.listening_stopped)
    val resumeLabel = stringResource(StringRes.continue_reading_resume)
    LaunchedEffect(stoppedListening) {
        val book = stoppedListening ?: return@LaunchedEffect
        if (!ListeningStopped.claimNotice()) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = listeningStoppedMessage,
            actionLabel = resumeLabel,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) {
            leaveGuard.guarded {
                intentDispatcher(
                    HomeNavigationIntent.RequestOpenReader(
                        serverId = book.serverId,
                        bookUuid = book.bookUuid,
                        bookType = book.bookType,
                        bookTitle = book.bookTitle,
                        listenMode = true,
                    ),
                )
            }
        }
    }

    val listenRequest by viewModel.listenRequest.collectAsState()
    val screenViews = LocalScreenViewTracker.current
    val popsBack = popsBackToRepeats(LocalHomeFrame.current)

    // Handle navigation events from ViewModel
    LaunchedEffect(viewModel) {
        // Inspect the restored back stack before optionally opening the current book.
        viewModel.checkOpenLastBookOnLaunch(navigationState.currentDestination, afterSetup)
        viewModel.navigationEvents.collect { event ->
            // Only the user's own navigation cancels a Listen that still loads; a deep link, the last book on launch or the
            // Listen's own fallback do not (round 4, item 2).
            if (event.cancelsListen) viewModel.cancelListen()
            when (event) {
                is HomeNavigationEvent.NavigateTo -> {
                    if (shouldCancelCloudAccountAutofill(navigationState.currentDestination)) {
                        cancelAutofillSession()
                    }
                    navigationState.navigateTo(event.destination, popToExisting = popsBack, selectInPlace = event.fromListPane)
                }
                is HomeNavigationEvent.SwitchTab -> {
                    if (
                        shouldCancelCloudAccountAutofill(navigationState.currentDestination) &&
                        event.tab != navigationState.currentTab
                    ) {
                        cancelAutofillSession()
                    }
                    navigationState.switchTab(event.tab)
                    viewModel.reportTabSwitchApplied(
                        sourceTab = event.sourceTab,
                        destinationTab = event.tab,
                        correlationId = event.correlationId,
                        applied = navigationState.currentTab == event.tab,
                    )
                }
                is HomeNavigationEvent.GoBack -> {
                    if (shouldCancelCloudAccountAutofill(navigationState.currentDestination)) {
                        cancelAutofillSession()
                    }
                    val applied = navigationState.goBack()
                    event.context?.let { context ->
                        viewModel.reportBackNavigationApplied(context, applied)
                    }
                }
                is HomeNavigationEvent.NavigateToReaderReplacing -> {
                    val isReaderAlreadyOpen = navigationState.currentDestination.isReaderFor(
                        event.serverId,
                        event.bookUuid,
                        event.bookType,
                    )
                    if (isReaderAlreadyOpen && !event.isLastBookOnLaunch) {
                        // Playback started from this very reader (e.g. Listen); replacing it would
                        // rebuild the screen and lose its state, so keep the open one.
                    } else if (isReaderAlreadyOpen) {
                        viewModel.reportLastBookRouteAlreadyRestored(
                            bookType = event.bookType,
                            readerWillResolveOutcome = navigationState.currentDestination
                                .isLastBookLaunchReaderFor(
                                    event.serverId,
                                    event.bookUuid,
                                    event.bookType,
                                ),
                            attemptAlreadyRecorded = true,
                        )
                    } else {
                        if (shouldCancelCloudAccountAutofill(navigationState.currentDestination)) {
                            cancelAutofillSession()
                        }
                        val reader = HomeDestination.Reader(
                            serverId = event.serverId,
                            bookUuid = event.bookUuid,
                            bookType = event.bookType,
                            isLastBookOnLaunch = event.isLastBookOnLaunch,
                        )
                        // Only the reader's own report is the deep link's arrival, not a page shown before it.
                        if (event.isDeepLink) {
                            screenViews?.expect(ScreenNavigationMethod.DeepLink, key = screenViewKey(event.tab, reader))
                        }
                        navigationState.switchTab(event.tab)
                        navigationState.navigateToReplacing(reader, event.tab)
                    }
                }
            }
            viewModel.onNavigationApplied(event, navigationState.currentDestination)
            // Clear replay cache after consuming the event to prevent replay on recomposition
            viewModel.clearNavigationEventReplayCache()
        }
    }

    // A tab never resumes on the page of a deleted library book, one deleted before a restore included.
    val dropsPages = dropsDeletedBooksPages(LocalHomeFrame.current)
    LaunchedEffect(viewModel, dropsPages) {
        if (dropsPages) {
            var first = true
            viewModel.libraryBookIds.collect { ids ->
                navigationState.dropLibraryPagesMissingFrom(ids, includeVisible = first)
                first = false
            }
        }
    }

    // Reset navigation when user profile changes
    LaunchedEffect(viewModel) {
        viewModel.userProfileChanged.collect {
            if (shouldCancelCloudAccountAutofill(navigationState.currentDestination)) {
                cancelAutofillSession()
            }
            navigationState.resetAllStacks()
        }
    }

    LaunchedEffect(showServerId) {
        if (showServerId != null && navigationState.currentDestination != HomeDestination.ServerManagement) {
            // The servers page is inside You, so the link opens that tab under it.
            navigationState.switchTab(HomeDestination.ServerManagement.linkTab(navigationState.currentTab))
            navigationState.navigateTo(HomeDestination.ServerManagement, popToExisting = false) // a deep link adds, as on main
        }
    }

    val currentDestination = navigationState.currentDestination
    // Mount the navigation display on the reader so Home only becomes visible on Back.
    val openingSetupBook = awaitingSetupReader(
        openBookId, currentDestination, uiState.playbackConflictDialog?.targetBookUuid,
        request = viewModel::openSetupBook, consumed = onOpenBookConsumed,
    )
    if (openingSetupBook) {
        ReaderOpening()
        return
    }
    reportVisibleRoute(currentDestination == HomeDestination.HomeScreen)
    var lastVisibleDestination by remember { mutableStateOf<HomeDestination?>(null) }
    var lastVisibleTab by remember { mutableStateOf(navigationState.currentTab) }
    LaunchedEffect(currentDestination, navigationState.currentTab) {
        if (currentDestination is HomeDestination.ServerManagement) {
            val previousDestination = lastVisibleDestination
                ?: navigationState.currentBackStack.dropLast(1).lastOrNull()
            val exposure = serverManagementExposureContext(previousDestination)
            viewModel.reportServerManagementViewed(
                sourceScreen = exposure.sourceScreen,
                entryPoint = exposure.entryPoint,
            )
        }
        if (currentDestination is HomeDestination.SyncAndBackup) {
            val previousDestination = lastVisibleDestination
                ?: navigationState.currentBackStack.dropLast(1).lastOrNull()
            val exposure = syncAndBackupExposureContext(previousDestination)
            viewModel.reportSyncAndBackupViewed(
                sourceScreen = exposure.sourceScreen,
                entryPoint = exposure.entryPoint,
            )
        }
        if (currentDestination is HomeDestination.AppSettings) {
            val previousDestination = lastVisibleDestination
                ?: navigationState.currentBackStack.dropLast(1).lastOrNull()
            val entryPoint = when {
                previousDestination == null -> "route_restore"
                lastVisibleTab != navigationState.currentTab -> "bottom_navigation"
                else -> "navigation_back"
            }
            viewModel.reportAppSettingsViewed(
                sourceScreen = previousDestination?.analyticsScreenName() ?: "home",
                entryPoint = entryPoint,
            )
        }
        if (currentDestination is HomeDestination.Statistics) {
            val previousDestination = lastVisibleDestination
                ?: navigationState.currentBackStack.dropLast(1).lastOrNull()
            val exposure = statisticsExposureContext(
                previousDestination = previousDestination,
                tabChanged = lastVisibleTab != navigationState.currentTab,
            )
            viewModel.reportStatisticsViewed(
                sourceScreen = exposure.sourceScreen,
                entryPoint = exposure.entryPoint,
            )
        }
        if (currentDestination is HomeDestination.Settings) {
            val previousDestination = lastVisibleDestination
                ?: navigationState.currentBackStack.dropLast(1).lastOrNull()
            val exposure = readerSettingsExposureContext(previousDestination)
            viewModel.reportReaderSettingsViewed(
                sourceScreen = exposure.sourceScreen,
                entryPoint = exposure.entryPoint,
            )
        }
        lastVisibleDestination = currentDestination
        lastVisibleTab = navigationState.currentTab
    }
    // Saved: after an Activity recreation the open search reports itself again as already shown.
    val dropboxShelf = rememberDropboxShelf()
    var openServerId by remember { mutableStateOf<String?>(null) }
    var removedCatalogue by remember { mutableStateOf<CatalogueRemoval?>(null) }
    var discardedSource by remember { mutableStateOf<ConnectSourceKind?>(null) }
    var libraryView by rememberSaveable { mutableStateOf<LibraryView?>(null) }
    var closeSearchOnLibraryLink by remember { mutableStateOf(false) }
    var isLibrarySearchActive by rememberSaveable { mutableStateOf(false) }
    // One screen_view per page shown; the visible tab's page stands for "home".
    currentDestination?.let { destination ->
        ReportScreenView(
            screen = destination.appScreen(),
            key = screenViewKey(navigationState.currentTab, destination),
            backStack = navigationState.currentBackStack,
            stackId = navigationState.currentTab,
        )
    }
    ReportScreenOverlay(if (isLibrarySearchActive) AppScreen.Search else null)
    var isLibrarySelecting by remember { mutableStateOf(false) }
    var firstBookLibrary by remember { mutableStateOf(false) }
    // Set by a prepared chapter's "Turn on": the Parrot Cloud screen then opens on its
    // upload consent (the auto-backup confirmation), once.
    var opensUploadConsent by remember { mutableStateOf(false) }
    var opensCloudSignOut by remember { mutableStateOf(false) }
    var settingsSignInPending by rememberSaveable { mutableStateOf(false) }
    val signInFromSettings: () -> Unit = {
        settingsSignInPending = true
        navigationState.navigateTo(HomeDestination.SyncAndBackup, popToExisting = false)
    }
    val showBottomBar = (currentDestination as? BottomBarDestination)?.showBottomBar != false
    // Library search takes the whole screen, so only the tab bar goes away; the mini-player stays.
    // Selecting books puts the library's action bar in the tab bar's place.
    val showNavigationBar = showBottomBar && !isLibrarySearchActive && !isLibrarySelecting
    LaunchedEffect(currentDestination) {
        val reader = currentDestination as? HomeDestination.Reader
        if (reader?.serverId == LOCAL_SERVER_ID) viewModel.editionsSeen(listOf(reader.bookUuid))
    }
    val isInReader = currentDestination is HomeDestination.Reader
    val currentlyReading = uiState.currentlyReading
    val nowPlaying = koinInject<NowPlayingProvider>()
    val nowPlayingInfo = uiState.nowPlayingInfo
    val isAudioPlaying = uiState.isAudioPlaying

    val requestBack: (String) -> Unit = back@{ entryPoint ->
        // Back while Listen still loads cancels it and goes no further.
        if (viewModel.cancelListen()) return@back
        val source = navigationState.currentDestination
        val destination = navigationState.backDestination
        intentDispatcher(
            if (source != null && destination != null) {
                HomeNavigationIntent.GoBack(
                    sourceScreen = source.analyticsScreenName(),
                    destinationScreen = destination.analyticsScreenName(),
                    entryPoint = entryPoint,
                )
            } else {
                HomeNavigationIntent.GoBack()
            },
        )
    }

    // Wide web Settings (design/WEB_WIDE_LAYOUTS_DESIGN.md §1): each section is a page, so Back steps through them.
    val selectSettingsSection: (SettingsSection) -> Unit = { section ->
        intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SettingsSectionPage(section)))
    }
    val backToSettingsSection: (SettingsSection) -> Unit = { section ->
        val below = navigationState.currentBackStack.dropLast(1).lastOrNull()
        // Back when the section is the page below; else (the subscreen was opened from its address) to the section.
        if (below == HomeDestination.SettingsSectionPage(section)) {
            requestBack("section_back")
        } else {
            selectSettingsSection(section)
        }
    }
    @Composable
    fun settingsSubscreen(page: HomeDestination, content: @Composable (inPane: Boolean) -> Unit) = SettingsSubscreen(
        page = page,
        inSettingsTab = navigationState.currentTab == HomeTab.You,
        onSelect = selectSettingsSection,
        onBackToSection = backToSettingsSection,
        fromSources = navigationState.currentBackStack.dropLast(1).lastOrNull() == HomeDestination.ServerManagement,
        onBackToSources = { requestBack("sources_back") },
        content = content,
    )

    // Show mini-player when audio is playing and not in reader
    // Web's site header and footer (null on Android and iOS: today's shell alone).
    val frame = LocalHomeFrame.current
    val frameShowsTabs = frame?.showsTabs() == true
    val miniPlayerPlacement = miniPlayerPlacement(isInReader, nowPlayingInfo, frameShowsTabs)
    val onTabSelected: (HomeTab) -> Unit = select@{ tab ->
        if (tab == HomeTab.Library && navigationState.visitLibraryFromCatalogue()) return@select
        if (tab == navigationState.currentTab) {
            val deep = navigationState.currentBackStack.size > 1
            // The wide web's header link shows the tab's first page itself (SiteFrame's openTab). The
            // narrow web's bar leaves a deep page where it is, so browser history stays in step.
            val pops = reselectPopsToRoot(frame)
            screenViews?.reportTabReselect(tab, navigationState.currentBackStack, poppingToRoot = deep && (pops || frameShowsTabs))
            if (pops || (!frameShowsTabs && !deep)) {
                if (deep && shouldCancelCloudAccountAutofill(navigationState.currentDestination)) {
                    cancelAutofillSession()
                }
                navigationState.reselectTab()
            }
        }
        intentDispatcher(
            HomeNavigationIntent.SwitchTab(
                sourceTab = navigationState.currentTab,
                tab = tab,
            ),
        )
    }
    val guardedTabSelected: (HomeTab) -> Unit = { tab -> leaveGuard.guarded { onTabSelected(tab) } }
    var openListening by remember { mutableStateOf<NowPlayingInfo?>(null) }
    SideEffect { viewModel.miniPlayerExpanded = openListening != null }
    DisposableEffect(viewModel) {
        onDispose { viewModel.miniPlayerExpanded = false }
    }
    val miniPlayerFocus = remember { FocusRequester() }
    val selectedTabFocus = remember { FocusRequester() }
    var restoreListeningFocus by remember { mutableStateOf(false) }
    var replacementTitle by remember { mutableStateOf<String?>(null) }
    val closeListening = {
        restoreListeningFocus = true
        openListening = null
    }
    LaunchedEffect(restoreListeningFocus, openListening) {
        if (restoreListeningFocus && openListening == null) {
            withFrameNanos { }
            if (miniPlayerPlacement != MiniPlayerPlacement.Hidden && (showBottomBar || frameShowsTabs)) {
                miniPlayerFocus.requestFocus()
            } else if (showNavigationBar || frameShowsTabs) {
                selectedTabFocus.requestFocus()
            }
            restoreListeningFocus = false
        }
    }
    LaunchedEffect(isInReader, navigationState.currentTab) {
        if (isInReader) openListening = null
    }
    val openNowPlaying: () -> Unit = {
        replacementTitle = null
        openListening = nowPlayingInfo
        viewModel.miniPlayerExpanded = nowPlayingInfo != null
    }

    Box(modifier = modifier.fillMaxSize()) {
        listenRequest?.takeIf { it.hasReader }?.let { listen ->
            key(listen.id) {
                HiddenListenReader(
                    destination = listen.destination,
                    listenId = listen.id,
                    viewModelStore = viewModel.hiddenListenStore(listen.id),
                    onStarted = { viewModel.onListenStarted(listen.id) },
                    onTrouble = { trouble -> viewModel.onListenTrouble(listen.id, trouble) },
                    onGone = { viewModel.hiddenListenGone(listen.id) },
                )
            }
        }
        HomeShell(
            currentTab = navigationState.selectedNavigationTab,
            onTabSelected = guardedTabSelected,
            showBottomBar = showBottomBar,
            showNavigationBar = showNavigationBar,
            showRail = !frameShowsTabs,
            selectedTabFocus = selectedTabFocus,
            frame = frame?.let {
                it to HomeFrameState(
                    navigation = navigationState,
                    firstBookLibrary = firstBookLibrary,
                    showBottomBar = showBottomBar,
                    onTabSelected = guardedTabSelected,
                    guarded = { onKeep, action -> leaveGuard.guarded(onKeep, action) },
                    navigate = { destination -> leaveGuard.guarded { intentDispatcher(HomeNavigationIntent.NavigateTo(destination)) } },
                    nowPlaying = nowPlayingInfo.takeIf { miniPlayerPlacement == MiniPlayerPlacement.Frame },
                    isPlaying = isAudioPlaying,
                    onPlayPause = { intentDispatcher(HomeNavigationIntent.ToggleMiniPlayerPlayPause) },
                    onOpenNowPlaying = openNowPlaying,
                    nowPlayingFocus = miniPlayerFocus,
                    activeTabFocus = selectedTabFocus,
                    isMiniPlayerExpanded = { openListening != null },
                    onAddServer = { leaveGuard.guarded { onAddServer(AddServerEntry.WebHeader) } },
                    currentlyReading = currentlyReading.takeIf { uiState.showContinueReading },
                    onContinueReading = {
                        currentlyReading?.let { book ->
                            leaveGuard.guarded {
                                intentDispatcher(
                                    HomeNavigationIntent.RequestOpenReader(
                                        serverId = book.serverId,
                                        bookUuid = book.bookUuid,
                                        bookType = book.bookType,
                                        bookTitle = book.bookTitle,
                                        listenMode = ListeningStopped.isHeld(book.bookUuid),
                                    ),
                                )
                            }
                        }
                    },
                )
            },
            snackbarHost = {
                DropboxSignInLostNotice(
                    onRetry = {
                        if (navigationState.currentDestination !is HomeDestination.Dropbox) {
                            leaveGuard.guarded { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox())) }
                        }
                    },
                ) {
                    EmberSnackbarHost(snackbarHostState)
                }
            },
            miniPlayer = {
                AnimatedMiniPlayer(
                    visible = miniPlayerPlacement == MiniPlayerPlacement.Floating,
                    audiobookHost = koinInject<AudiobookPlaybackHost>(),
                    nowPlayingInfo = nowPlayingInfo,
                    isPlaying = isAudioPlaying,
                    onPlayPauseClick = { intentDispatcher(HomeNavigationIntent.ToggleMiniPlayerPlayPause) },
                    onPlayerClick = openNowPlaying,
                    openFocus = miniPlayerFocus,
                    onRetry = {
                        miniPlayerDestination(nowPlayingInfo)?.let {
                            leaveGuard.guarded { intentDispatcher(HomeNavigationIntent.NavigateTo(it, startAudiobook = true)) }
                        }
                    },
                    onStopClick = { intentDispatcher(HomeNavigationIntent.StopMiniPlayerPlayback) },
                )
            },
        ) { paddingValues ->
            CompositionLocalProvider(LocalLeaveGuard provides leaveGuard) { HomeTabNavDisplay(
                navigationState = navigationState,
                onBack = { requestBack("system_back") },
                listenLoading = listenRequest?.isLoading == true,
                modifier = Modifier.padding(paddingValues),
                entryProvider = entryProvider {
                    val continueSeriesBook: (BookUiModel) -> Unit = { book ->
                        val savedFormat = currentlyReading
                            ?.takeIf { it.bookUuid == book.uuid && it.serverId == book.serverId }
                            ?.bookType
                        intentDispatcher(seriesContinueIntent(
                            serverId = book.serverId,
                            bookUuid = book.uuid,
                            title = book.title,
                            formats = setOfNotNull(
                                BookType.READALOUD.takeIf { book.hasReadaloud },
                                BookType.EBOOK.takeIf { book.hasEbook },
                                BookType.AUDIOBOOK.takeIf { book.hasAudiobook },
                            ),
                            savedFormat = savedFormat,
                        ))
                    }
                    val library: @Composable (HomeDestination.LibraryVisit?) -> Unit = { visit ->
                        val focused = visit?.libraryBookId
                        val compactLibrary = visit == null && LocalWindowWidthClass.current == WindowWidthClass.Compact &&
                            !LocalInListPane.current && !LocalListPaneChromeInFrame.current
                        val openDetails: (String, String) -> Unit = { server, uuid ->
                            if (server == LOCAL_SERVER_ID) viewModel.editionsSeen(listOf(uuid))
                            intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(server, uuid),
                                fromListPane = navigationState.currentBackStack.none { it is HomeDestination.LibraryVisit }))
                        }
                        val owner = if (focused == null) viewModel.ordinaryLibraryOwner else checkNotNull(LocalViewModelStoreOwner.current)
                        val booksListViewModel: BooksListViewModel = koinViewModel(viewModelStoreOwner = owner) { parametersOf(openDetails) }
                        LaunchedEffect(visit, closeSearchOnLibraryLink) {
                            if (visit == null && closeSearchOnLibraryLink) {
                                booksListViewModel.onIntent(BooksListIntent.OnSearchClosed)
                                closeSearchOnLibraryLink = false
                            }
                        }
                        val pending by viewModel.catalogueAdditions.collectAsState()
                        BooksListScreen(
                            viewModel = booksListViewModel,
                            onVisitBack = visit?.let { { requestBack("toolbar_back") } },
                            pendingAdditions = if (navigationState.currentDestination == (visit ?: HomeDestination.BooksList)) pending else emptyList(),
                            onEditionsSeen = viewModel::editionsSeen,
                            onShowAllBooks = { id -> navigationState.navigateTo(HomeDestination.LibraryVisit(id), popToExisting = false) },
                            libraryView = if (focused == null) libraryView else null,
                            bookToReveal = focused,
                            onLibraryViewChanged = { view ->
                                if (view == LibraryView.Series && !compactLibrary) {
                                    intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SeriesList))
                                } else if (focused == null) libraryView = view
                            },
                            onContinueSeries = continueSeriesBook,
                            scrollToTopRequest = navigationState.scrollToTopRequest(HomeTab.Library),
                            initialImportRequestId = openPhoneFilesRequestId,
                            onInitialImportRequestConsumed = onPhoneFilesRequestConsumed,
                            onOpenImportedBook = { bookUuid, importedType ->
                                intentDispatcher(openImportedBookIntent(bookUuid, importedType))
                            },
                            onSearchActiveChanged = { active -> isLibrarySearchActive = active },
                            onFirstBookLibraryChanged = { active -> firstBookLibrary = active },
                            onSelectionActiveChanged = { active -> isLibrarySelecting = active },
                            searchText = frame?.librarySearch(temporary = focused != null),
                            onSearchTextChanged = { frame?.onLibrarySearchChanged(it, temporary = focused != null) },
                            addBooksRequest = frame?.addBooksRequest,
                            onAddBooksRequestConsumed = { frame?.onAddBooksRequestConsumed(it) },
                            onNavigateToGetBooks = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSources))
                            },
                            onNavigateToAddBooks = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AddBooks))
                            },
                            dropboxCards = if (dropboxShelf.available && dropboxShelf.servers.isNotEmpty()) {
                                { firstBook ->
                                    val onReconnect: (String) -> Unit = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox(reconnectServerId = it))) }
                                    val onChooseFolder: (String) -> Unit = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox(pickServerId = it))) }
                                    if (firstBook) {
                                        DropboxFirstBookStatus(dropboxShelf, onReconnect, onChooseFolder)
                                    } else if (LocalWindowWidthClass.current == WindowWidthClass.Compact) {
                                        DropboxShelfStrip(dropboxShelf, onReconnect, onChooseFolder)
                                    } else {
                                        DropboxShelfCards(dropboxShelf, onReconnect, onChooseFolder)
                                    }
                                }
                            } else null,
                            onNavigateToLinkReview = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.LinkReview),
                                )
                            },
                            onNavigateToParrotCloud = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup),
                                )
                            },
                            onNavigateToBookDetail = openDetails,
                            headerContent = { books, bookProgressInfo ->
                                if (LocalWindowWidthClass.current != WindowWidthClass.Compact) {
                                    LibraryViewChips(
                                        seriesSelected = false, onBooks = {},
                                        onSeries = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SeriesList)) },
                                    )
                                }
                                ContinueSeriesShelf(
                                    onOpenBook = { serverId, bookUuid ->
                                        intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(serverId, bookUuid), fromListPane = true))
                                    },
                                )
                            },
                        )
                    }

                    entry<HomeDestination.BooksList> { library(null) }
                    entry<HomeDestination.LibraryVisit> { visit -> library(visit) }

                    entry<HomeDestination.HomeScreen> {
                        HomeScreen(
                            currentlyReading = currentlyReading,
                            showContinue = uiState.showContinueReading,
                            onContinue = { book ->
                                intentDispatcher(
                                    HomeNavigationIntent.RequestOpenReader(
                                        serverId = book.serverId,
                                        bookUuid = book.uuid,
                                        bookType = book.bookType,
                                        bookTitle = book.title,
                                        continueReadingEntryPoint = ContinueReadingEntryPoint.Shelf.value,
                                    ),
                                )
                            },
                            // The Listen icon (QA-BUG-0860): the reader opens only long enough to start the voice, then Home returns with the mini-player.
                            onListen = { book ->
                                intentDispatcher(
                                    HomeNavigationIntent.RequestOpenReader(
                                        serverId = book.serverId,
                                        bookUuid = book.uuid,
                                        bookType = book.bookType,
                                        bookTitle = book.title,
                                        continueReadingEntryPoint = ContinueReadingEntryPoint.Shelf.value,
                                        listenMode = true,
                                        homeListen = true,
                                    ),
                                )
                            },
                            onOpenLibrary = { onTabSelected(HomeTab.Library) },
                            onOpenBook = { serverId, bookUuid ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(serverId, bookUuid)))
                            },
                            // Parrot Cloud sign-in lives on Sync & backup until A7's Sync & sources.
                            onOpenCloud = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)) },
                            onOpenStatistics = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Statistics)) },
                            listenRequest = listenRequest,
                            onOpenTip = onOpenTip,
                        )
                    }

                    entry<HomeDestination.You> {
                        YouScreen(
                            accountStatus = rememberCloudAccountStatus(),
                            sourcesSummary = rememberConnectionsSummary(),
                            onOpenAccount = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup, fromListPane = true)) },
                            onOpenSources = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ServerManagement, fromListPane = true)) },
                            onOpenStatistics = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Statistics, fromListPane = true)) },
                            onOpenSettings = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AppSettings, fromListPane = true)) },
                        )
                    }

                    entry<HomeDestination.AddBooks> {
                        val visit = navigationState.activeAddBooksVisit
                        BooksListScreen(
                            addBooksPage = true,
                            onNavigateToBookDetail = { _, _ -> },
                            onCloseAddBooks = { requestBack("toolbar_back") },
                            addBooksVisit = visit,
                            keepNoticeOnLeave = { visit != null && visit == navigationState.activeAddBooksVisit },
                            addBooksNote = removedCatalogue?.let { AddBooksNote(catalogueRemovedNote(it), onDismiss = { removedCatalogue = null }) },
                            onOpenImportedBook = { bookUuid, importedType ->
                                intentDispatcher(openImportedBookIntent(bookUuid, importedType))
                            },
                            onNavigateToGetBooks = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSources))
                            },
                            onNavigateToAddServer = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ConnectSource)) },
                            yourSources = {
                                AddBooksSources(
                                    onOpen = { row ->
                                        openServerId = com.retro99.settings.ui.sources.addSourceServerToOpen(row)
                                        intentDispatcher(HomeNavigationIntent.NavigateTo(addSourceDestination(row)))
                                    },
                                    onConnect = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ConnectSource)) },
                                    failedLoginServerIds = failedExistingServerLoginIds,
                                )
                            },
                        )
                    }

                    entry<HomeDestination.SeriesList> {
                        SeriesListScreen(
                            libraryViews = { padding ->
                                if (LocalWindowWidthClass.current != WindowWidthClass.Compact) LibraryViewChips(
                                    seriesSelected = true, onBooks = { requestBack("library_view") }, onSeries = {}, horizontalPadding = padding,
                                ) else LibraryViews(LibraryView.Series, { view ->
                                    if (view != LibraryView.Series) {
                                        libraryView = view
                                        navigationState.showTabRoot(HomeTab.Library)
                                    }
                                })
                            },
                            onConnectServer = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ServerManagement)) },
                            onOpenLibrary = { navigationState.showTabRoot(HomeTab.Library) },
                            onNavigateToSeriesDetail = { series ->
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(
                                        HomeDestination.SeriesDetail(
                                            seriesUuid = series.uuid,
                                            seriesName = series.name,
                                        )
                                    )
                                )
                            },
                        )
                    }

                    entry<HomeDestination.SeriesDetail> { destination ->
                        SeriesDetailScreen(
                            seriesUuid = destination.seriesUuid,
                            seriesName = destination.seriesName,
                            onNavigateToBookDetail = { book ->
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(
                                        HomeDestination.BookDetail(
                                            serverId = book.serverId,
                                            bookUuid = book.uuid,
                                        ),
                                    )
                                )
                            },
                            onBack = { requestBack("toolbar_back") },
                            onOpenSeriesList = { navigationState.openSeriesList() },
                            onContinue = continueSeriesBook,
                        )
                    }

                    entry<HomeDestination.BookDetail> { destination ->
                        val compactLibrary = LocalWindowWidthClass.current == WindowWidthClass.Compact &&
                            !LocalInListPane.current && !LocalListPaneChromeInFrame.current
                        BookDetailScreen(
                            kosyncAccounts = koinInject<KosyncAccounts>(),
                            hardcover = koinInject<com.retro99.hardcover.HardcoverService>(),
                            bottomNavigationHeight = paddingValues.calculateBottomPadding(),
                            onOpenLibrary = { view ->
                                if (compactLibrary) {
                                    libraryView = view
                                    closeSearchOnLibraryLink = true
                                }
                                navigationState.showTabRoot(HomeTab.Library)
                            },
                            onAddBooks = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AddBooks)) },
                            serverId = destination.serverId,
                            bookUuid = destination.bookUuid,
                            onNavigateToReader = {
                                    serverId, bookUuid, bookType, bookTitle,
                                    linkedResumeResolved, listenMode ->
                                intentDispatcher(
                                    HomeNavigationIntent.RequestOpenReader(
                                        serverId = serverId,
                                        bookUuid = bookUuid,
                                        bookType = bookType,
                                        bookTitle = bookTitle,
                                        linkedResumeResolved = linkedResumeResolved,
                                        listenMode = listenMode,
                                    )
                                )
                            },
                            onNavigateToSeriesDetail = { seriesUuid, seriesName ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(seriesPageFromBook(frame, seriesUuid, seriesName)))
                            },
                            onBack = { requestBack("toolbar_back") },
                            onNavigateToPositions = { serverId, bookUuid, bookTitle ->
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(
                                        HomeDestination.Positions(
                                            serverId = serverId,
                                            bookUuid = bookUuid,
                                            bookTitle = bookTitle,
                                        ),
                                    ),
                                )
                            },
                            onNavigateToLinkPicker = { serverId, bookUuid ->
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(
                                        HomeDestination.LinkPicker(
                                            serverId = serverId,
                                            bookUuid = bookUuid,
                                        ),
                                    ),
                                )
                            },
                            onNavigateToBookDetail = { serverId, bookUuid ->
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(
                                        HomeDestination.BookDetail(
                                            serverId = serverId,
                                            bookUuid = bookUuid,
                                        ),
                                    ),
                                )
                            },
                            onNavigateToServers = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(
                                    HomeDestination.ServerManagement,
                                ))
                            },
                            onNavigateToSavedItems = { key ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.NotesHighlights(key)))
                            },
                            topBarActions = { frame?.BookPageActions(destination.serverId, destination.bookUuid) },
                            onNavigateToEditDetails = { serverId, bookUuid ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.EditDetails(serverId, bookUuid)))
                            },
                        )
                    }

                    entry<HomeDestination.EditDetails> { destination ->
                        EditDetailsScreen(
                            serverId = destination.serverId,
                            bookUuid = destination.bookUuid,
                            onDone = { requestBack("toolbar_back") },
                        )
                    }

                    entry<HomeDestination.NotesHighlights> { destination ->
                        NotesHighlightsScreen(
                            bookKey = destination.bookKey,
                            showBack = notesPageShowsBack(navigationState.currentTab, destination),
                            onBack = { requestBack("toolbar_back") },
                            onOpenReader = { serverId, bookUuid, bookType ->
                                intentDispatcher(HomeNavigationIntent.RequestOpenReader(serverId, bookUuid, bookType))
                            },
                            onOpenBookDetail = { serverId, bookUuid ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(serverId, bookUuid)))
                            },
                            onSignIn = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup))
                            },
                            onOpenSources = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ServerManagement))
                            },
                        )
                    }

                    entry<HomeDestination.LinkReview> {
                        LinkReviewScreen(onBack = { requestBack("toolbar_back") })
                    }

                    entry<HomeDestination.Dropbox> { destination ->
                        DropboxFlow(
                            onClose = { requestBack("toolbar_back") },
                            onFinished = { requestBack("toolbar_back") },
                            reconnectServerId = destination.reconnectServerId,
                            pickServerId = destination.pickServerId,
                            forAudio = destination.forAudio,
                        )
                    }

                    entry<HomeDestination.ConnectSource> {
                        ConnectSourceScreen(
                            connectedCount = com.retro99.settings.ui.sources.rememberConnectedSourceCount(),
                            onBack = { requestBack("toolbar_back") },
                            onChoose = { kind ->
                                when (kind) {
                                    ConnectSourceKind.Opds -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AddCatalogue()))
                                    ConnectSourceKind.Webdav -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AddCatalogue(webdav = true)))
                                    ConnectSourceKind.Dropbox -> navigationState.replaceCurrent(HomeDestination.Dropbox())
                                    // The login screen is the app's own: leave the chooser first, so Back and success return to where this was opened.
                                    ConnectSourceKind.Audiobookshelf -> { navigationState.finishAddFlow(null); onAddServer(AddServerEntry.ConnectAudiobookshelf) }
                                    ConnectSourceKind.Storyteller -> { navigationState.finishAddFlow(null); onAddServer(AddServerEntry.ConnectStoryteller) }
                                }
                            },
                            webdav = catalogueWebdavAvailable(),
                            dropbox = dropboxShelf.canConnect,
                            focusKind = discardedSource,
                            onFocusHandled = { discardedSource = null },
                        )
                    }

                    entry<HomeDestination.AddCatalogue> { destination ->
                        CatalogueStandaloneAddScreen(
                            onBack = { requestBack("toolbar_back") },
                            // A catalogue opens, and Back from it goes to where Connect a source was opened; a WebDAV server just returns there.
                            onCatalogueAdded = { sourceId ->
                                navigationState.finishAddFlow(if (destination.webdav) null else HomeDestination.CatalogueBrowse(sourceId))
                            },
                            kind = if (destination.webdav) ServerType.Webdav else ServerType.Opds,
                            onDiscarded = { discardedSource = if (destination.webdav) ConnectSourceKind.Webdav else ConnectSourceKind.Opds },
                        )
                    }

                    entry<HomeDestination.CatalogueSources> {
                        CatalogueSourcesScreen(
                            onBack = { requestBack("toolbar_back") },
                            onBrowseCatalogue = { sourceId ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueBrowse(sourceId)))
                            },
                            onDownloads = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueDownloads))
                            },
                            onCatalogueSettings = { sourceId ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSettings(sourceId)))
                            },
                            onConnect = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.AddCatalogue())) },
                            starterBooks = {
                                StarterBooksRow(
                                    onOpenCatalogue = { sourceId, pageRef ->
                                        intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueBrowse(sourceId, pageRef)))
                                    },
                                    onGetBooks = {},
                                )
                            },
                            onPresetOpen = { presetId -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.FreeBooksPreset(presetId))) },
                        )
                    }

                    entry<HomeDestination.FreeBooksPreset> { destination ->
                        CatalogueSourcesScreen(
                            presetId = destination.presetId,
                            onBack = { requestBack("toolbar_back") },
                            // A preset added from its page: Back from the catalogue returns to the Free books list, not to the page.
                            onBrowseCatalogue = { sourceId -> navigationState.replaceCurrent(HomeDestination.CatalogueBrowse(sourceId)) },
                        )
                    }

                    entry<HomeDestination.CatalogueBrowse> { destination ->
                        CatalogueBrowseScreen(
                            sourceId = destination.sourceId,
                            targetRef = destination.targetRef,
                            onBack = { requestBack("toolbar_back") },
                            onOpenPage = { reference ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueBrowse(destination.sourceId, reference)))
                            },
                            onOpenBook = { reference ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CataloguePublication(destination.sourceId, reference)))
                            },
                            // The page turned out to be one book: Back from the book skips it.
                            onReplaceWithBook = { reference ->
                                navigationState.replaceCurrent(HomeDestination.CataloguePublication(destination.sourceId, reference))
                            },
                            onCatalogueSettings = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSettings(destination.sourceId)))
                            },
                        )
                    }

                    entry<HomeDestination.CataloguePublication> { destination ->
                        CataloguePublicationScreen(
                            sourceId = destination.sourceId,
                            publicationRef = destination.publicationRef,
                            onBack = { requestBack("toolbar_back") },
                            onCatalogueRoot = { navigationState.replaceCurrent(HomeDestination.CatalogueBrowse(destination.sourceId)) },
                            onRead = { bookId, audiobook -> intentDispatcher(openImportedBookIntent(bookId, if (audiobook) BookType.AUDIOBOOK else BookType.EBOOK)) },
                            onCatalogueSettings = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSettings(destination.sourceId))) },
                        )
                    }

                    entry<HomeDestination.CatalogueDownloads> {
                        CatalogueDownloadsScreen(onBack = { requestBack("toolbar_back") },
                            onRead = { bookId -> intentDispatcher(HomeNavigationIntent.RequestOpenLibraryBook(bookId)) })
                    }

                    entry<HomeDestination.CatalogueSettings> { destination ->
                        CatalogueSettingsScreen(
                            sourceId = destination.sourceId,
                            initiallyEditAccount = destination.editAccount,
                            onBack = { requestBack("toolbar_back") },
                            onBrowse = { sourceId -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueBrowse(sourceId))) },
                            onRemoved = { removal ->
                                removedCatalogue = removal
                                navigationState.showAddBooksAfterRemoval()
                            },
                        )
                    }

                    entry<HomeDestination.Positions> { destination ->
                        PositionsScreen(
                            serverId = destination.serverId,
                            bookUuid = destination.bookUuid,
                            bookTitle = destination.bookTitle,
                            onBack = { requestBack("toolbar_back") },
                            onOpenVersion = { serverId, uuid ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(
                                    HomeDestination.BookDetail(serverId = serverId, bookUuid = uuid),
                                ))
                            },
                        )
                    }

                    entry<HomeDestination.LinkPicker> { destination ->
                        LinkPickerScreen(
                            serverId = destination.serverId,
                            bookUuid = destination.bookUuid,
                            onBack = { requestBack("toolbar_back") },
                        )
                    }

                    entry<HomeDestination.Reader> { destination ->
                        if (destination.opensAudiobookPlayer()) {
                            AudiobookPlayerScreen(
                                serverId = destination.serverId,
                                bookUuid = destination.bookUuid,
                                readerOpenEntryPoint = destination.readerOpenEntryPoint,
                                readerOpenCorrelationId = destination.readerOpenCorrelationId,
                                onClose = { requestBack("close_button") },
                                consumeStartRequest = { viewModel.consumeAudiobookStart(destination) },
                                onOpenBookDetails = {
                                    val details = HomeDestination.BookDetail(destination.serverId, destination.bookUuid)
                                    val alreadyBelow = navigationState.backDestination == details
                                    requestBack("close_button")
                                    if (!alreadyBelow) intentDispatcher(HomeNavigationIntent.NavigateTo(details))
                                },
                            )
                        } else {
                            // Taken once on opening: the back stack changes under the reader as it leaves.
                            val backPlace = remember(destination) { navigationState.backDestination.readerBackPlace() }
                            CompositionLocalProvider(
                                LocalReaderBackPlace provides backPlace,
                                LocalReaderOpenAppearance provides { selectSettingsSection(SettingsSection.Appearance) },
                                // The title opens this book's details over the reader; Back and Read both come back to it.
                                LocalReaderOpenDetails provides {
                                    intentDispatcher(
                                        HomeNavigationIntent.NavigateTo(HomeDestination.BookDetail(destination.serverId, destination.bookUuid)),
                                    )
                                },
                            ) {
                                ReaderScreen(
                                    serverId = destination.serverId,
                                    bookUuid = destination.bookUuid,
                                    bookType = destination.bookType,
                                    isLastBookOnLaunch = destination.isLastBookOnLaunch,
                                    readerOpenEntryPoint = destination.readerOpenEntryPoint,
                                    readerOpenCorrelationId = destination.readerOpenCorrelationId,
                                    linkedResumeResolved = destination.linkedResumeResolved,
                                    listenMode = destination.listenMode,
                                    listenWithDeviceVoice = destination.listenWithDeviceVoice,
                                    showListeningControls = destination.showListeningControls,
                                    onComparePositions = {
                                        intentDispatcher(
                                            HomeNavigationIntent.NavigateTo(
                                                HomeDestination.Positions(
                                                    serverId = destination.serverId,
                                                    bookUuid = destination.bookUuid,
                                                ),
                                            ),
                                        )
                                    },
                                    onClose = { closeSource ->
                                        if (closeSource == ReaderCloseSource.MissingCopyLibrary) {
                                            navigationState.showTabRoot(HomeTab.Library)
                                        } else {
                                            requestBack(closeSource.entryPoint)
                                        }
                                    },
                                    onSettingsClick = {
                                        intentDispatcher(
                                            HomeNavigationIntent.NavigateTo(HomeDestination.Settings)
                                        )
                                    },
                                    // "Manage storage" on the prepared-chapter row.
                                    // SyncAndBackup is where CloudAccountScreen lives.
                                    onManageCloudStorage = {
                                        intentDispatcher(
                                            HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)
                                        )
                                    },
                                    onOpenCloudUploadConsent = {
                                        opensUploadConsent = true
                                        intentDispatcher(
                                            HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)
                                        )
                                    },
                                    onOpenDropbox = { reconnectServerId ->
                                        intentDispatcher(
                                            HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox(reconnectServerId = reconnectServerId, forAudio = true))
                                        )
                                    },
                                )
                            }
                        }
                    }

                    entry<HomeDestination.Settings> {
                        settingsSubscreen(HomeDestination.Settings) { inPane ->
                            SettingsScreen(
                                onClose = if (inPane) null else ({ requestBack("close_button") }),
                                preview = { settings, showReadAloudHighlight, previewModifier ->
                                    ReaderSettingsPreview(
                                        settings = settings,
                                        showReadAloudHighlight = showReadAloudHighlight,
                                        modifier = previewModifier,
                                    )
                                },
                                showTitle = !inPane,
                                pageTitle = stringResource(StringRes.app_settings_reader_settings),
                            )
                        }
                    }

                    entry<HomeDestination.RecapSettings> {
                        settingsSubscreen(HomeDestination.RecapSettings) { inPane ->
                            if (inPane) {
                                RecapSettingsPage(onSignIn = signInFromSettings)
                            } else {
                                RecapSettingsSheet(
                                    onDismiss = { requestBack("toolbar_back") },
                                    onSignIn = signInFromSettings,
                                )
                            }
                        }
                    }

                    entry<HomeDestination.AppSettings> {
                        AppSettingsScreen(
                            onBack = { requestBack("toolbar_back") },
                            onNavigateToReaderSettings = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.Settings)
                                )
                            },
                            onNavigateToDiagnostics = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.Diagnostics)
                                )
                            },
                            onNavigateToSources = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ServerManagement))
                            },
                            onSelectSection = selectSettingsSection,
                            onNavigateToRecaps = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.RecapSettings))
                            },
                        )
                    }

                    entry<HomeDestination.SettingsSectionPage> { page ->
                        AppSettingsScreen(
                            onBack = { requestBack("toolbar_back") },
                            section = page.section,
                            onNavigateToReaderSettings = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.Settings)
                                )
                            },
                            onNavigateToDiagnostics = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.Diagnostics)
                                )
                            },
                            onNavigateToSources = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.ServerManagement))
                            },
                            onSelectSection = selectSettingsSection,
                            onNavigateToRecaps = {
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.RecapSettings))
                            },
                        )
                    }

                    entry<HomeDestination.ServerManagement> {
                        settingsSubscreen(HomeDestination.ServerManagement) { inPane ->
                        ServerManagementScreen(
                            keptIntegrations = rememberKeptIntegrations(),
                            sourceRow = { key ->
                                com.retro99.home.ui.you.IntegrationSourceRow(key,
                                    onCloud = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)) },
                                    onDropbox = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox())) },
                                    onKosync = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.KosyncSync)) },
                                    onReadwise = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Readwise)) },
                                    onHardcover = { intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Hardcover)) },
                                )
                            },
                            onBrowseCatalogue = { sourceId -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueBrowse(sourceId))) },
                            onCatalogueSettings = { sourceId, editAccount -> intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CatalogueSettings(sourceId, editAccount))) },
                            onDropboxFlow = { reconnect, pick ->
                                intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.Dropbox(reconnect, pick)))
                            },
                            onNavigateToLogin = onNavigateToLogin,
                            failedLoginServerIds = failedExistingServerLoginIds,
                            alreadyAddedServerId = showServerId,
                            onAlreadyAddedServerShown = onShowServerConsumed,
                            openServerId = openServerId,
                            onOpenServerShown = { openServerId = null },
                            onBack = { requestBack("toolbar_back") },
                            onOpenSyncAndBackup = {
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)
                                )
                            },
                            onSignOutOfParrotCloud = {
                                opensCloudSignOut = true
                                intentDispatcher(
                                    HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)
                                )
                            },
                            stopPlaybackForServer = { serverId, operationContext ->
                                viewModel.stopPlaybackForServer(serverId, operationContext)
                            },
                            modifier = Modifier,
                            showTitle = !inPane,
                        )
                        }
                    }

                    entry<HomeDestination.Diagnostics> {
                        settingsSubscreen(HomeDestination.Diagnostics) { inPane ->
                            DiagnosticsScreen(
                                onBack = { requestBack("toolbar_back") },
                                showTitle = !inPane,
                            )
                        }
                    }

                    entry<HomeDestination.Readwise> {
                        settingsSubscreen(HomeDestination.Readwise) { inPane ->
                            ReadwiseScreen(onBack = { requestBack("toolbar_back") }, showTitle = !inPane)
                        }
                    }

                    entry<HomeDestination.Hardcover> {
                        settingsSubscreen(HomeDestination.Hardcover) { inPane ->
                            HardcoverScreen(onBack = { requestBack("toolbar_back") }, showTitle = !inPane)
                        }
                    }

                    entry<HomeDestination.KosyncSync> {
                        settingsSubscreen(HomeDestination.KosyncSync) { inPane ->
                            KosyncSettingsScreen(onBack = { requestBack("toolbar_back") }, showTitle = !inPane)
                        }
                    }

                    entry<HomeDestination.SyncAndBackup> {
                        // A request never acted on (expired session, user left first) must not wait for a later visit.
                        DisposableEffect(Unit) {
                            onDispose {
                                opensCloudSignOut = false
                                settingsSignInPending = false
                            }
                        }
                        settingsSubscreen(HomeDestination.SyncAndBackup) { inPane ->
                            CloudAccountScreen(
                                onBack = { requestBack("toolbar_back") },
                                onAuthenticated = if (settingsSignInPending) ({
                                    settingsSignInPending = false
                                    requestBack("settings_sign_in_complete")
                                }) else null,
                                initialAutoBackupConsent = opensUploadConsent,
                                onInitialAutoBackupConsentShown = { opensUploadConsent = false },
                                initialSignOut = opensCloudSignOut,
                                onInitialSignOutShown = { opensCloudSignOut = false },
                                showTitle = !inPane,
                                onOpenPreparedAudio = {
                                    intentDispatcher(HomeNavigationIntent.NavigateTo(HomeDestination.CloudPreparedAudio))
                                },
                            )
                        }
                    }

                    entry<HomeDestination.CloudPreparedAudio> {
                        settingsSubscreen(HomeDestination.CloudPreparedAudio) { inPane ->
                            CloudPreparedAudioScreen(
                                onBack = { requestBack("toolbar_back") },
                                showTitle = !inPane,
                                onSignIn = signInFromSettings,
                            )
                        }
                    }

                    entry<HomeDestination.Statistics> {
                        StatisticsScreen(
                            onBack = { requestBack("toolbar_back") },
                            onSignIn = { viewModel.onIntent(HomeNavigationIntent.NavigateTo(HomeDestination.SyncAndBackup)) },
                            // Back arrow only makes sense when Statistics is pushed onto a stack;
                            // as a tab root it is the root of its own tab.
                            showBack = navigationState.currentBackStack.size > 1,
                        )
                    }
                },
            ) }
        }

        // Draggable floating bubble for Continue Reading
        // Only show when position is loaded (not null) to avoid flicker.
        // It stays off settings-style screens (they carry toggles and rows the
        // bubble would otherwise cover) and off the reader.
        val bubblePosition = uiState.bubblePosition
        // On wide windows the bubble keeps clear of the rail: the rail's 80 dp plus the cutout beside it.
        val railShown = showBottomBar && currentWideLayout(siteHeader = frameShowsTabs).nav == NavPlacement.Rail
        val railWidth = HomeRailWidth + WindowInsets.displayCutout.only(WindowInsetsSides.Start)
            .asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
        if (!isInReader &&
            currentDestination !is HomeDestination.BooksList && currentDestination !is HomeDestination.LibraryVisit &&
            currentDestination?.hidesContinueBubble != true &&
            currentlyReading != null &&
            bubblePosition != null &&
            uiState.showContinueReading
        ) {
            DraggableFloatingBubble(
                modifier = Modifier.fillMaxSize(),
                initialSide = bubblePosition.toBubbleSide(),
                initialYFraction = bubblePosition.yFraction,
                edgePadding = 16f,
                startInset = if (railShown) with(LocalDensity.current) { railWidth.toPx() } else 0f,
                onPositionChanged = { side, yFraction ->
                    intentDispatcher(HomeNavigationIntent.UpdateBubblePosition(side, yFraction))
                },
            ) {
                ContinueReadingBubble(
                    currentlyReading = currentlyReading,
                    onClick = {
                        intentDispatcher(
                            HomeNavigationIntent.RequestOpenReader(
                                serverId = currentlyReading.serverId,
                                bookUuid = currentlyReading.bookUuid,
                                bookType = currentlyReading.bookType,
                                bookTitle = currentlyReading.bookTitle,
                                continueReadingEntryPoint = ContinueReadingEntryPoint.FloatingBubble.value,
                            )
                        )
                    },
                )
            }
        }

        replacementTitle?.let { title ->
            val announcement = stringResource(StringRes.mini_player_listening_changed, title)
            Box(Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announcement
            })
        }
        MiniPlayerListening(
            opened = openListening,
            wide = frameShowsTabs && LocalWindowWidthClass.current != WindowWidthClass.Compact,
            onClose = closeListening,
            onOpenBook = { book ->
                miniPlayerDestination(book)?.let { destination ->
                    leaveGuard.guarded {
                        val session = book.listeningSession
                        if (openListening?.listeningSession == session && nowPlaying.nowPlayingInfo.value?.listeningSession == session) {
                            openListening = null
                            intentDispatcher(HomeNavigationIntent.NavigateTo(destination))
                        }
                    }
                }
            },
            onSessionChanged = { book ->
                replacementTitle = book.bookTitle
                closeListening()
            },
        )

        // Playback conflict dialog
        uiState.playbackConflictDialog?.let { dialogState ->
            PlaybackConflictDialog(
                state = dialogState,
                onStopAndOpen = { intentDispatcher(HomeNavigationIntent.PlaybackConflictStopAndOpen) },
                onDismiss = { intentDispatcher(HomeNavigationIntent.PlaybackConflictDismiss) },
            )
        }

        if (isProfileOperationTapShielded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isProfileOperationTapShielded) {
                        awaitPointerEventScope {
                            while (isProfileOperationTapShielded) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

private val HomeRailWidth = 80.dp

/**
 * The home tabs' frame: on Compact windows today's Scaffold with the mini player above the
 * bottom bar; on wider windows the rail on the left, the mini player at most 640 dp wide and
 * centred at the bottom of the content. Stateless, so the screenshot tests render the real one.
 * [showNavigationBar] hides only the bottom bar (Library search); the rail stays.
 * One tree for every width: iPhone rotation and web resizing cross 600 dp without recreating
 * anything, and moving [content] would clear every tab's ViewModels and cancel their work.
 */
@Composable
internal fun HomeShell(
    currentTab: HomeTab?,
    onTabSelected: (HomeTab) -> Unit,
    showBottomBar: Boolean,
    showNavigationBar: Boolean,
    snackbarHost: @Composable () -> Unit,
    miniPlayer: @Composable () -> Unit,
    /** Off while web's site header shows the tabs ([HomeFrame]). */
    showRail: Boolean = true,
    /** Web's site frame, drawn around the shell; the shell stays at the same place in the tree. */
    frame: Pair<HomeFrame, HomeFrameState>? = null,
    selectedTabFocus: FocusRequester? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (frame != null) {
        frame.first.Frame(frame.second) {
            HomeShell(currentTab, onTabSelected, showBottomBar, showNavigationBar, snackbarHost, miniPlayer, showRail, null, selectedTabFocus, content)
        }
        return
    }
    val nav = currentWideLayout(siteHeader = !showRail).nav
    val compact = nav == NavPlacement.BottomBar
    Row(modifier = Modifier.fillMaxSize()) {
        if (nav == NavPlacement.Rail && showBottomBar) {
            HomeNavigationRail(currentTab, onTabSelected, selectedTabFocus)
        }
        val railShown = nav == NavPlacement.Rail && showBottomBar
        Scaffold(
            // The rail already pads for the cutout at its edge; the page beside it must not take it again (QA-BUG-1096).
            modifier = Modifier.weight(1f).then(
                if (railShown) Modifier.consumeWindowInsets(WindowInsets.displayCutout.only(WindowInsetsSides.Start)) else Modifier,
            ),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = snackbarHost,
            bottomBar = {
                if (showBottomBar) {
                    CompositionLocalProvider(LocalColumnAlignment provides Alignment.CenterHorizontally) {
                        Column(modifier = if (compact) Modifier else Modifier.centredMaxWidth(640.dp)) {
                            miniPlayer()
                            if (compact && showNavigationBar) {
                                HomeBottomNavigationBar(currentTab, onTabSelected, selectedTabFocus)
                            }
                        }
                    }
                }
            },
            content = { padding ->
                // The bar's height is already padding; without this the keyboard inset is taken again below it.
                val keyboardOverBar = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() - WindowInsets.navigationBars.getBottom(this).toDp() }
                    .coerceIn(0.dp, padding.calculateBottomPadding())
                Box(Modifier.fillMaxSize().consumeWindowInsets(PaddingValues(bottom = keyboardOverBar))) { content(padding) }
            },
        )
    }
}

private val RAIL_TAB_MIN_HEIGHT = 56.dp

/** The bottom bar's tabs stacked on the left of a wide window, clear of the status bar and cutout. */
@Composable
private fun HomeNavigationRail(
    currentTab: HomeTab?,
    onTabSelected: (HomeTab) -> Unit,
    selectedTabFocus: FocusRequester?,
) {
    val colors = Ember.colors
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .background(colors.nav)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
            .width(HomeRailWidth),
    ) {
        // Clear of the gesture bar too (QA-BUG-2378), and the tabs share a short screen's height instead of running under it.
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val tabHeight = ((maxHeight - 8.dp) / HomeTab.entries.size).coerceIn(RAIL_TAB_MIN_HEIGHT, 72.dp)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp)
                    .selectableGroup(),
            ) {
                val labelMode = tabLabelMode(HomeRailWidth)
                HomeTab.entries.forEach { tab ->
                    HomeTabItem(
                        tab = tab,
                        selected = currentTab == tab,
                        onClick = { onTabSelected(tab) },
                        modifier = Modifier.fillMaxWidth().height(tabHeight),
                        labelMode = labelMode,
                        focus = selectedTabFocus.takeIf { currentTab == tab },
                    )
                }
            }
        }
        VerticalDivider(
            modifier = Modifier.align(Alignment.CenterEnd),
            thickness = Ember.style.border,
            color = colors.line,
        )
    }
}

@Composable
private fun HomeBottomNavigationBar(
    currentTab: HomeTab?,
    onTabSelected: (HomeTab) -> Unit,
    selectedTabFocus: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style

    Column(modifier = modifier.background(colors.nav)) {
        HorizontalDivider(thickness = style.border, color = colors.line)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val labelMode = tabLabelMode(maxWidth / HomeTab.entries.size)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp)
                    .height(IntrinsicSize.Min)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HomeTab.entries.forEach { tab ->
                    HomeTabItem(
                        tab = tab,
                        selected = currentTab == tab,
                        onClick = { onTabSelected(tab) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        labelMode = labelMode,
                        focus = selectedTabFocus.takeIf { currentTab == tab },
                    )
                }
            }
        }
    }
}

/** How the tab labels are shown at the user's text size. Text is never capped (WCAG 1.4.4). */
internal enum class TabLabelMode { OneLine, TwoLines, IconsOnly }

/**
 * One label in a cell [cellPx] wide with [paddingPx] each side: on one line when its [wholePx] fits, on two when
 * every word fits and the whole fits twice, else icons only (a single long word cannot wrap).
 */
internal fun tabLabelMode(wholePx: Int, longestWordPx: Int, cellPx: Int, paddingPx: Int): TabLabelMode {
    val available = cellPx - 2 * paddingPx
    return when {
        wholePx <= available -> TabLabelMode.OneLine
        longestWordPx <= available && wholePx <= 2 * available -> TabLabelMode.TwoLines
        else -> TabLabelMode.IconsOnly
    }
}

/** The bar shows every label the same way: the hardest one decides. */
internal fun worstTabLabelMode(modes: List<TabLabelMode>): TabLabelMode = modes.maxByOrNull { it.ordinal } ?: TabLabelMode.OneLine

@Composable
private fun tabLabelMode(cellWidth: Dp): TabLabelMode {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = Ember.type.navLabel
    val labels = HomeTab.entries.map { tab -> stringResource(tab.labelRes) }
    return remember(labels, cellWidth, density, style) {
        val cellPx = with(density) { cellWidth.roundToPx() }
        val paddingPx = with(density) { 4.dp.roundToPx() }
        fun width(text: String) = measurer.measure(text, style, maxLines = 1, softWrap = false, density = density).size.width
        worstTabLabelMode(
            labels.map { label ->
                tabLabelMode(width(label), label.split(' ').maxOf { word -> width(word) }, cellPx, paddingPx)
            },
        )
    }
}

/** One tab, shared by the bottom bar and the rail: icon pill, then the label. */
@Composable
private fun HomeTabItem(
    tab: HomeTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** How the label shows at this text size; icons only still names each tab for screen readers. */
    labelMode: TabLabelMode = TabLabelMode.OneLine,
    focus: FocusRequester? = null,
) {
    val colors = Ember.colors
    val style = Ember.style
    val name = stringResource(tab.labelRes)
    Column(
        modifier = modifier
            // Inside the cell: neighbouring tabs and the rail's edge would cover a ring outside it.
            .emberFocusRing(RoundedCornerShape(16.dp), offset = (-4).dp)
            // The web's crawlable link to the Saved page, which Settings' Saved row used to carry (QA-BUG-2340 2400).
            .siteLink(if (tab == HomeTab.Saved) PageAddress.NOTES else null)
            .then(focus?.let { Modifier.focusRequester(it) } ?: Modifier)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .then(if (labelMode != TabLabelMode.IconsOnly) Modifier else Modifier.semantics { contentDescription = name }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 28.dp)
                .clipFill(if (selected) colors.navActive else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = if (selected) colors.navActiveContent else colors.ink2,
            )
        }
        if (labelMode != TabLabelMode.IconsOnly) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(tab.labelRes),
                style = Ember.type.navLabel,
                maxLines = if (labelMode == TabLabelMode.TwoLines) 2 else 1,
                textAlign = if (labelMode == TabLabelMode.TwoLines) TextAlign.Center else TextAlign.Unspecified,
                overflow = TextOverflow.Ellipsis,
                color = when {
                    !selected -> colors.ink2
                    style.progressOutlined -> colors.ink
                    else -> colors.navActiveContent
                },
            )
        }
    }
}

/**
 * Whether opening a page already in the tab's stack pops back to it. Not on the web at any width
 * (any [HomeFrame]): the browser's history walks every page, and a pop of several pages would leave
 * it out of step with the stack (SiteAddress steps the history back one page only).
 */
internal fun popsBackToRepeats(frame: HomeFrame?): Boolean = frame == null

/**
 * The series page a book's series link opens: the Series tab's own page for that name, so the two
 * routes are one page (a repeat pops back) and one address. The series page finds its books by
 * name alone. shortcut: when books spell one series differently (case, inner spaces), the tab's
 * row takes one spelling and a book with another still opens a second page; pass the browse
 * entry's name if that shows up.
 */
internal fun seriesPageFromBook(frame: HomeFrame?, seriesUuid: String, seriesName: String) =
    if (frame == null) HomeDestination.SeriesDetail(seriesBrowseKey(seriesName), seriesName.trim())
    // The web never pops back, so the link keeps main's own page and address (shell.js would step back to the row's).
    else HomeDestination.SeriesDetail(seriesUuid = seriesUuid, seriesName = seriesName)

/** Whether tapping the tab on screen takes a deep page back to the tab's top screen: not on the web, for the same reason. */
internal fun reselectPopsToRoot(frame: HomeFrame?): Boolean = frame == null

/** The back arrow on Notes & highlights: all but the Saved tab's own root. */
internal fun notesPageShowsBack(tab: HomeTab, page: HomeDestination.NotesHighlights): Boolean =
    tab != HomeTab.Saved || page != HomeTab.Saved.startDestination

/** Whether a deleted library book's pages leave the tabs: not on the web, whose browser history keeps every page (as on main). */
internal fun dropsDeletedBooksPages(frame: HomeFrame?): Boolean = frame == null

package com.retro99.parrot.navigation

import co.touchlab.kermit.Logger
import com.retro99.home.ui.deeplink.DeepLinkDestination
import com.retro99.home.ui.deeplink.DeepLinkHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import com.retro99.base.server.ServerType
import androidx.lifecycle.viewModelScope
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ProductUsage
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.NavigationAnalyticsEvent
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.analytics.api.ScreenViewTracker
import com.retro99.auth.domain.usecase.CheckAuthStateUseCase
import com.retro99.base.ui.BaseViewModel
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.launch
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.onboarding.domain.DebugOnboarding
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.ui.DebugOnboardingKey
import com.retro99.onboarding.ui.VoiceDownloadHub
import com.retro99.parrot.shouldShowOnboarding
import com.retro99.preferences.api.Preferences

@KoinViewModel
class RootNavigationViewModel(
    private val checkAuthStateUseCase: CheckAuthStateUseCase,
    @Provided private val analytics: Analytics,
    @Provided private val productUsage: ProductUsage,
    @Provided private val preferences: Preferences,
    @Provided private val buildConfig: BuildConfig,
    @Provided private val voiceDownloads: VoiceDownloadHub,
    @Provided private val deepLinkHandler: DeepLinkHandler,
) : BaseViewModel<RootNavigationState, RootNavigationIntent>(RootNavigationState()) {

    private var nextHomeEntryId = 0L

    /** The one `screen_view` sender: every navigation layer reports the screen it shows here. */
    val screenViews = ScreenViewTracker(analytics)
    private val homeExposureGate = HomeExposureGate()

    init {
        productUsage.appLaunched()
        voiceDownloads.resumeOnLaunch()
        checkAuthState()
        takeBooksOpenedDuringSetup()
    }

    /**
     * Only Home listens for a book opened from another app; during setup this does, so the book opens now (QA-BUG-NEW-setup-open-1).
     * Listening stops once setup is gone, so Home alone gets the next one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun takeBooksOpenedDuringSetup() {
        viewState.map { it.backStack.setupShowing() }.distinctUntilChanged()
            .flatMapLatest { showing -> if (showing) deepLinkHandler.navigationEvents else emptyFlow() }
            .onEach { destination ->
                if (destination !is DeepLinkDestination.Reader) return@onEach
                Logger.d(tag = "ParrotOnboarding") { "book opened during setup: ${destination.bookUuid}; setup ends, the reader opens" }
                // Owner, 2026-12-10: a user who opens a book before finishing setup has set up enough.
                OnboardingStore(preferences).markFinishedWithoutSteps(com.retro99.base.nowMillis())
                handleOnboardingStartReading(destination.bookUuid)
            }
            .launchIn(viewModelScope)
    }

    override fun onIntent(intent: RootNavigationIntent) {
        when (intent) {
            RootNavigationIntent.OnLoginSuccess -> handleLoginSuccess()
            is RootNavigationIntent.OnServerAlreadyAdded -> handleServerAlreadyAdded(intent.serverId)
            is RootNavigationIntent.OnShowServerRequestConsumed -> handleShowServerRequestConsumed(intent.homeEntryId)
            RootNavigationIntent.OnGuestModeSelected -> handleGuestModeSelected()
            RootNavigationIntent.OnOnboardingFinished -> handleOnboardingFinished()
            RootNavigationIntent.OnOnboardingOpenLibrary -> handleOnboardingFinished(entryPoint = "go_to_library")
            is RootNavigationIntent.OnOnboardingSourcePicked -> handleOnboardingSourcePicked(intent.source)
            RootNavigationIntent.OnSetupSourceClosed -> updateState { it.afterSetupSourceClosed() }
            is RootNavigationIntent.OnOnboardingStartReading -> handleOnboardingStartReading(intent.bookId)
            is RootNavigationIntent.OnOpenBookConsumed -> handleOpenBookConsumed(intent.homeEntryId)
            is RootNavigationIntent.OnOnboardingTipRequested ->
                updateState { state -> state.copy(backStack = state.backStack + RootDestination.OnboardingTip(intent.tip)) }
            is RootNavigationIntent.OnCloudAccountRequested ->
                handleCloudAccountRequested(intent.createAccount)
            RootNavigationIntent.OnCloudAccountAuthenticated -> handleCloudAccountAuthenticated()
            RootNavigationIntent.OnCloudAccountBack -> handleCloudAccountBack()
            RootNavigationIntent.OnCloudPreparedAudioRequested ->
                updateState { state -> state.copy(backStack = state.backStack + RootDestination.CloudPreparedAudio) }
            RootNavigationIntent.OnPhoneFilesSelected -> handlePhoneFilesSelected()
            is RootNavigationIntent.OnPhoneFilesRequestConsumed ->
                handlePhoneFilesRequestConsumed(intent.homeEntryId)
            is RootNavigationIntent.OnHomeVisible -> handleHomeVisible(intent.entryId)
            is RootNavigationIntent.OnLoginClicked ->
                handleLoginClicked(
                    existingServerId = intent.existingServerId,
                    isRetry = intent.isRetry,
                    sourceScreen = intent.sourceScreen,
                    entryPoint = intent.entryPoint,
                    initialServerType = intent.initialServerType,
                )
            RootNavigationIntent.OnExistingServerLoginSuccess -> handleExistingServerLoginSuccess()
            is RootNavigationIntent.OnExistingServerLoginAttemptStarted ->
                handleExistingServerLoginAttemptStarted(intent)
            is RootNavigationIntent.OnExistingServerLoginFailed ->
                handleExistingServerLoginFailed(intent)
            is RootNavigationIntent.OnBackFromLogin -> handleBackFromLogin(intent.entryPoint)
        }
    }

    private fun handleLoginClicked(
        existingServerId: String?,
        isRetry: Boolean,
        sourceScreen: String?,
        entryPoint: String?,
        initialServerType: ServerType?,
    ) {
        updateState { state ->
            state.copy(
                backStack = state.backStack + RootDestination.Login(
                    initial = false,
                    existingServerId = existingServerId,
                    isRetryOrigin = isRetry,
                    sourceScreen = sourceScreen,
                    entryPoint = entryPoint,
                    initialServerType = initialServerType,
                ),
            )
        }
    }

    private fun handleExistingServerLoginSuccess() {
        updateState { state ->
            val backStack = if (
                state.backStack.size > 1 && state.backStack.lastOrNull() is RootDestination.Login
            ) {
                state.backStack.dropLast(1)
            } else {
                listOf(RootDestination.Home)
            }
            state.copy(
                backStack = backStack,
                failedExistingServerLoginIds = (state.backStack.lastOrNull() as? RootDestination.Login)
                    ?.existingServerId
                    ?.let { state.failedExistingServerLoginIds - it }
                    ?: state.failedExistingServerLoginIds,
                homeEntry = if (backStack.lastOrNull() == RootDestination.Home) {
                    createHomeEntry(sourceScreen = "login", entryPoint = "existing_server_login_success")
                } else {
                    state.homeEntry
                },
            )
        }
    }

    private fun handleExistingServerLoginFailed(intent: RootNavigationIntent.OnExistingServerLoginFailed) {
        var stateUpdated = false
        updateState { state ->
            val currentLogin = state.backStack.lastOrNull() as? RootDestination.Login
            if (currentLogin?.existingServerId != intent.serverId ||
                intent.serverId in state.failedExistingServerLoginIds
            ) {
                state
            } else {
                stateUpdated = true
                state.copy(
                    failedExistingServerLoginIds = state.failedExistingServerLoginIds + intent.serverId,
                )
            }
        }
        if (stateUpdated) {
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = "server_management",
                    sourceScreen = "login",
                    destinationScreen = "server_management",
                    entryPoint = "server_card_login",
                    action = "reauthenticate_server",
                    operation = "existing_server_login",
                    stage = "failure_state_retained",
                    outcome = "failed",
                    reasonCode = "login_failed",
                    serverType = intent.serverType,
                    correlationId = intent.correlationId,
                ),
            )
        }
    }

    private fun handleExistingServerLoginAttemptStarted(
        intent: RootNavigationIntent.OnExistingServerLoginAttemptStarted,
    ) {
        val state = viewState.value
        val currentLogin = state.backStack.lastOrNull() as? RootDestination.Login
        if (currentLogin?.existingServerId != intent.serverId ||
            intent.serverId !in state.failedExistingServerLoginIds
        ) {
            return
        }

        updateState { current ->
            current.copy(
                failedExistingServerLoginIds = current.failedExistingServerLoginIds - intent.serverId,
            )
        }
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "server_management",
                sourceScreen = "login",
                destinationScreen = "login",
                entryPoint = "server_card_login",
                action = "reauthenticate_server",
                operation = "existing_server_login",
                stage = "retry_started",
                outcome = "started",
                reasonCode = "login_retry",
                serverType = intent.serverType,
                correlationId = intent.correlationId,
            ),
        )
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun handleBackFromLogin(entryPoint: String) {
        val stateBeforeBack = viewState.value
        val login = stateBeforeBack.backStack.lastOrNull() as? RootDestination.Login ?: return
        if (login.initial || stateBeforeBack.backStack.size <= 1) return

        val context = RootLoginBackContext(
            sourceScreen = "login",
            destinationScreen = login.sourceScreen ?: "home",
            entryPoint = entryPoint,
            correlationId = Uuid.random().toString(),
        )
        logRootLoginBackAttempt(analytics, context)

        var applied = false
        updateState { state ->
            val currentLogin = state.backStack.lastOrNull() as? RootDestination.Login
            if (state.backStack.size <= 1 || currentLogin != login || currentLogin.initial) {
                return@updateState state
            }
            val backStack = state.backStack.dropLast(1)
            applied = true
            state.copy(
                backStack = backStack,
                homeEntry = if (backStack.lastOrNull() == RootDestination.Home) {
                    createHomeEntry(sourceScreen = "login", entryPoint = "back_navigation")
                } else {
                    state.homeEntry
                },
            )
        }
        if (applied) screenViews.expect(ScreenNavigationMethod.Back)
        logRootLoginBackCompleted(analytics, context, applied)
    }

    private fun checkAuthState() {
        viewModelScope.launch {
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = "splash",
                    action = "resolve_startup_route",
                    operation = "check_auth_state",
                    stage = "started",
                    outcome = "started",
                ),
            )
            val resolution = resolveStartupAuthState(
                checkAuthState = { checkAuthStateUseCase() },
                reportUnexpectedFailure = { failure ->
                    analytics.logException(
                        failure,
                        DiagnosticContext(
                            screen = "splash",
                            action = "resolve_startup_route",
                            operation = "check_auth_state",
                            stage = "read_persisted_state",
                            outcome = "failed",
                            reasonCode = "auth_state_check_failed",
                        ),
                    )
                },
            )
            val debugForce = DebugOnboarding.forBuild(buildConfig.isDebug, preferences.getStringOrNull(DebugOnboardingKey)).force
            val onboarding = shouldShowOnboarding(preferences, resolution.shouldOpenLibrary, debugForce)
            val destination = launchDestination(onboarding)
            analytics.logEvent(
                NavigationAnalyticsEvent.AppLaunchRouteResolved(
                    destination = launchRouteScreen(onboarding),
                    outcome = if (resolution.usedFallback) "fallback" else "success",
                    reasonCode = if (resolution.usedFallback) "auth_state_check_failed" else null,
                ),
            )
            analytics.logBreadcrumb(
                DiagnosticContext(
                    screen = launchRouteScreen(onboarding),
                    sourceScreen = "splash",
                    entryPoint = "app_launch",
                    action = "resolve_startup_route",
                    operation = "check_auth_state",
                    stage = "route_selected",
                    outcome = if (resolution.usedFallback) "fallback" else "succeeded",
                    reasonCode = if (resolution.usedFallback) "auth_state_check_failed" else "auth_state_check_completed",
                ),
            )
            updateState { state ->
                state.copy(
                    backStack = listOf(destination),
                    homeEntry = if (destination == RootDestination.Home) {
                        createHomeEntry(sourceScreen = "splash", entryPoint = "app_launch")
                    } else {
                        null
                    },
                )
            }
        }
    }

    private fun handleLoginSuccess() {
        updateState { state ->
            // A server connected over setup: back to step 2 with it shown, setup not finished.
            if (state.backStack.setupSourceOnTop()) return@updateState state.afterSetupSourceClosed()
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(sourceScreen = "login", entryPoint = "login_success"),
            )
        }
    }

    private fun handleServerAlreadyAdded(serverId: String) {
        updateState { state ->
            if (state.backStack.setupSourceOnTop()) return@updateState state.afterSetupSourceClosed()
            state.copy(
                backStack = state.backStack.backToHome(),
                homeEntry = createHomeEntry(
                    sourceScreen = "login",
                    entryPoint = "server_already_added",
                    showServerOnArrival = serverId,
                ),
            )
        }
    }

    private fun handleShowServerRequestConsumed(homeEntryId: Long) {
        updateState { state ->
            val entry = state.homeEntry
            if (entry?.id == homeEntryId && entry.showServerOnArrival != null) {
                state.copy(homeEntry = entry.copy(showServerOnArrival = null))
            } else {
                state
            }
        }
    }

    private fun handleGuestModeSelected() {
        updateState { state ->
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(
                    sourceScreen = "welcome",
                    entryPoint = "browse_without_account",
                ),
            )
        }
    }

    /** "Open my library": the onboarding view model has already saved the finished setup and the guest choice. */
    private fun handleOnboardingFinished(entryPoint: String = "open_library") {
        updateState { state ->
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(sourceScreen = "onboarding", entryPoint = entryPoint),
            )
        }
    }

    /** A source row on "Your first book": its connect screen opens over setup, which stays where it is. */
    private fun handleOnboardingSourcePicked(source: com.retro99.onboarding.domain.SetupSource) {
        updateState { state -> state.copy(backStack = state.backStack.openSetupSource(source)) }
    }

    /** "Start reading": setup is over (saved by the view model) and Home opens with the chosen book open in the reader. */
    private fun handleOnboardingStartReading(bookId: String) {
        updateState { state ->
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(sourceScreen = "onboarding", entryPoint = "start_reading", openBookOnArrival = bookId),
            )
        }
    }

    private fun handleOpenBookConsumed(homeEntryId: Long) {
        updateState { state ->
            val entry = state.homeEntry
            if (entry?.id == homeEntryId && entry.openBookOnArrival != null) state.copy(homeEntry = entry.copy(openBookOnArrival = null)) else state
        }
    }

    private fun handleCloudAccountRequested(createAccount: Boolean) {
        updateState { state ->
            state.copy(backStack = state.backStack + RootDestination.CloudAccount(createAccount))
        }
    }

    private fun handleCloudAccountAuthenticated() {
        // Signed in from onboarding's start chooser: the cloud brings setup back, so onboarding must not show again.
        logLeftStartByCloudAuth(analytics, viewState.value.backStack)
        if (RootDestination.Onboarding in viewState.value.backStack) {
            OnboardingStore(preferences).markFinishedWithoutSteps(com.retro99.base.nowMillis())
        }
        updateState { state ->
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(
                    sourceScreen = "welcome",
                    entryPoint = "cloud_account_authenticated",
                ),
            )
        }
    }

    private fun handleCloudAccountBack() {
        updateState { state ->
            val back = state.backStack.backFromCloudPage() ?: return@updateState state
            screenViews.expect(ScreenNavigationMethod.Back)
            state.copy(backStack = back)
        }
    }

    private fun handlePhoneFilesSelected() {
        updateState { state ->
            state.copy(
                backStack = listOf(RootDestination.Home),
                homeEntry = createHomeEntry(
                    sourceScreen = "welcome",
                    entryPoint = "phone_files",
                    openPhoneFilesOnArrival = true,
                ),
            )
        }
    }

    private fun handlePhoneFilesRequestConsumed(homeEntryId: Long) {
        updateState { state ->
            val entry = state.homeEntry
            if (entry?.id == homeEntryId && entry.openPhoneFilesOnArrival) {
                state.copy(homeEntry = entry.copy(openPhoneFilesOnArrival = false))
            } else {
                state
            }
        }
    }

    private fun handleHomeVisible(entryId: Long) {
        val state = viewState.value
        val entry = state.homeEntry ?: return
        if (state.backStack.lastOrNull() != RootDestination.Home ||
            !homeExposureGate.shouldReport(entryId, entry.id)
        ) {
            return
        }

        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "home",
                sourceScreen = entry.sourceScreen,
                entryPoint = entry.entryPoint,
                action = "screen_view",
                operation = "home_route",
                stage = "visible",
                outcome = "succeeded",
            ),
        )
    }

    private fun createHomeEntry(
        sourceScreen: String,
        entryPoint: String,
        openPhoneFilesOnArrival: Boolean = false,
        showServerOnArrival: String? = null,
        openBookOnArrival: String? = null,
    ): RootHomeEntry =
        RootHomeEntry(
            id = ++nextHomeEntryId,
            sourceScreen = sourceScreen,
            entryPoint = entryPoint,
            openPhoneFilesOnArrival = openPhoneFilesOnArrival,
            showServerOnArrival = showServerOnArrival,
            openBookOnArrival = openBookOnArrival,
        )

}

/** Settings > Add server goes back to the Home under it; the first-run welcome is replaced by Home. */
internal fun List<RootDestination>.backToHome(): List<RootDestination> =
    dropLastWhile { it != RootDestination.Home }.ifEmpty { listOf(RootDestination.Home) }

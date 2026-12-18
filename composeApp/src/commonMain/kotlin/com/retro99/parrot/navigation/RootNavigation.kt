package com.retro99.parrot.navigation

import com.retro99.books.ui.list.hasDebugLaunchImport
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.retro99.analytics.api.AppScreen
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.analytics.LocalScreenViewTracker
import com.retro99.base.ui.analytics.ReportScreenView
import com.retro99.base.ui.analytics.ScreenViewEntry
import com.retro99.cloudaccount.ui.CloudAccountScreen
import com.retro99.cloudaccount.ui.CloudPreparedAudioScreen
import com.retro99.home.ui.navigation.HomeNavigation
import com.retro99.home.ui.navigation.SetupSourcePage
import com.retro99.login.ui.navigation.LoginNavigation
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.ui.GuideHost
import com.retro99.onboarding.ui.GuideHub
import com.retro99.onboarding.ui.OnboardingScreen
import com.retro99.onboarding.ui.TipScreen
import com.retro99.parrot.splash.SplashScreen
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun RootNavigation(
    modifier: Modifier = Modifier,
    onRootWelcomeBack: (() -> Unit)? = null,
    viewModel: RootNavigationViewModel = koinViewModel(),
) {
    BaseScreen(viewModel = viewModel) { state, intentDispatcher ->
        val guide: GuideHub = koinInject()
        CompositionLocalProvider(LocalScreenViewTracker provides viewModel.screenViews) {
            GuideHost(guide.engine, modifier) {
            NavDisplay(
                backStack = state.backStack,
                onBack = {
                    // Allow back navigation only from non-initial Login (when navigating from settings)
                    val currentDestination = state.backStack.lastOrNull()
                    if (currentDestination is RootDestination.Login && !currentDestination.initial) {
                        intentDispatcher(RootNavigationIntent.OnBackFromLogin(entryPoint = "system_back"))
                    } else if (currentDestination is RootDestination.SetupSource) {
                        intentDispatcher(RootNavigationIntent.OnSetupSourceClosed)
                    } else if (currentDestination is RootDestination.CloudAccount || currentDestination == RootDestination.CloudPreparedAudio || currentDestination is RootDestination.OnboardingTip) {
                        intentDispatcher(RootNavigationIntent.OnCloudAccountBack)
                    }
                    // Otherwise don't allow back navigation from root destinations
                    // This prevents going back to Splash or Login after logging in
                },
                modifier = Modifier.fillMaxSize(),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider = entryProvider {
                    // A page under a predictive back gesture is composed too; only the top reports screen_views.
                    entry<RootDestination.Splash> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            ReportScreenView(AppScreen.Splash)
                            SplashScreen()
                        }
                    }

                    entry<RootDestination.Login> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            // A debug launch that opens a book goes past the welcome screen to the library.
                            if (destination.initial && hasDebugLaunchImport()) {
                                LaunchedEffect(Unit) { intentDispatcher(RootNavigationIntent.OnGuestModeSelected) }
                            }
                            LoginNavigation(
                                onLoginSuccess = {
                                    intentDispatcher(
                                        if (destination.existingServerId != null) {
                                            RootNavigationIntent.OnExistingServerLoginSuccess
                                        } else {
                                            RootNavigationIntent.OnLoginSuccess
                                        },
                                    )
                                },
                                onServerAlreadyAdded = { serverId ->
                                    intentDispatcher(RootNavigationIntent.OnServerAlreadyAdded(serverId))
                                },
                                onLoginAttemptStarted = { serverId, serverType, correlationId ->
                                    intentDispatcher(
                                        RootNavigationIntent.OnExistingServerLoginAttemptStarted(
                                            serverId = serverId,
                                            serverType = serverType,
                                            correlationId = correlationId,
                                        ),
                                    )
                                },
                                onLoginFailure = { serverId, serverType, correlationId ->
                                    intentDispatcher(
                                        RootNavigationIntent.OnExistingServerLoginFailed(
                                            serverId = serverId,
                                            serverType = serverType,
                                            correlationId = correlationId,
                                        ),
                                    )
                                },
                                onGuestModeSelected = {
                                    intentDispatcher(RootNavigationIntent.OnGuestModeSelected)
                                },
                                onCloudAccountRequested = { createAccount ->
                                    intentDispatcher(RootNavigationIntent.OnCloudAccountRequested(createAccount))
                                },
                                onPhoneFilesSelected = {
                                    intentDispatcher(RootNavigationIntent.OnPhoneFilesSelected)
                                },
                                onBack = if (!destination.initial) {
                                    { entryPoint ->
                                        intentDispatcher(RootNavigationIntent.OnBackFromLogin(entryPoint))
                                    }
                                } else {
                                    null
                                },
                                onRootBack = if (destination.initial) onRootWelcomeBack else null,
                                startAtLogin = !destination.initial,
                                existingServerId = destination.existingServerId,
                                isRetryOrigin = destination.isRetryOrigin,
                                loginSourceScreen = destination.sourceScreen,
                                loginEntryPoint = destination.entryPoint,
                                initialServerType = destination.initialServerType,
                            )
                        }
                    }

                    entry<RootDestination.Onboarding> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            OnboardingScreen(
                                onFinished = { intentDispatcher(RootNavigationIntent.OnOnboardingFinished) },
                                onOpenLibrary = { intentDispatcher(RootNavigationIntent.OnOnboardingOpenLibrary) },
                                onSourcePicked = { intentDispatcher(RootNavigationIntent.OnOnboardingSourcePicked(it)) },
                                connectedSources = com.retro99.settings.ui.sources.rememberConnectedSetupSourceIds().orEmpty().mapNotNull(SetupSource::fromId),
                                onStartReading = { id -> intentDispatcher(if (id != null) RootNavigationIntent.OnOnboardingStartReading(id) else RootNavigationIntent.OnOnboardingFinished) },
                                onSignIn = { intentDispatcher(RootNavigationIntent.OnCloudAccountRequested(false)) },
                            )
                        }
                    }

                    entry<RootDestination.SetupSource> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            SetupSource.fromId(destination.sourceId)?.let { source ->
                                SetupSourcePage(
                                    source = source,
                                    onClose = { intentDispatcher(RootNavigationIntent.OnSetupSourceClosed) },
                                )
                            }
                        }
                    }

                    entry<RootDestination.OnboardingTip> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            StepId.fromId(destination.tip)?.takeIf { it.isTip }?.let { tip ->
                                TipScreen(
                                    tip = tip,
                                    onBack = { intentDispatcher(RootNavigationIntent.OnCloudAccountBack) },
                                    onSignIn = { intentDispatcher(RootNavigationIntent.OnCloudAccountRequested(false)) },
                                )
                            }
                        }
                    }

                    entry<RootDestination.Home> {
                        val homeEntry = state.homeEntry
                        val isHomeCurrent = state.backStack.lastOrNull() == RootDestination.Home
                        ScreenViewEntry(isCurrent = isHomeCurrent) {
                            HomeNavigation(
                                reportVisibleRoute = { homeTabVisible ->
                                    LaunchedEffect(homeEntry?.id, isHomeCurrent, homeTabVisible) {
                                        if (isHomeCurrent && homeEntry?.isHomeRouteVisible(homeTabVisible) == true) {
                                            intentDispatcher(RootNavigationIntent.OnHomeVisible(homeEntry.id))
                                        }
                                    }
                                },
                                openPhoneFilesRequestId = homeEntry
                                    ?.takeIf { isHomeCurrent && it.openPhoneFilesOnArrival }
                                    ?.id,
                                onPhoneFilesRequestConsumed = { requestId ->
                                    intentDispatcher(RootNavigationIntent.OnPhoneFilesRequestConsumed(requestId))
                                },
                                showServerId = homeEntry?.takeIf { isHomeCurrent }?.showServerOnArrival,
                                onShowServerConsumed = {
                                    homeEntry?.let { intentDispatcher(RootNavigationIntent.OnShowServerRequestConsumed(it.id)) }
                                },
                                onNavigateToLogin = { existingServerId, isRetry ->
                                    intentDispatcher(
                                        RootNavigationIntent.OnLoginClicked(
                                            existingServerId = existingServerId,
                                            isRetry = isRetry,
                                            sourceScreen = "server_management",
                                            entryPoint = if (existingServerId == null) {
                                                "add_server_button"
                                            } else {
                                                "server_card_login"
                                            },
                                        ),
                                    )
                                },
                                onAddServer = { entry ->
                                    intentDispatcher(
                                        RootNavigationIntent.OnLoginClicked(
                                            sourceScreen = entry.sourceScreen,
                                            entryPoint = entry.entryPoint,
                                            initialServerType = entry.serverType,
                                        ),
                                    )
                                },
                                onOpenTip = { intentDispatcher(RootNavigationIntent.OnOnboardingTipRequested(it.id)) },
                                afterSetup = homeEntry?.afterSetup == true,
                                openLibrary = homeEntry?.openLibraryOnArrival == true,
                                openBookId = homeEntry?.takeIf { isHomeCurrent }?.openBookOnArrival,
                                onOpenBookConsumed = {
                                    homeEntry?.let { intentDispatcher(RootNavigationIntent.OnOpenBookConsumed(it.id)) }
                                },
                                failedExistingServerLoginIds = state.failedExistingServerLoginIds,
                            )
                        }
                    }

                    entry<RootDestination.CloudAccount> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            ReportScreenView(AppScreen.CloudAccount, key = destination)
                            CloudAccountScreen(
                                onBack = { intentDispatcher(RootNavigationIntent.OnCloudAccountBack) },
                                initialCreateAccount = destination.createAccount,
                                onAuthenticated = {
                                    intentDispatcher(RootNavigationIntent.OnCloudAccountAuthenticated)
                                },
                                onOpenPreparedAudio = {
                                    intentDispatcher(RootNavigationIntent.OnCloudPreparedAudioRequested)
                                },
                            )
                        }
                    }

                    entry<RootDestination.CloudPreparedAudio> { destination ->
                        ScreenViewEntry(isCurrent = state.backStack.lastOrNull() == destination) {
                            CloudPreparedAudioScreen(onBack = { intentDispatcher(RootNavigationIntent.OnCloudAccountBack) })
                        }
                    }
                },
            )
            }
        }
    }
}

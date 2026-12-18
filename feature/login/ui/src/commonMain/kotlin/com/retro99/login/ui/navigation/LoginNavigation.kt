package com.retro99.login.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.retro99.analytics.api.AppScreen
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.analytics.ReportScreenOverlay
import com.retro99.base.ui.analytics.ReportScreenView
import com.retro99.base.server.ServerType
import com.retro99.catalogue.ui.add.catalogueWebdavAvailable
import com.retro99.catalogue.ui.sources.CatalogueStandaloneAddScreen
import com.retro99.dropbox.ui.DropboxFlow
import com.retro99.dropbox.ui.rememberDropboxShelf
import com.retro99.login.ui.login.LoginScreen
import com.retro99.login.ui.welcome.WelcomeScreen
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun LoginNavigation(
    onLoginSuccess: () -> Unit,
    /** A new sign-in found its server already in Parrot as this entry. */
    onServerAlreadyAdded: (String) -> Unit,
    onLoginAttemptStarted: (String, String, String) -> Unit,
    onLoginFailure: (String, String, String) -> Unit,
    onGuestModeSelected: () -> Unit,
    onCloudAccountRequested: (createAccount: Boolean) -> Unit,
    onPhoneFilesSelected: () -> Unit,
    onBack: ((entryPoint: String) -> Unit)? = null,
    onRootBack: (() -> Unit)? = null,
    startAtLogin: Boolean = false,
    existingServerId: String? = null,
    isRetryOrigin: Boolean = false,
    loginSourceScreen: String? = null,
    loginEntryPoint: String? = null,
    initialServerType: ServerType? = null,
    modifier: Modifier = Modifier,
    viewModel: LoginNavigationViewModel = koinViewModel {
        parametersOf(LoginNavigationArgs(startAtLogin, existingServerId != null, loginSourceScreen, loginEntryPoint, initialServerType))
    },
) {
    BaseScreen(viewModel = viewModel) { state, intentDispatcher ->
        val rootWelcomeBackState = rememberNavigationEventState(NavigationEventInfo.None)
        val catalogueAddBackState = rememberNavigationEventState(NavigationEventInfo.None)
        var showCatalogueAdd by remember { mutableStateOf(false) }
        var showWebdavAdd by remember { mutableStateOf(false) }
        var showDropbox by rememberSaveable { mutableStateOf(false) }
        val canConnectDropbox = rememberDropboxShelf().canConnect
        val isRootWelcomeBackEnabled =
            state.backStack == listOf(LoginDestination.Welcome) && onRootBack != null

        LaunchedEffect(state.backStack.lastOrNull()) {
            val visibleDestination = state.backStack.lastOrNull() ?: return@LaunchedEffect
            viewModel.onDestinationVisible(
                destination = visibleDestination,
                source = state.backStack.getOrNull(state.backStack.lastIndex - 1),
            )
        }

        state.backStack.lastOrNull()?.let { visible ->
            ReportScreenView(
                screen = when (visible) {
                    LoginDestination.Welcome -> AppScreen.Welcome
                    LoginDestination.Login -> AppScreen.Login
                },
                key = visible,
                backStack = state.backStack,
            )
        }
        ReportScreenOverlay(if (showCatalogueAdd || showWebdavAdd) AppScreen.Catalogue else null)

        LaunchedEffect(state.skipLoginComplete) {
            if (state.skipLoginComplete) {
                onGuestModeSelected()
            }
        }

        if (showDropbox) {
            DropboxFlow(
                onClose = { showDropbox = false },
                onFinished = {
                    showDropbox = false
                    onGuestModeSelected()
                },
            )
        } else if (showWebdavAdd) {
            CatalogueStandaloneAddScreen(
                onBack = { showWebdavAdd = false },
                onCatalogueAdded = {
                    showWebdavAdd = false
                    onGuestModeSelected()
                },
                kind = ServerType.Webdav,
            )
        } else if (showCatalogueAdd) {
            CatalogueStandaloneAddScreen(
                onBack = { showCatalogueAdd = false },
                onCatalogueAdded = {
                    showCatalogueAdd = false
                    onGuestModeSelected()
                },
            )
        } else NavDisplay(
            backStack = state.backStack,
            onBack = {
                when {
                    state.backStack.size > 1 ->
                        intentDispatcher(LoginNavigationIntent.OnBackClicked)

                    onBack != null -> onBack("system_back")

                    onRootBack != null -> viewModel.onWelcomeSystemBack(onRootBack)
                }
            },
            modifier = modifier,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider {
                entry<LoginDestination.Welcome> {
                    WelcomeScreen(
                        isDebug = state.isDebug,
                        onCompactLayoutAvailable = viewModel::onWelcomeCompactLayoutAvailable,
                        onServerClick = {
                            intentDispatcher(LoginNavigationIntent.NavigateTo(LoginDestination.Login))
                        },
                        // Opens on Sign in, as the board shows; the page offers Create an account (QA-BUG-2372).
                        onCloudCreateAccountClick = { onCloudAccountRequested(false) },
                        onCloudSignInClick = { onCloudAccountRequested(false) },
                        onPhoneFilesClick = onPhoneFilesSelected,
                    )
                }

                entry<LoginDestination.Login> {
                    LoginScreen(
                        onSignInSuccess = onLoginSuccess,
                        onAlreadyAdded = onServerAlreadyAdded,
                        onSignInAttemptStarted = onLoginAttemptStarted,
                        onSignInFailure = onLoginFailure,
                        existingServerId = existingServerId,
                        isRetryOrigin = isRetryOrigin,
                        onCatalogueAddSelected = { showCatalogueAdd = true },
                        onDropboxSelected = if (canConnectDropbox) ({ showDropbox = true }) else null,
                        onWebdavSelected = if (catalogueWebdavAvailable()) ({ showWebdavAdd = true }) else null,
                        draft = viewModel.loginDraft,
                        onBackClick = {
                            if (state.backStack.size <= 1 && onBack != null) {
                                onBack("toolbar_back")
                            } else {
                                intentDispatcher(LoginNavigationIntent.OnBackClicked)
                            }
                        },
                    )
                }
            }
        )

        NavigationBackHandler(
            state = rootWelcomeBackState,
            isBackEnabled = isRootWelcomeBackEnabled,
            onBackCompleted = {
                onRootBack?.let(viewModel::onWelcomeSystemBack)
            },
        )

        NavigationBackHandler(
            state = catalogueAddBackState,
            isBackEnabled = showCatalogueAdd || showWebdavAdd,
            onBackCompleted = { showCatalogueAdd = false; showWebdavAdd = false },
        )
    }
}

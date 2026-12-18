package com.retro99.login.ui.login

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.ServerType
import com.retro99.login.domain.LoginRepository
import com.retro99.login.domain.ServerProbeResult
import com.retro99.login.domain.usecase.LoginUseCase
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.coroutines.coroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A server behind an auth proxy can be added: the address check and the sign-in carry what was typed in Advanced. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginAdvancedAccessTest {
    private val mainDispatcher = StandardTestDispatcher()

    @BeforeTest fun setMainDispatcher() = Dispatchers.setMain(mainDispatcher)
    @AfterTest fun resetMainDispatcher() = Dispatchers.resetMain()

    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")

    private class SeeingRepository : LoginRepository {
        val logins = mutableListOf<PendingServerAccess?>()
        val probes = mutableListOf<PendingServerAccess?>()
        override suspend fun login(serverType: ServerType, serverUrl: String, username: String, password: String, existingServerId: String?): CompletableResult {
            logins += coroutineContext[PendingServerAccess]
            return Ok(Unit)
        }
        override suspend fun loginWithOAuth(serverType: ServerType, serverUrl: String, existingServerId: String?): CompletableResult {
            logins += coroutineContext[PendingServerAccess]
            return Ok(Unit)
        }
        override suspend fun getServerConfig(serverId: String) = ServerConfig(serverId, "Listed", ServerType.Storyteller, ADDRESS, 0L)
        override suspend fun probeServer(serverUrl: String, preferredType: ServerType): ServerProbeResult {
            probes += coroutineContext[PendingServerAccess]
            return ServerProbeResult.Unreachable
        }
    }

    private fun TestScope.viewModel(repository: SeeingRepository, existingServerId: String? = null): LoginViewModel {
        val viewModel = LoginViewModel(
            loginUseCase = LoginUseCase(repository),
            analytics = NoAnalytics,
            onSignInSuccess = {},
            onBackClick = {},
            existingServerId = existingServerId,
            draft = LoginDraft().apply { address = ADDRESS; serverType = ServerType.Audiobookshelf },
        )
        advanceUntilIdle()
        viewModel.usernameState.setTextAndPlaceCursorAtEnd("reader")
        viewModel.passwordState.setTextAndPlaceCursorAtEnd("secret")
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun theSignInCarriesTheHeadersAndLocalAddressTypedInAdvanced() = runTest(mainDispatcher) {
        val repository = SeeingRepository()
        val viewModel = viewModel(repository)
        viewModel.onIntent(LoginIntent.OnAccessChanged(listOf(secret), "http://192.168.1.10:13378"))
        advanceUntilIdle()

        viewModel.onIntent(LoginIntent.OnSignInClicked)
        advanceUntilIdle()

        val config = assertNotNull(repository.logins.single()).config
        assertEquals(listOf(secret), config.headers)
        assertEquals("http://192.168.1.10:13378", config.localAddress)
        assertEquals(ADDRESS, config.baseUrl)
        assertEquals(ServerType.Audiobookshelf, config.type)
    }

    @Test
    fun theAddressCheckAsksAgainWithTheHeadersOnceTheyAreTyped() = runTest(mainDispatcher) {
        val repository = SeeingRepository()
        val viewModel = viewModel(repository)
        viewModel.onIntent(LoginIntent.OnUrlFocusLost)
        advanceUntilIdle()
        assertNull(repository.probes.last())

        viewModel.onIntent(LoginIntent.OnAccessChanged(listOf(secret), null))
        advanceUntilIdle()

        assertEquals(listOf(secret), assertNotNull(repository.probes.last()).config.headers)
    }

    @Test
    fun nothingTypedInAdvancedSendsNothingExtra() = runTest(mainDispatcher) {
        val repository = SeeingRepository()
        val viewModel = viewModel(repository)

        viewModel.onIntent(LoginIntent.OnSignInClicked)
        advanceUntilIdle()

        assertEquals(listOf<PendingServerAccess?>(null), repository.logins)
    }

    @Test
    fun aServerThatIsAlreadyListedKeepsItsOwnSettingsAndTakesNone() = runTest(mainDispatcher) {
        val repository = SeeingRepository()
        val viewModel = viewModel(repository, existingServerId = "listed")
        viewModel.onIntent(LoginIntent.OnAccessChanged(listOf(secret), null))
        advanceUntilIdle()

        viewModel.onIntent(LoginIntent.OnSignInClicked)
        advanceUntilIdle()

        assertEquals(listOf<PendingServerAccess?>(null), repository.logins)
    }

    @Test
    fun headersTypedForOneHostAreDroppedWhenTheAddressMovesToAnotherHost() = runTest(mainDispatcher) {
        val repository = SeeingRepository()
        val viewModel = viewModel(repository)
        viewModel.onIntent(LoginIntent.OnAccessChanged(listOf(secret), "http://192.168.1.10:13378"))
        advanceUntilIdle()

        viewModel.urlState.setTextAndPlaceCursorAtEnd("http://localhost:8796/abs")
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        assertEquals(listOf(secret), viewModel.viewState.value.headers)

        viewModel.urlState.setTextAndPlaceCursorAtEnd("https://other.example.org")
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.viewState.value.headers)
        assertEquals("http://192.168.1.10:13378", viewModel.viewState.value.localAddress)
    }

    private object NoAnalytics : Analytics {
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun logBreadcrumb(context: DiagnosticContext) = Unit
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logException(throwable: Throwable, context: DiagnosticContext) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private companion object {
        const val ADDRESS = "http://localhost:8796"
    }
}

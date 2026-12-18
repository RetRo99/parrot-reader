package com.retro99.login.ui.login

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.ServerType
import com.retro99.login.domain.LoginRepository
import com.retro99.login.domain.usecase.LoginUseCase
import com.retro99.server.api.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** `server_added` counts servers that were added, not sign-ins (QA-BUG-0045). */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginServerAddedTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setMainDispatcher() = Dispatchers.setMain(mainDispatcher)

    @AfterTest
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun signingInToANewServerReportsOneServerAddedAfterTheSignIn() = runTest(mainDispatcher) {
        val analytics = signIn(result = Ok(Unit), existingServerId = null)

        assertEquals(listOf("login_succeeded", "server_added"), analytics.outcomeNames())
        assertEquals(
            mapOf<String, Any>("server_type" to "storyteller"),
            analytics.events.single { it.name == "server_added" }.parameters,
        )
    }

    @Test
    fun signingInAgainToAListedServerAddsNone() = runTest(mainDispatcher) {
        val analytics = signIn(result = Ok(Unit), existingServerId = "listed")

        assertEquals(listOf("login_succeeded"), analytics.outcomeNames())
    }

    @Test
    fun aFailedSignInAddsNone() = runTest(mainDispatcher) {
        val analytics = signIn(result = Err(AppError.AuthError("rejected")), existingServerId = null)

        assertEquals(listOf("login_failed"), analytics.outcomeNames())
    }

    private fun TestScope.signIn(
        result: CompletableResult,
        existingServerId: String?,
    ): RecordingAnalytics {
        val analytics = RecordingAnalytics()
        val viewModel = LoginViewModel(
            loginUseCase = LoginUseCase(AnsweringLoginRepository(result)),
            analytics = analytics,
            onSignInSuccess = {},
            onBackClick = {},
            existingServerId = existingServerId,
            draft = LoginDraft().apply { address = ADDRESS },
        )
        advanceUntilIdle()
        viewModel.usernameState.setTextAndPlaceCursorAtEnd("reader")
        viewModel.passwordState.setTextAndPlaceCursorAtEnd("secret")
        advanceUntilIdle()

        viewModel.onIntent(LoginIntent.OnSignInClicked)
        advanceUntilIdle()
        return analytics
    }

    private fun RecordingAnalytics.outcomeNames() =
        events.map { it.name }.filter { it in setOf("login_succeeded", "login_failed", "server_added") }

    private class AnsweringLoginRepository(private val result: CompletableResult) : LoginRepository {
        override suspend fun login(
            serverType: ServerType,
            serverUrl: String,
            username: String,
            password: String,
            existingServerId: String?,
        ): CompletableResult = result

        override suspend fun loginWithOAuth(
            serverType: ServerType,
            serverUrl: String,
            existingServerId: String?,
        ): CompletableResult = result

        override suspend fun getServerConfig(serverId: String) =
            ServerConfig(serverId, "Listed", ServerType.Storyteller, ADDRESS, 0L)
    }

    private class RecordingAnalytics : Analytics {
        val events = mutableListOf<AnalyticsEvent>()
        override fun logEvent(event: AnalyticsEvent) {
            events += event
        }
        override fun logBreadcrumb(context: DiagnosticContext) = Unit
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logException(throwable: Throwable, context: DiagnosticContext) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private companion object {
        const val ADDRESS = "http://localhost:8796"
    }
}

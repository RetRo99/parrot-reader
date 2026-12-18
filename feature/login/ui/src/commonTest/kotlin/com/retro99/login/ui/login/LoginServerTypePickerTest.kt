package com.retro99.login.ui.login

import com.github.michaelbull.result.Err
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.ServerType
import com.retro99.login.domain.LoginRepository
import com.retro99.login.domain.ServerProbeResult
import com.retro99.login.domain.usecase.LoginUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LoginServerTypePickerTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setMainDispatcher() = Dispatchers.setMain(mainDispatcher)

    @AfterTest
    fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test
    fun failedAddressCheckIsRunOnceMoreWhenTheScreenResumes() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Unreachable, FOUND)
        val viewModel = createProbingViewModel(repository, ADDRESS)
        advanceUntilIdle()
        assertIs<AddressCheck.Unreachable>(viewModel.currentViewState().addressCheck)

        viewModel.onIntent(LoginIntent.OnScreenResumed)
        advanceUntilIdle()

        assertEquals(2, repository.probeCount)
        assertIs<AddressCheck.Found>(viewModel.currentViewState().addressCheck)
        viewModel.onIntent(LoginIntent.OnScreenResumed)
        advanceUntilIdle()
        assertEquals(2, repository.probeCount)
    }

    @Test
    fun bareHostWithNoHttpsAnswerIsCheckedOverHttpAndTheFieldShowsIt() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Unreachable, FOUND)
        val viewModel = createProbingViewModel(repository, "localhost:13378")
        advanceUntilIdle()

        assertEquals(listOf("https://localhost:13378", "http://localhost:13378"), repository.probedUrls)
        assertEquals("http://localhost:13378", viewModel.urlState.text.toString())
        val check = assertIs<AddressCheck.Found>(viewModel.currentViewState().addressCheck)
        assertTrue(check.isInsecure)
    }

    @Test
    fun bareHostAnsweringHttpsWithSomethingElseIsStillTriedOverHttp() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.NotSupported, FOUND)
        val viewModel = createProbingViewModel(repository, "localhost:13378")
        advanceUntilIdle()

        assertEquals("http://localhost:13378", viewModel.urlState.text.toString())
        assertIs<AddressCheck.Found>(viewModel.currentViewState().addressCheck)
    }

    @Test
    fun typedHttpsIsNeverSwitchedToHttp() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Unreachable, FOUND)
        val viewModel = createProbingViewModel(repository, "https://localhost:13378")
        advanceUntilIdle()

        assertEquals(1, repository.probeCount)
        assertIs<AddressCheck.Unreachable>(viewModel.currentViewState().addressCheck)
    }

    @Test
    fun bareHostUnreachableOverBothSchemesKeepsWhatWasTyped() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Unreachable, ServerProbeResult.Unreachable)
        val viewModel = createProbingViewModel(repository, "localhost:13378")
        advanceUntilIdle()

        assertEquals(2, repository.probeCount)
        assertEquals("localhost:13378", viewModel.urlState.text.toString())
        assertIs<AddressCheck.Unreachable>(viewModel.currentViewState().addressCheck)
    }

    @Test
    fun successfulAddressCheckIsNotRunAgainWhenTheScreenResumes() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(FOUND)
        val viewModel = createProbingViewModel(repository, ADDRESS)
        advanceUntilIdle()
        assertIs<AddressCheck.Found>(viewModel.currentViewState().addressCheck)

        viewModel.onIntent(LoginIntent.OnScreenResumed)
        advanceUntilIdle()

        assertEquals(1, repository.probeCount)
        assertIs<AddressCheck.Found>(viewModel.currentViewState().addressCheck)
    }

    @Test
    fun runningAddressCheckIsNotStartedTwiceWhenTheScreenResumes() = runTest(mainDispatcher) {
        val pending = CompletableDeferred<ServerProbeResult>()
        val repository = ProbingLoginRepository(pending = pending)
        val viewModel = createProbingViewModel(repository, ADDRESS)
        advanceUntilIdle()
        assertEquals(AddressCheck.Checking, viewModel.currentViewState().addressCheck)

        viewModel.onIntent(LoginIntent.OnScreenResumed)
        advanceUntilIdle()

        assertEquals(1, repository.probeCount)
        pending.complete(ServerProbeResult.Unreachable)
        advanceUntilIdle()
        assertIs<AddressCheck.Unreachable>(viewModel.currentViewState().addressCheck)
    }

    @Test
    fun emptyAddressIsNotCheckedWhenTheScreenResumes() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Unreachable)
        val viewModel = createProbingViewModel(repository, address = "")
        advanceUntilIdle()

        viewModel.onIntent(LoginIntent.OnScreenResumed)
        advanceUntilIdle()

        assertEquals(0, repository.probeCount)
        assertEquals(AddressCheck.Idle, viewModel.currentViewState().addressCheck)
    }

    @Test
    fun signInToAServerAlreadyInParrotHandsOverToThatEntry() = runTest(mainDispatcher) {
        val draft = LoginDraft().apply { address = ADDRESS }
        val repository = object : LoginRepository by ProbingLoginRepository(FOUND) {
            override suspend fun login(
                serverType: ServerType,
                serverUrl: String,
                username: String,
                password: String,
                existingServerId: String?,
            ): CompletableResult = Err(AppError.AuthError("refused", duplicateOfServerId = "existing-abs"))
        }
        val viewModel = LoginViewModel(
            loginUseCase = LoginUseCase(repository),
            analytics = RecordingAnalytics(),
            onSignInSuccess = { error("Nothing was added") },
            onBackClick = {},
            draft = draft,
        )
        advanceUntilIdle()
        viewModel.usernameState.edit { replace(0, length, "parrot-test") }
        viewModel.passwordState.edit { replace(0, length, "secret") }

        viewModel.onIntent(LoginIntent.OnSignInClicked)
        advanceUntilIdle()

        val state = viewModel.currentViewState()
        assertEquals("existing-abs", state.alreadyAddedServerId)
        assertEquals(null, state.loginError)
        assertFalse(state.isLoading)
        assertEquals("", draft.address)
    }

    // A new form preselects no type (Servers report P2): the address check finds it, or the user picks.
    @Test
    fun newFormStartsWithNoServerTypeChosen() {
        val draft = LoginDraft()
        val viewModel = LoginViewModel(LoginUseCase(StubLoginRepository), RecordingAnalytics(), onSignInSuccess = {}, onBackClick = {}, draft = draft)

        assertFalse(viewModel.currentViewState().isServerTypeChosen)
        assertEquals(null, draft.serverType)
    }

    @Test
    fun pickedTypeIsChosenAndKeptForTheNextVisit() {
        val draft = LoginDraft()
        val viewModel = LoginViewModel(LoginUseCase(StubLoginRepository), RecordingAnalytics(), onSignInSuccess = {}, onBackClick = {}, draft = draft)

        viewModel.onIntent(LoginIntent.OnServerTypeSelected(ServerType.Audiobookshelf))

        assertTrue(viewModel.currentViewState().isServerTypeChosen)
        assertEquals(ServerType.Audiobookshelf, draft.serverType)
        val again = LoginViewModel(LoginUseCase(StubLoginRepository), RecordingAnalytics(), onSignInSuccess = {}, onBackClick = {}, draft = draft)
        assertTrue(again.currentViewState().isServerTypeChosen)
        assertEquals(ServerType.Audiobookshelf, again.currentViewState().selectedServerType)
    }

    @Test
    fun addressCheckThatFindsTheServerChoosesItsType() = runTest(mainDispatcher) {
        val repository = ProbingLoginRepository(ServerProbeResult.Found(ServerType.Audiobookshelf, supportsBrowserSignIn = false))
        val viewModel = createProbingViewModel(repository, ADDRESS)
        advanceUntilIdle()

        assertTrue(viewModel.currentViewState().isServerTypeChosen)
        assertEquals(ServerType.Audiobookshelf, viewModel.currentViewState().selectedServerType)
        assertFalse((viewModel.currentViewState().addressCheck as AddressCheck.Found).switched, "nothing was chosen, so nothing was switched")
    }

    @Test
    fun addressCheckThatFindsNothingChoosesNoType() = runTest(mainDispatcher) {
        val viewModel = createProbingViewModel(ProbingLoginRepository(ServerProbeResult.Unreachable), "https://localhost:13999")
        advanceUntilIdle()

        assertFalse(viewModel.currentViewState().isServerTypeChosen)
    }

    private fun createProbingViewModel(repository: LoginRepository, address: String) =
        LoginViewModel(
            loginUseCase = LoginUseCase(repository),
            analytics = RecordingAnalytics(),
            onSignInSuccess = {},
            onBackClick = {},
            draft = LoginDraft().apply { this.address = address },
        )

    /** Answers each address check with the next of [results]; [pending] makes a check hang. */
    private class ProbingLoginRepository(
        vararg results: ServerProbeResult,
        private val pending: CompletableDeferred<ServerProbeResult>? = null,
    ) : LoginRepository by StubLoginRepository {
        private val answers = ArrayDeque(results.toList())
        val probedUrls = mutableListOf<String>()
        val probeCount get() = probedUrls.size

        override suspend fun probeServer(serverUrl: String, preferredType: ServerType): ServerProbeResult {
            probedUrls += serverUrl
            return pending?.await() ?: answers.removeFirst()
        }
    }

    @Test
    fun selectionCompletesOnePickerAttemptWithBoundedDimensionsAndCorrelatedBreadcrumbs() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnServerTypePickerOpened)
        viewModel.onIntent(LoginIntent.OnServerTypeSelected(ServerType.Audiobookshelf))

        assertEquals(ServerType.Audiobookshelf, viewModel.currentViewState().selectedServerType)
        assertEquals(
            listOf("login_server_type_picker_attempted", "login_server_type_selected"),
            analytics.events.map { it.name },
        )
        assertEquals("started", analytics.events.first().parameters["outcome"])
        assertEquals("storyteller", analytics.events.first().parameters["server_type"])
        assertEquals("succeeded", analytics.events.last().parameters["outcome"])
        assertEquals("storyteller", analytics.events.last().parameters["previous_server_type"])
        assertEquals("audiobookshelf", analytics.events.last().parameters["server_type"])
        assertEquals(2, analytics.breadcrumbs.size)
        assertEquals("started", analytics.breadcrumbs.first().outcome)
        assertEquals("succeeded", analytics.breadcrumbs.last().outcome)
        assertNotNull(analytics.breadcrumbs.first().correlationId)
        assertEquals(
            analytics.breadcrumbs.first().correlationId,
            analytics.breadcrumbs.last().correlationId,
        )
        assertFalse(analytics.events.any { "username" in it.parameters || "password" in it.parameters })
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun dismissalIsCancelledOnceAndDoesNotEmitSelectionOrException() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnServerTypePickerOpened)
        viewModel.onIntent(
            LoginIntent.OnServerTypePickerDismissed(ServerTypePickerDismissalReason.DismissRequest),
        )
        viewModel.onIntent(
            LoginIntent.OnServerTypePickerDismissed(ServerTypePickerDismissalReason.DismissRequest),
        )

        assertEquals(ServerType.Storyteller, viewModel.currentViewState().selectedServerType)
        assertEquals(
            listOf("login_server_type_picker_attempted", "login_server_type_picker_cancelled"),
            analytics.events.map { it.name },
        )
        assertEquals("cancelled", analytics.events.last().parameters["outcome"])
        assertEquals("dismiss_request", analytics.events.last().parameters["reason_code"])
        assertEquals(2, analytics.breadcrumbs.size)
        assertEquals("cancelled", analytics.breadcrumbs.last().outcome)
        assertEquals("dismiss_request", analytics.breadcrumbs.last().reasonCode)
        assertEquals(
            analytics.breadcrumbs.first().correlationId,
            analytics.breadcrumbs.last().correlationId,
        )
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun reopeningAfterCancellationStartsANewCorrelatedAttempt() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnServerTypePickerOpened)
        viewModel.onIntent(
            LoginIntent.OnServerTypePickerDismissed(ServerTypePickerDismissalReason.AnchorToggle),
        )
        viewModel.onIntent(LoginIntent.OnServerTypePickerOpened)
        viewModel.onIntent(LoginIntent.OnServerTypeSelected(ServerType.Storyteller))

        val starts = analytics.breadcrumbs.filter { it.outcome == "started" }
        val terminals = analytics.breadcrumbs.filter { it.outcome != "started" }
        assertEquals(2, starts.size)
        assertEquals(2, terminals.size)
        assertNotEquals(starts.first().correlationId, starts.last().correlationId)
        assertEquals(starts.last().correlationId, terminals.last().correlationId)
        assertEquals(
            listOf("started", "cancelled", "started", "succeeded"),
            analytics.events.map { it.parameters["outcome"] },
        )
    }

    @Test
    fun urlHelpOpenAndDismissAreCorrelatedAndDoNotReportAuthSuccessOrFailure() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnUrlHelpOpenRequested)
        viewModel.onIntent(LoginIntent.OnUrlHelpOpened)
        viewModel.onIntent(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.GotIt))
        viewModel.onIntent(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.GotIt))

        assertEquals(
            listOf("login_url_help_attempted", "login_url_help_opened", "login_url_help_dismissed"),
            analytics.events.map { it.name },
        )
        assertEquals("started", analytics.events[0].parameters["outcome"])
        assertEquals("succeeded", analytics.events[1].parameters["outcome"])
        assertEquals("cancelled", analytics.events[2].parameters["outcome"])
        assertEquals("got_it", analytics.events[2].parameters["reason_code"])
        assertTrue(analytics.events.all { it.parameters["screen"] == "login" })
        assertTrue(analytics.events.all { it.parameters["server_type"] == "storyteller" })
        assertFalse(analytics.events.any { it.name.startsWith("login_succeeded") || it.name.startsWith("login_failed") })
        assertEquals(3, analytics.breadcrumbs.size)
        assertEquals(
            listOf("started", "succeeded", "cancelled"),
            analytics.breadcrumbs.map { it.outcome },
        )
        assertEquals(1, analytics.breadcrumbs.map { it.correlationId }.distinct().size)
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun visibilityWithoutButtonRequestStillCreatesACompleteHelpOperation() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnUrlHelpOpened)
        viewModel.onIntent(LoginIntent.OnUrlHelpDismissed(UrlHelpDismissalReason.DismissRequest))

        assertEquals(
            listOf("login_url_help_attempted", "login_url_help_opened", "login_url_help_dismissed"),
            analytics.events.map { it.name },
        )
        assertEquals("dismiss_request", analytics.events.last().parameters["reason_code"])
        assertEquals(3, analytics.breadcrumbs.size)
        assertEquals(
            analytics.breadcrumbs.first().correlationId,
            analytics.breadcrumbs.last().correlationId,
        )
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun invalidUrlValidationDeduplicatesAcrossBlankReplacementUntilAValidUrl() {
        val analytics = RecordingAnalytics()
        val telemetry = LoginValidationTelemetry(analytics)

        telemetry.onUrlValidationChanged(
            error = null,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            LoginFieldError.InvalidUrl,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            LoginFieldError.InvalidUrl,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            error = null,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            LoginFieldError.InvalidUrl,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            error = null,
            hasValidServerUrl = true,
            serverType = ServerType.Storyteller,
        )
        telemetry.onUrlValidationChanged(
            LoginFieldError.InvalidUrl,
            hasValidServerUrl = false,
            serverType = ServerType.Storyteller,
        )

        assertEquals(
            listOf("login_validation_failed", "login_validation_failed"),
            analytics.events.map { it.name },
        )
        assertTrue(analytics.events.all { it.parameters["screen"] == "login" })
        assertTrue(analytics.events.all { it.parameters["field"] == "server_url" })
        assertTrue(analytics.events.all { it.parameters["reason_code"] == "invalid_url" })
        assertTrue(analytics.events.all { it.parameters["outcome"] == "failed" })
        assertFalse(
            analytics.events.any {
                "url" in it.parameters || "server_url" in it.parameters || "username" in it.parameters
            },
        )
        assertEquals(2, analytics.breadcrumbs.size)
        assertTrue(analytics.breadcrumbs.all { it.operation == "login_validation" })
        assertTrue(analytics.breadcrumbs.all { it.reasonCode == "invalid_url" })
        assertTrue(analytics.breadcrumbs.all { it.outcome == "failed" })
        assertTrue(analytics.breadcrumbs.all { !it.correlationId.isNullOrBlank() })
        assertEquals(2, analytics.breadcrumbs.map { it.correlationId }.distinct().size)
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun emptySignInShowsRequiredFieldErrorsAndReportsValidationWithoutAuthAttempt() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnSignInClicked)

        val state = viewModel.currentViewState()
        assertEquals(LoginFieldError.Required, state.urlError)
        assertEquals(LoginFieldError.Required, state.usernameError)
        assertEquals(LoginFieldError.Required, state.passwordError)
        assertFalse(state.isSignInEnabled)
        assertFalse(state.isLoading)
        assertEquals(listOf("login_validation_failed"), analytics.events.map { it.name })
        assertEquals("required_fields", analytics.events.single().parameters["field"])
        assertEquals("required_fields_missing", analytics.events.single().parameters["reason_code"])
        assertEquals("failed", analytics.events.single().parameters["outcome"])
        assertEquals(1, analytics.breadcrumbs.size)
        assertEquals("required_fields_missing", analytics.breadcrumbs.single().reasonCode)
        assertEquals("login_validation", analytics.breadcrumbs.single().operation)
        assertEquals("failed", analytics.breadcrumbs.single().outcome)
        assertFalse(analytics.breadcrumbs.single().correlationId.isNullOrBlank())
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun requiredFieldsValidationTelemetryUsesBoundedDimensions() {
        val analytics = RecordingAnalytics()
        val telemetry = LoginValidationTelemetry(analytics)

        telemetry.onRequiredFieldsMissing(ServerType.Storyteller)

        assertEquals(1, analytics.events.size)
        assertEquals("required_fields", analytics.events.single().parameters["field"])
        assertEquals("required_fields_missing", analytics.events.single().parameters["reason_code"])
        assertFalse(analytics.events.single().parameters.containsKey("username"))
        assertFalse(analytics.events.single().parameters.containsKey("password"))
        assertEquals(1, analytics.breadcrumbs.size)
        assertEquals(0, analytics.exceptions.size)
    }

    @Test
    fun passwordVisibilityChangeLogsOnlyBoundedVisibilityState() {
        val analytics = RecordingAnalytics()
        val viewModel = createViewModel(analytics)

        viewModel.onIntent(LoginIntent.OnPasswordVisibilityChanged(isVisible = true))
        viewModel.onIntent(LoginIntent.OnPasswordVisibilityChanged(isVisible = false))

        assertEquals(
            listOf("login_password_visibility_changed", "login_password_visibility_changed"),
            analytics.events.map { it.name },
        )
        assertEquals(listOf(true, false), analytics.events.map { it.parameters["is_visible"] })
        assertTrue(analytics.events.all { it.parameters["screen"] == "login" })
        assertTrue(analytics.events.all { it.parameters["outcome"] == "succeeded" })
        assertTrue(analytics.events.all { "password" !in it.parameters && "value" !in it.parameters })
        assertEquals(0, analytics.breadcrumbs.size)
        assertEquals(0, analytics.exceptions.size)
    }

    private fun createViewModel(analytics: RecordingAnalytics) = LoginViewModel(
        loginUseCase = LoginUseCase(StubLoginRepository),
        analytics = analytics,
        onSignInSuccess = {},
        onBackClick = {},
    )

    private companion object {
        const val ADDRESS = "http://localhost:8796"
        val FOUND = ServerProbeResult.Found(ServerType.Storyteller, supportsBrowserSignIn = false)
    }

    private object StubLoginRepository : LoginRepository {
        override suspend fun login(
            serverType: ServerType,
            serverUrl: String,
            username: String,
            password: String,
            existingServerId: String?,
        ): CompletableResult = error("Login is outside the picker test scope")

        override suspend fun loginWithOAuth(
            serverType: ServerType,
            serverUrl: String,
            existingServerId: String?,
        ): CompletableResult = error("OAuth is outside the picker test scope")

        override suspend fun getServerConfig(serverId: String) = null
    }
}

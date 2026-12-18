package com.retro99.dropbox.ui

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxConnectOutcome
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import com.retro99.server.dropbox.DropboxSignIn
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.server.dropbox.DropboxSync
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0231: the Connect screen opened from the audio offer turns sharing on only after a sign-in that can write. */
@OptIn(ExperimentalCoroutinesApi::class)
class DropboxConnectViewModelAudioTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private val token = """{"access_token":"AT","token_type":"bearer","expires_in":14400,"refresh_token":"RT","scope":"files.content.read","account_id":"dbid:a"}"""

    private class Harness(val vm: DropboxConnectViewModel, val prefs: InMemoryPreferences, val callbacks: DropboxOAuthCallbackRegistry)

    private fun TestScope.harness(
        outcome: DropboxConnectOutcome,
        writeGranted: Boolean?,
        client: HttpClient = HttpClient(MockEngine { respond(token, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }) { expectSuccess = false },
        syncOf: (TestScope, DropboxStateStore) -> DropboxSync = { scope, states -> DropboxSync(scope.backgroundScope, { null }, states, { 0 }) },
    ): Harness {
        val prefs = InMemoryPreferences()
        val states = DropboxStateStore(prefs) { "u" }
        val callbacks = DropboxOAuthCallbackRegistry()
        val signIn = DropboxSignIn(
            config = DropboxConfiguration("key"),
            http = { client },
            callbacks = callbacks,
            connect = { _, _ -> states.noteWriteScope("srv", writeGranted); outcome },
        )
        val sync = syncOf(this, states)
        return Harness(DropboxConnectViewModel(null, true, signIn, sync, prefs), prefs, callbacks)
    }

    private fun Harness.sharingOn() = prefs.getBoolean(PreferencesKey.PreparedAudioDropboxSend, false)

    /** The token exchange runs off the test thread: wait in real time until the sign-in has ended one way or the other. */
    private suspend fun Harness.comeBack(query: (String) -> String) {
        val connected = CompletableDeferred<Unit>()
        vm.continueToDropbox(
            openUrl = { url -> callbacks.handleRedirect("parrot://dropbox/callback?" + query(Url(url).parameters["state"]!!)) },
            onConnected = { _, _ -> connected.complete(Unit) },
        )
        settle(connected)
    }

    private suspend fun Harness.settle(connected: CompletableDeferred<Unit> = CompletableDeferred()) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { while (!connected.isCompleted && vm.state.value.step == DropboxConnectStep.Waiting) delay(10) }
    }

    @Test fun `a finished sign-in that can write turns sharing on`() = runTest {
        val h = harness(DropboxConnectOutcome.Connected("srv"), writeGranted = true)
        h.comeBack { "code=C1&state=$it" }
        assertTrue(h.sharingOn())
    }

    @Test fun `cancel leaves sharing off`() = runTest {
        val h = harness(DropboxConnectOutcome.Connected("srv"), writeGranted = true)
        h.vm.continueToDropbox(openUrl = { h.vm.cancel() }, onConnected = { _, _ -> })
        h.settle()
        assertFalse(h.sharingOn())
    }

    @Test fun `a refused sign-in leaves sharing off`() = runTest {
        val h = harness(DropboxConnectOutcome.Connected("srv"), writeGranted = true)
        h.comeBack { "error=access_denied&state=$it" }
        assertFalse(h.sharingOn())
    }

    @Test fun `a failed sign-in leaves sharing off`() = runTest {
        val down = HttpClient(MockEngine { error("connect failed") }) { expectSuccess = false }
        val h = harness(DropboxConnectOutcome.Connected("srv"), writeGranted = true, client = down)
        h.comeBack { "code=C1&state=$it" }
        assertFalse(h.sharingOn())
    }

    @Test fun `a re-consent that finishes without the write scope leaves sharing off`() = runTest {
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = false)
        h.comeBack { "code=C1&state=$it" }
        assertFalse(h.sharingOn())
    }

    @Test fun `a re-consent that grants the write scope turns sharing on`() = runTest {
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = true)
        h.comeBack { "code=C1&state=$it" }
        assertTrue(h.sharingOn())
    }

    /** The write scope shows in the status only once the refresh has run: the decision must come after it. */
    private class WriteKnownAfterRefresh(states: DropboxStateStore) : DropboxSync(CoroutineScope(Dispatchers.Unconfined), { null }, states, { 0 }) {
        var refreshed = false
        override fun refresh(serverId: String): Job { refreshed = true; return Job().apply { complete() } }
        override suspend fun status(serverId: String) = DropboxStatus(null, null, 0, 0, DropboxPhase.Idle, canWrite = refreshed)
    }

    @Test fun `a re-consent decides on the status after the refresh`() = runTest {
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = true, syncOf = { _, states -> WriteKnownAfterRefresh(states) })
        h.comeBack { "code=C1&state=$it" }
        assertTrue(h.sharingOn())
    }

    /** QA-BUG-0339: a refresh slower than the wait shows a state and decides from the status it ends with. */
    private class SlowRefresh(states: DropboxStateStore) : DropboxSync(CoroutineScope(Dispatchers.Unconfined), { null }, states, { 0 }) {
        val refresh = Job()
        override fun refresh(serverId: String): Job = refresh
        override suspend fun status(serverId: String) = DropboxStatus(null, null, 0, 0, DropboxPhase.Idle, canWrite = refresh.isCompleted)
    }

    @Test fun `a slow refresh after a re-consent says so and decides from the fresh status`() = runTest {
        lateinit var slow: SlowRefresh
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = true, syncOf = { _, states -> SlowRefresh(states).also { slow = it } })
        h.vm.refreshWaitMs = 50
        val connected = CompletableDeferred<Unit>()
        h.vm.continueToDropbox(
            openUrl = { url -> h.callbacks.handleRedirect("parrot://dropbox/callback?code=C1&state=" + Url(url).parameters["state"]!!) },
            onConnected = { _, _ -> connected.complete(Unit) },
        )
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (h.vm.state.value.step != DropboxConnectStep.Finishing) delay(10) }
            assertFalse(connected.isCompleted)
            assertFalse(h.sharingOn())
            slow.refresh.complete()
            withTimeout(5_000) { connected.await() }
        }
        assertTrue(h.sharingOn())
    }

    /** QA-BUG-0339 round 2: a refresh that never ends must not leave the Finishing step with no way out. */
    private class NeverRefresh(states: DropboxStateStore) : DropboxSync(CoroutineScope(Dispatchers.Unconfined), { null }, states, { 0 }) {
        override fun refresh(serverId: String): Job = Job()
    }

    private fun Harness.signIns() = prefs.getStringOrNull(PreferencesKey.PreparedAudioDropboxSignIns)

    private fun Harness.comeBackWithoutWaiting(onConnected: () -> Unit = {}) = vm.continueToDropbox(
        openUrl = { url -> callbacks.handleRedirect("parrot://dropbox/callback?code=C1&state=" + Url(url).parameters["state"]!!) },
        onConnected = { _, _ -> onConnected() },
    )

    @Test fun `a refresh that never ends after a re-consent fails and leaves sharing as it was`() = runTest {
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = true, syncOf = { _, states -> NeverRefresh(states) })
        h.vm.refreshWaitMs = 20
        h.vm.finishWaitMs = 50
        var connected = false
        h.comeBackWithoutWaiting { connected = true }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (h.vm.state.value.step != DropboxConnectStep.Failed) delay(10) }
        }
        assertFalse(connected)
        assertFalse(h.sharingOn())
        assertEquals(null, h.signIns())
    }

    @Test fun `Back during Finishing leaves the sharing setting as it was`() = runTest {
        lateinit var slow: SlowRefresh
        val h = harness(DropboxConnectOutcome.Reconnected("srv"), writeGranted = true, syncOf = { _, states -> SlowRefresh(states).also { slow = it } })
        h.vm.refreshWaitMs = 20
        var connected = false
        h.comeBackWithoutWaiting { connected = true }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (h.vm.state.value.step != DropboxConnectStep.Finishing) delay(10) }
            // Leaving the screen clears the view model and ends its scope.
            h.vm.viewModelScope.cancel()
            slow.refresh.complete()
            delay(200)
        }
        assertFalse(connected)
        assertFalse(h.sharingOn())
        assertEquals(null, h.signIns())
    }
}

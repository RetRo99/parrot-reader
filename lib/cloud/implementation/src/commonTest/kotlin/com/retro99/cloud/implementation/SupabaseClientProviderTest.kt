package com.retro99.cloud.implementation

import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class, SupabaseInternal::class)
class SupabaseClientProviderTest {
    private lateinit var userRegistry: FakeUserRegistry

    @BeforeTest
    fun setup() {
        prepareSupabaseHostPlatform()
        // Auth's platform setup launches on Dispatchers.Main, which a host JVM does not have.
        Dispatchers.setMain(StandardTestDispatcher())
        userRegistry = FakeUserRegistry()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `session stays loaded when the app goes to the background`() = runTest {
        val configuredProvider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        configuredProvider.withProfileSession("profile-a") { }

        // supabase-kt's lifecycle callbacks reset the status to Initializing on background,
        // and background RPCs then went out with only the publishable key.
        assertEquals(false, configuredProvider.client.auth.config.enableLifecycleCallbacks)
    }

    @Test
    fun `profile operation catches up after registry changes`() = runTest {
        val provider = unconfiguredProvider()
        provider.withProfileSession("profile-a") { }
        userRegistry.switchTo("profile-b")

        val result = provider.withProfileSession("profile-b") {
            "profile-b"
        }

        assertEquals("profile-b", result)
    }

    @Test
    fun `rollback restores original profile after active profile changes`() = runTest {
        val preferences = InMemoryPreferences()
        val sessionManager = CloudSessionManager(preferences)
        val configuredProvider = configuredProvider(sessionManager)
        val originalSession = session("account-a")

        configuredProvider.withProfileSession("profile-a") {
            configuredProvider.client.auth.sessionManager.saveSession(session("account-b"))
            userRegistry.switchTo("profile-b")

            configuredProvider.replaceCurrentProfileSession("profile-a", originalSession)

            assertEquals(
                "account-a",
                sessionManager.forProfile("profile-a").loadSessionOrNull()?.user?.id,
            )
            assertEquals("profile-b", userRegistry.getActiveProfileId())
        }
    }

    @Test
    fun `existing observer follows replacement client for the same profile`() = runTest {
        val configuredProvider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        configuredProvider.withProfileSession("profile-a") { }
        val statuses = mutableListOf<SessionStatus>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            configuredProvider.observeActiveSessionState().collect { state ->
                statuses.add(state.status)
            }
        }
        runCurrent()
        assertIs<SessionStatus.NotAuthenticated>(statuses.last())
        val originalClient = configuredProvider.client

        configuredProvider.withProfileSession("profile-a") {
            configuredProvider.replaceCurrentProfileSession("profile-a", null)
        }
        runCurrent()
        assertNotSame(originalClient, configuredProvider.client)
        configuredProvider.withProfileSession("profile-a") {
            configuredProvider.client.auth.importSession(session("account-a"), autoRefresh = false)
        }
        runCurrent()

        val authenticated = assertIs<SessionStatus.Authenticated>(statuses.last())
        assertEquals("account-a", authenticated.session.user?.id)
    }

    @Test
    fun `a slow observer never receives the previous profile account`() = runTest {
        val provider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        provider.withProfileSession("profile-a") {
            provider.client.auth.importSession(session("account-a"), autoRefresh = false)
        }
        val collectorStarted = CompletableDeferred<Unit>()
        val resumeCollector = CompletableDeferred<Unit>()
        val receivedCurrentAccount = CompletableDeferred<Unit>()
        val accounts = mutableListOf<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            provider.observeActiveSessionState().collect { state ->
                collectorStarted.complete(Unit)
                resumeCollector.await()
                if (state.status is SessionStatus.Authenticated) {
                    val id = state.status.session.user?.id
                    accounts.add(id)
                    if (id == "account-b") receivedCurrentAccount.complete(Unit)
                }
            }
        }
        collectorStarted.await()
        runCurrent()

        userRegistry.switchTo("profile-b")
        provider.withProfileSession("profile-b") {
            provider.client.auth.importSession(session("account-b"), autoRefresh = false)
        }
        resumeCollector.complete(Unit)
        receivedCurrentAccount.await()

        assertEquals(listOf<String?>("account-b"), accounts)
    }

    @Test
    fun `profile switch hides previous account before the session lock is released`() = runTest {
        val configuredProvider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        val states = mutableListOf<CloudSessionState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            configuredProvider.observeActiveSessionState().collect { state -> states.add(state) }
        }

        configuredProvider.withProfileSession("profile-a") {
            configuredProvider.client.auth.importSession(session("account-a"), autoRefresh = false)
            userRegistry.switchTo("profile-b")
            runCurrent()

            assertIs<SessionStatus.Initializing>(configuredProvider.currentSessionState().status)
            assertNull(configuredProvider.currentSessionState().accountId)
            assertIs<SessionStatus.Initializing>(states.last().status)
            assertFailsWith<IllegalStateException> { configuredProvider.client }
        }
        configuredProvider.withProfileSession("profile-b") {
            val state = configuredProvider.currentSessionState()
            assertIs<SessionStatus.NotAuthenticated>(state.status)
        }
    }

    @Test
    fun `restoration returns authentication for the requested profile`() = runTest {
        val configuredProvider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        val auth = configuredProvider.withProfileSession("profile-a") {
            configuredProvider.client.auth
        }
        auth.importSession(session("account-a"), autoRefresh = false)

        val restoredState = configuredProvider.restoreSession("profile-a")

        assertIs<SessionStatus.Authenticated>(restoredState.status)
        assertEquals("account-a", restoredState.accountId)
    }

    @Test
    fun `restoration does not wait for a pinned profile operation`() = runTest {
        val configuredProvider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        val lockAcquired = CompletableDeferred<Unit>()
        val releaseLock = CompletableDeferred<Unit>()
        val pinnedOperation = async {
            configuredProvider.withProfileSession("profile-a") {
                lockAcquired.complete(Unit)
                releaseLock.await()
            }
        }
        lockAcquired.await()

        try {
            val restoration = async { configuredProvider.restoreSession("profile-a") }
            runCurrent()

            assertTrue(restoration.isCompleted)
            assertIs<SessionStatus.NotAuthenticated>(restoration.await().status)
        } finally {
            releaseLock.complete(Unit)
            pinnedOperation.await()
        }
    }

    @Test
    fun `restoration distinguishes revoked sessions from explicit sign out`() = runTest {
        val sessionManager = CloudSessionManager(InMemoryPreferences())
        val configuredProvider = configuredProvider(sessionManager)
        configuredProvider.withProfileSession("profile-a") {
            val auth = configuredProvider.client.auth
            auth.importSession(session("account-a"), autoRefresh = false)
            auth.clearSession()
        }
        userRegistry.switchTo("profile-b")
        configuredProvider.withProfileSession("profile-b") {
            assertNull(configuredProvider.currentSessionState().accountId)
        }
        userRegistry.switchTo("profile-a")
        configuredProvider.withProfileSession("profile-a") {
            val revokedState = configuredProvider.currentSessionState()
            assertIs<SessionStatus.NotAuthenticated>(revokedState.status)
            assertEquals("account-a", revokedState.accountId)

            configuredProvider.invalidateCurrentProfileCredentials("profile-a")
            configuredProvider.replaceCurrentProfileSession("profile-a", null)

            assertNull(configuredProvider.currentSessionState().accountId)
            assertNull(sessionManager.reauthenticationAccountId("profile-a"))
        }
    }

    // QA-BUG-0556 round 3: renamed-book redirects belong to one session; every way it ends passes through here.
    private suspend fun sessionEndsAfterRename(end: suspend (SupabaseClientProvider) -> Unit) {
        val provider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        provider.withProfileSession("profile-a") {
            provider.client.auth.importSession(session("account-a"), autoRefresh = false)
            LibraryBookRedirects.record("old-book", "new-book")
            end(provider)
        }
        assertNull(LibraryBookRedirects.target("old-book"))
    }

    @Test
    fun `the Sign out button forgets where renamed books went`() = runTest {
        sessionEndsAfterRename {
            // As the repository's signOut: the server call may fail offline, and the finally still ends the session.
            try {
                it.invalidateCurrentProfileCredentials("profile-a")
                it.client.auth.signOut(io.github.jan.supabase.auth.SignOutScope.LOCAL)
            } catch (_: io.github.jan.supabase.exceptions.HttpRequestException) {
            } finally {
                it.replaceCurrentProfileSession("profile-a", null)
            }
        }
    }

    @Test
    fun `a forced sign-out when the sign-in expired forgets where renamed books went`() = runTest {
        sessionEndsAfterRename { it.replaceCurrentProfileSession("profile-a", null) }
    }

    @Test
    fun `the pending-auth cleanup forgets where renamed books went`() = runTest {
        sessionEndsAfterRename {
            it.invalidateCurrentProfileCredentials("profile-a")
            it.replaceCurrentProfileSession("profile-a", null)
        }
    }

    @Test
    fun `account deletion forgets where renamed books went`() = runTest {
        sessionEndsAfterRename {
            try {
                it.invalidateCurrentProfileCredentials("profile-a")
            } finally {
                it.replaceCurrentProfileSession("profile-a", null)
            }
        }
    }

    @Test
    fun `restoring a session keeps where renamed books went`() = runTest {
        val provider = configuredProvider(CloudSessionManager(InMemoryPreferences()))
        provider.withProfileSession("profile-a") {
            LibraryBookRedirects.record("old-book", "new-book")
            provider.replaceCurrentProfileSession("profile-a", session("account-a"))
        }
        assertEquals("new-book", LibraryBookRedirects.target("old-book"))
        LibraryBookRedirects.clear()
    }

    private fun unconfiguredProvider(): SupabaseClientProvider {
        return SupabaseClientProvider(
            configuration = CloudConfiguration(
                supabaseUrl = "",
                publishableKey = "",
            ),
            cloudSessionManager = CloudSessionManager(InMemoryPreferences()),
            userRegistry = userRegistry,
        )
    }

    private fun configuredProvider(sessionManager: CloudSessionManager): SupabaseClientProvider {
        return SupabaseClientProvider(
            configuration = CloudConfiguration(
                supabaseUrl = "https://example.supabase.co",
                publishableKey = "test-key",
            ),
            cloudSessionManager = sessionManager,
            userRegistry = userRegistry,
        )
    }

    private fun session(accountId: String): UserSession {
        return UserSession(
            accessToken = "access-token-$accountId",
            refreshToken = "refresh-token-$accountId",
            expiresIn = 3600,
            tokenType = "bearer",
            user = UserInfo(
                aud = "authenticated",
                id = accountId,
            ),
        )
    }
}

internal class FakeUserRegistry : UserRegistry {
    private val profiles = listOf(
        UserProfile(
            id = "profile-a",
            name = "Profile A",
            createdAt = 0L,
        ),
        UserProfile(
            id = "profile-b",
            name = "Profile B",
            createdAt = 0L,
        ),
    )
    private val activeProfile = MutableStateFlow(profiles.first())

    fun switchTo(profileId: String) {
        activeProfile.value = profiles.first { profile -> profile.id == profileId }
    }

    override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(profiles)

    override suspend fun getAllProfiles(): List<UserProfile> = profiles

    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile =
        error("Not used")

    override suspend fun updateProfile(profile: UserProfile) = Unit

    override suspend fun deleteProfile(profileId: String) = Unit

    override suspend fun getProfile(profileId: String): UserProfile? =
        profiles.firstOrNull { profile -> profile.id == profileId }

    override fun observeActiveProfile(): Flow<UserProfile?> = activeProfile

    override suspend fun getActiveProfile(): UserProfile = activeProfile.value

    override fun getActiveProfileId(): String = activeProfile.value.id

    override suspend fun setActiveProfile(profileId: String) {
        switchTo(profileId)
    }

    override suspend fun clearActiveProfile() = Unit

    override suspend fun hasProfiles(): Boolean = true

    override fun isProfileActive(): Boolean = true
}

package com.retro99.cloud.implementation

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import io.github.jan.supabase.SupabaseLoggingProcessorFactory
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.logging.SupabaseLoggingProcessor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * QA-BUG-3411: restoreSession answered signed-out for a profile whose stored session was intact. Each test parks a
 * profile switch, or supabase-kt's own start-up of the client, at one exact point (a latch on a Preferences read or
 * write, on a log line, or an injected cancellation) and then asks for the session, so no timing or CPU load is
 * involved.
 */
@OptIn(ExperimentalCoroutinesApi::class, SupabaseInternal::class)
class SupabaseClientRestoreRaceTest {
    @Test
    fun `restoreSession waits for a profile switch that published its client but has not read the stored session`() =
        hostTest {
            val cloud = Cloud()
            cloud.store(PROFILE_A, ACCOUNT_A)
            val gate = Gate()
            cloud.preferences.beforeGet = once(PreferencesKey.CloudSessionAccount(PROFILE_A)) { gate.hold() }
            // The switch publishes the client and then parks on its first read of the stored session.
            val switching = launch(Dispatchers.Default) { cloud.provider.withProfileSession(PROFILE_A) { } }
            try {
                gate.entered.await()
                // supabase-kt's own start-up has moved the published client out of Initializing by now.
                cloud.provider.client.auth.awaitInitialization()

                val restoring = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.restoreSession(PROFILE_A) }
                val early = if (restoring.isCompleted) restoring.await() else null
                assertNull(early, "restoreSession answered while the profile switch had not read the stored session")

                gate.open()
                switching.join()
                val restored = restoring.await()
                assertIs<SessionStatus.Authenticated>(restored.status)
                assertEquals(ACCOUNT_A, restored.accountId)
            } finally {
                gate.open()
            }
        }

    @Test
    fun `restoreSession completes a profile switch that failed after publishing its client`() = hostTest {
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.failFirstSessionRead()
        assertFailsWith<CancellationException> { cloud.provider.withProfileSession(PROFILE_A) { } }

        val restored = cloud.provider.restoreSession(PROFILE_A)

        assertIs<SessionStatus.Authenticated>(restored.status)
        assertEquals(ACCOUNT_A, restored.accountId)
    }

    @Test
    fun `a profile switch after a failed one reuses the published client and restores the stored session`() = hostTest {
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.failFirstSessionRead()
        assertFailsWith<CancellationException> { cloud.provider.withProfileSession(PROFILE_A) { } }
        val published = cloud.provider.client

        val status = cloud.provider.withProfileSession(PROFILE_A) {
            assertSame(published, cloud.provider.client)
            cloud.provider.client.auth.sessionStatus.value
        }

        assertIs<SessionStatus.Authenticated>(status)
    }

    @Test
    fun `a retiring client never lends its signed-out status to the incoming profile`() = hostTest {
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.store(PROFILE_B, ACCOUNT_B)
        val outgoing = cloud.provider.withProfileSession(PROFILE_A) { cloud.provider.client.auth.sessionManager }
        val gate = Gate()
        cloud.preferences.beforePut = once(PreferencesKey.CloudSession(PROFILE_A, ACCOUNT_A)) { gate.hold() }
        val saving = launch(Dispatchers.Default) { outgoing.saveSession(session(ACCOUNT_A)) }
        try {
            gate.entered.await()
            cloud.profiles.switchTo(PROFILE_B)
            // The switch has set the outgoing client signed-out and now waits in invalidate() for the pending save.
            val switching = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.withProfileSession(PROFILE_B) { } }
            assertTrue(switching.isActive)
            // A read of the state waits for the client being finished (QA-BUG-3470); it never lends a signed-out status.
            val reading = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.currentSessionState() }
            assertTrue(reading.isActive)
            val restoring = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.restoreSession(PROFILE_B) }
            assertTrue(restoring.isActive)

            gate.open()
            saving.join()
            switching.await()
            val restored = restoring.await()
            assertIs<SessionStatus.Authenticated>(restored.status)
            assertEquals(ACCOUNT_B, restored.accountId)
            assertEquals(ACCOUNT_B, reading.await().accountId)
        } finally {
            gate.open()
        }
    }

    @Test
    fun `the start-up of a fresh client never overwrites the session its profile switch restored`() = hostTest {
        // supabase-kt's start-up checks that the status is still Initializing and, a moment later, writes
        // NotAuthenticated. Parked between the two, its write must not land on the session restored meanwhile.
        val startUp = Gate()
        val parking = ParkStartUp(startUp)
        val cloud = Cloud(authLogging = { _ -> parking })
        cloud.store(PROFILE_A, ACCOUNT_A)
        var startUpJobs = emptyList<Job>()
        cloud.preferences.beforeGet = once(PreferencesKey.CloudSessionAccount(PROFILE_A)) {
            startUp.awaitEntered()
            startUpJobs = cloud.provider.client.auth.authScope.coroutineContext.job.children.toList()
        }
        try {
            // The switch reads the stored session only once start-up is parked, then runs as far as it can.
            val switching = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.withProfileSession(PROFILE_A) { } }
            startUp.open()
            assertEquals(1, startUpJobs.size, "supabase-kt runs exactly one start-up coroutine")
            startUpJobs.joinAll()
            switching.await()

            val restored = cloud.provider.restoreSession(PROFILE_A)
            assertIs<SessionStatus.Authenticated>(restored.status)
            assertEquals(ACCOUNT_A, restored.accountId)
        } finally {
            startUp.open()
        }
    }

    @Test
    fun `a restore that lands while a session replacement starts its client leaves the replaced session in place`() =
        hostTest {
            // A replacement publishes its new client before it imports its session. A restore that finds that
            // client not loaded yet must wait for the replacement, not load the session stored from before it
            // (none) and import that over the replaced one: the user would be left signed out.
            val startUp = Gate()
            val parking = ParkStartUp(startUp).apply { armed = false }
            val cloud = Cloud(authLogging = { _ -> parking })
            cloud.store(PROFILE_A, ACCOUNT_A)
            cloud.provider.withProfileSession(PROFILE_A) { }
            parking.armed = true
            try {
                // The replacement client's own start-up parks, so the replacement waits right after publishing it.
                val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                    cloud.provider.replaceCurrentProfileSession(PROFILE_A, session(ACCOUNT_B))
                }
                startUp.entered.await()
                assertTrue(replacing.isActive, "The replacement ended before it published its client")
                val reading = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.currentSessionState() }
                assertTrue(reading.isActive, "The read answered before the replacement's client was ready")
                val restoring = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.restoreSession(PROFILE_A) }
                assertTrue(restoring.isActive)

                startUp.open()
                replacing.await()
                val restored = restoring.await()
                assertIs<SessionStatus.Authenticated>(restored.status)
                assertEquals(ACCOUNT_B, restored.accountId)
                assertEquals(ACCOUNT_B, reading.await().accountId)
                assertEquals(ACCOUNT_B, cloud.provider.currentSessionState().accountId)
            } finally {
                startUp.open()
            }
        }

    @Test
    fun `an observer finishes the client of a session replacement that was cancelled after it published it`() =
        hostTest {
            // A replacement cancelled while its new client starts leaves that client published and not ready. The
            // observer that is already running must finish its start-up (QA-BUG-3465), not report Initializing
            // until some later switch or restore happens to do it.
            val startUp = Gate()
            val parking = ParkStartUp(startUp).apply { armed = false }
            val cloud = Cloud(authLogging = { _ -> parking })
            cloud.provider.withProfileSession(PROFILE_A) { }
            val observed = MutableStateFlow<CloudSessionState?>(null)
            backgroundScope.launch { cloud.provider.observeActiveSessionState().collect { observed.value = it } }
            try {
                observed.first { it?.status is SessionStatus.NotAuthenticated }
                parking.armed = true
                val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                    cloud.provider.replaceCurrentProfileSession(PROFILE_A, null)
                }
                startUp.entered.await()
                replacing.cancelAndJoin()
                startUp.open()

                // Real time, off the test dispatcher: the observer needs the test scheduler while this waits.
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { observed.first { it?.status != SessionStatus.Initializing } }
                }
                assertIs<SessionStatus.NotAuthenticated>(observed.value?.status)
                assertIs<SessionStatus.NotAuthenticated>(cloud.provider.currentSessionState().status)
            } finally {
                startUp.open()
            }
        }

    @Test
    fun `a session replacement whose caller is cancelled while its client starts still ends with the new session`() =
        hostTest {
            // QA-BUG-3467: the rollback after ProfileAlreadyLinked is a replacement; a cancelled caller must not lose it.
            val startUp = Gate()
            val parking = ParkStartUp(startUp).apply { armed = false }
            val cloud = Cloud(authLogging = { _ -> parking })
            cloud.store(PROFILE_A, ACCOUNT_A)
            cloud.provider.withProfileSession(PROFILE_A) { }
            parking.armed = true
            try {
                val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                    cloud.provider.replaceCurrentProfileSession(PROFILE_A, session(ACCOUNT_B))
                }
                startUp.entered.await()
                replacing.cancelAndJoin()
                startUp.open()

                val restored = withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { cloud.provider.restoreSession(PROFILE_A) }
                }
                assertIs<SessionStatus.Authenticated>(restored?.status)
                assertEquals(ACCOUNT_B, restored?.accountId)
            } finally {
                startUp.open()
            }
        }

    @Test
    fun `a session replacement cancelled while it retires the old client still ends with the new session`() = hostTest {
        // The window between initialized=false and createClient: invalidate() waits for a pending save, and a
        // cancellation there used to leave the old client unready and the new session never imported.
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        val outgoing = cloud.provider.withProfileSession(PROFILE_A) { cloud.provider.client.auth.sessionManager }
        val gate = Gate()
        cloud.preferences.beforePut = once(PreferencesKey.CloudSession(PROFILE_A, ACCOUNT_A)) { gate.hold() }
        val saving = launch(Dispatchers.Default) { outgoing.saveSession(session(ACCOUNT_A)) }
        try {
            gate.entered.await()
            val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                cloud.provider.replaceCurrentProfileSession(PROFILE_A, session(ACCOUNT_B))
            }
            assertTrue(replacing.isActive)
            replacing.cancel()
            gate.open()
            saving.join()
            replacing.join()

            val restored = withContext(Dispatchers.Default) {
                withTimeoutOrNull(5_000) { cloud.provider.restoreSession(PROFILE_A) }
            }
            assertIs<SessionStatus.Authenticated>(restored?.status)
            assertEquals(ACCOUNT_B, restored?.accountId)
        } finally {
            gate.open()
        }
    }

    @Test
    fun `currentSessionState finishes a client that a cancelled switch left unready`() = hostTest {
        // QA-BUG-3470: no observer is running, so nobody else finishes the client; the read must not answer Initializing.
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.failFirstSessionRead()
        assertFailsWith<CancellationException> { cloud.provider.withProfileSession(PROFILE_A) { } }

        val state = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { cloud.provider.currentSessionState() } }

        assertIs<SessionStatus.Authenticated>(state?.status)
        assertEquals(ACCOUNT_A, state?.accountId)
    }

    @Test
    fun `a client whose start-up never completes does not block a switch to another profile`() = hostTest {
        // QA-BUG-3468: awaitInitialization ran under profileMutex and clientChange.
        val startUp = Gate()
        val parking = ParkStartUp(startUp)
        val cloud = Cloud(authLogging = { _ -> parking })
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.store(PROFILE_B, ACCOUNT_B)
        // Profile A's caller ends with "inactive profile" once the profile has switched: not what is tested here.
        val switching = launch(Dispatchers.Default) { runCatching { cloud.provider.withProfileSession(PROFILE_A) { } } }
        try {
            startUp.entered.await()
            cloud.profiles.switchTo(PROFILE_B)

            val status = withContext(Dispatchers.Default) {
                withTimeoutOrNull(5_000) {
                    cloud.provider.withProfileSession(PROFILE_B) { cloud.provider.client.auth.sessionStatus.value }
                }
            }
            assertIs<SessionStatus.Authenticated>(status, "The switch to profile B waited for profile A's start-up")
        } finally {
            switching.cancel()
            startUp.open()
        }
    }

    @Test
    fun `a client whose start-up never completes does not block a sign-out`() = hostTest {
        val startUp = Gate()
        val parking = ParkStartUp(startUp)
        val cloud = Cloud(authLogging = { _ -> parking })
        cloud.store(PROFILE_A, ACCOUNT_A)
        val switching = launch(Dispatchers.Default) { runCatching { cloud.provider.withProfileSession(PROFILE_A) { } } }
        try {
            startUp.entered.await()

            val ended = withContext(Dispatchers.Default) {
                withTimeoutOrNull(5_000) { cloud.provider.replaceCurrentProfileSession(PROFILE_A, null) }
            }
            assertEquals(Unit, ended, "The sign-out waited for the client's start-up")
            val restored = withContext(Dispatchers.Default) {
                withTimeoutOrNull(5_000) { cloud.provider.restoreSession(PROFILE_A) }
            }
            assertIs<SessionStatus.NotAuthenticated>(restored?.status)
        } finally {
            switching.cancel()
            startUp.open()
        }
    }

    @Test
    fun `a restore between the credential step and the replacement of a sign-out ends signed out`() = hostTest {
        // QA-BUG-3469: signOut = invalidate credentials, auth.signOut(LOCAL) (a network call), replace(null).
        // A restore landing anywhere in between must not bring the cleared session back.
        val startUp = Gate()
        val parking = ParkStartUp(startUp).apply { armed = false }
        val cloud = Cloud(authLogging = { _ -> parking })
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.provider.withProfileSession(PROFILE_A) { }
        cloud.provider.invalidateCurrentProfileCredentials(PROFILE_A)
        val duringSignOut = cloud.provider.restoreSession(PROFILE_A)
        assertNull(duringSignOut.accountId, "The cleared account came back after the credential step")
        assertNull(cloud.storage.getStringOrNull(PreferencesKey.CloudSessionAccount(PROFILE_A)))
        parking.armed = true
        try {
            val replacing = async(start = CoroutineStart.UNDISPATCHED) {
                cloud.provider.replaceCurrentProfileSession(PROFILE_A, null)
            }
            startUp.entered.await()
            val restoring = async(start = CoroutineStart.UNDISPATCHED) { cloud.provider.restoreSession(PROFILE_A) }
            assertTrue(restoring.isActive)

            startUp.open()
            replacing.await()
            assertIs<SessionStatus.NotAuthenticated>(restoring.await().status)
            assertNull(cloud.storage.getStringOrNull(PreferencesKey.CloudSessionAccount(PROFILE_A)))
            assertIs<SessionStatus.NotAuthenticated>(cloud.provider.currentSessionState().status)
        } finally {
            startUp.open()
        }
    }
}


/** QA-BUG-3515: a cancelled, not joined restore must not write a session after a quick A to B to A profile switch. */
@OptIn(ExperimentalCoroutinesApi::class, SupabaseInternal::class)
class SupabaseClientSwitchStressTest {
    @Test
    fun `200 quick A to B to A switches with a slow restore leave each profile its own session`() = hostTest {
        val cloud = Cloud()
        cloud.store(PROFILE_A, ACCOUNT_A)
        cloud.store(PROFILE_B, ACCOUNT_B)
        // The controlled delay: every session write of a restore takes a moment, so a cancelled restore is caught mid-write.
        cloud.preferences.beforePut = { Thread.sleep(1) }
        val failures = mutableListOf<String>()
        withContext(Dispatchers.Default) {
            repeat(ITERATIONS) { i ->
                cloud.profiles.switchTo(PROFILE_A)
                val a = launch { runCatching { cloud.provider.withProfileSession(PROFILE_A) { } } }
                kotlinx.coroutines.delay((i % 3).toLong())
                cloud.profiles.switchTo(PROFILE_B)
                val b = launch { runCatching { cloud.provider.withProfileSession(PROFILE_B) { } } }
                kotlinx.coroutines.delay((i % 2).toLong())
                cloud.profiles.switchTo(PROFILE_A)
                joinAll(a, b)
                cloud.provider.withProfileSession(PROFILE_A) { }
                val state = cloud.provider.currentSessionState()
                val storedA = cloud.storage.getStringOrNull(PreferencesKey.CloudSessionAccount(PROFILE_A))
                val storedB = cloud.storage.getStringOrNull(PreferencesKey.CloudSessionAccount(PROFILE_B))
                val foreign = cloud.storage.getStringOrNull(PreferencesKey.CloudSession(PROFILE_A, ACCOUNT_B)) != null ||
                    cloud.storage.getStringOrNull(PreferencesKey.CloudSession(PROFILE_B, ACCOUNT_A)) != null
                if (state.accountId != ACCOUNT_A || state.status !is SessionStatus.Authenticated ||
                    storedA != ACCOUNT_A || storedB != ACCOUNT_B || foreign
                ) failures += "iteration $i: published=${state.accountId}/${state.status} storedA=$storedA storedB=$storedB foreign=$foreign"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} of $ITERATIONS failed: ${failures.take(3)}")
    }

    private companion object {
        const val ITERATIONS = 200
    }
}

private const val PROFILE_A = "profile-a"
private const val PROFILE_B = "profile-b"
private const val ACCOUNT_A = "account-a"
private const val ACCOUNT_B = "account-b"

@OptIn(ExperimentalCoroutinesApi::class)
private fun hostTest(body: suspend TestScope.() -> Unit) = runTest {
    prepareSupabaseHostPlatform()
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try {
        body()
    } finally {
        Dispatchers.resetMain()
    }
}

/**
 * A provider over in-memory storage whose reads and writes can be parked. The provider's own start-up observer of the
 * active profile is off; any later observer, such as the provider's session observer, sees the real active profile.
 */
private class Cloud(authLogging: SupabaseLoggingProcessorFactory? = null) {
    val storage = InMemoryPreferences()
    val preferences = HookedPreferences(storage)
    val profiles = FakeUserRegistry()
    private val activeProfileObservers = AtomicInteger()
    val provider = SupabaseClientProvider(
        CloudConfiguration("https://example.supabase.co", "test-key"),
        CloudSessionManager(preferences),
        object : UserRegistry by profiles {
            override fun observeActiveProfile() =
                if (activeProfileObservers.getAndIncrement() == 0) emptyFlow<UserProfile?>() else profiles.observeActiveProfile()
        },
        authLogging,
    )

    /** Stores a signed-in session for [profileId] through a manager of its own, so no hook sees it. */
    suspend fun store(profileId: String, accountId: String) {
        CloudSessionManager(storage).forProfile(profileId).saveSession(session(accountId))
    }

    /** Stands in for a cancelled switch: the stored session read throws once, after the client was published. */
    fun failFirstSessionRead() {
        preferences.beforeGet = once(PreferencesKey.CloudSession(PROFILE_A, ACCOUNT_A)) {
            throw CancellationException("Profile switch cancelled after it published its client")
        }
    }
}

private class HookedPreferences(private val storage: Preferences) : Preferences by storage {
    @Volatile
    var beforeGet: (PreferencesKey) -> Unit = {}

    @Volatile
    var beforePut: (PreferencesKey) -> Unit = {}

    override fun getStringOrNull(key: PreferencesKey): String? {
        beforeGet(key)
        return storage.getStringOrNull(key)
    }

    override fun putString(key: PreferencesKey, value: String) {
        beforePut(key)
        storage.putString(key, value)
    }
}

private fun once(key: PreferencesKey, action: () -> Unit): (PreferencesKey) -> Unit {
    val pending = AtomicBoolean(true)
    return { touched -> if (touched == key && pending.getAndSet(false)) action() }
}

/** Parks the calling thread until [open]; [entered] tells the test the thread arrived. */
private class Gate {
    val entered = CompletableDeferred<Unit>()
    private val arrived = CountDownLatch(1)
    private val release = CountDownLatch(1)

    fun hold() {
        entered.complete(Unit)
        arrived.countDown()
        check(release.await(10, TimeUnit.SECONDS)) { "The gate was never opened" }
    }

    /** Blocks the calling thread until another one is parked in [hold]. */
    fun awaitEntered() = check(arrived.await(10, TimeUnit.SECONDS)) { "No thread ever reached the gate" }

    fun open() = release.countDown()
}

/**
 * Parks supabase-kt's own start-up, which logs "Setting session status to NotAuthenticated(isSignOut=false)" after it
 * has checked that the status is still Initializing and just before it writes it (a sign-out logs isSignOut=true).
 * Only the first such line parks, and only while [armed].
 */
private class ParkStartUp(private val gate: Gate) : SupabaseLoggingProcessor {
    @Volatile
    var armed = true
    private val pending = AtomicBoolean(true)

    override fun isEnabled(level: LogLevel) = true

    override fun processLog(level: LogLevel, tag: String, throwable: Throwable?, message: String) {
        if (armed && message.startsWith("Setting session status to NotAuthenticated(isSignOut=false)") &&
            pending.getAndSet(false)
        ) {
            gate.hold()
        }
    }
}

private fun session(accountId: String) = UserSession(
    accessToken = "access-token-$accountId", refreshToken = "refresh-token-$accountId", expiresIn = 3600,
    tokenType = "bearer", user = UserInfo(aud = "authenticated", id = accountId),
)

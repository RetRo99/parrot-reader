package com.retro99.cloud.implementation

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class, SupabaseInternal::class)
class SupabaseClientCancellationTest {
    @Test
    fun `cancelled profile switch retires the outgoing session manager`() = runTest {
        prepareSupabaseHostPlatform()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val writeStarted = CompletableDeferred<Unit>()
            val releaseWrite = CountDownLatch(1)
            val storage = InMemoryPreferences()
            val sessionKey = PreferencesKey.CloudSession("profile-a", "account-a")
            val preferences = object : Preferences by storage {
                override fun putString(key: PreferencesKey, value: String) {
                    if (key == sessionKey) {
                        writeStarted.complete(Unit)
                        check(releaseWrite.await(5, TimeUnit.SECONDS))
                    }
                    storage.putString(key, value)
                }
            }
            val profiles = FakeUserRegistry()
            val registry = object : UserRegistry by profiles {
                override fun observeActiveProfile() = emptyFlow<UserProfile?>()
            }
            val sessions = CloudSessionManager(preferences)
            val provider = SupabaseClientProvider(
                CloudConfiguration("https://example.supabase.co", "test-key"), sessions, registry,
            )
            val session = UserSession(
                accessToken = "access-token", refreshToken = "refresh-token", expiresIn = 3600,
                tokenType = "bearer", user = UserInfo(aud = "authenticated", id = "account-a"),
            )
            val outgoing = provider.withProfileSession("profile-a") { provider.client.auth.sessionManager }
            val saving = launch(Dispatchers.Default) { outgoing.saveSession(session) }
            try {
                writeStarted.await()
                profiles.switchTo("profile-b")
                val switching = launch(start = CoroutineStart.UNDISPATCHED) {
                    provider.withProfileSession("profile-b") { error("Teardown must wait for the pending session save") }
                }
                assertTrue(switching.isActive)
                switching.cancel()
                releaseWrite.countDown()
                switching.join()
                saving.join()
            } finally {
                releaseWrite.countDown()
            }

            profiles.switchTo("profile-a")
            provider.withProfileSession("profile-a") { provider.replaceCurrentProfileSession("profile-a", null) }
            outgoing.saveSession(session)

            assertNull(sessions.storedCloudAccountId("profile-a"))
        } finally {
            Dispatchers.resetMain()
        }
    }
}

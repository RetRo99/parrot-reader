package com.retro99.cloudaccount.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloud.implementation.CloudOAuthUrlLauncher
import com.retro99.cloud.implementation.CloudSessionManager
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.CloudSignUpStatus
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.CloudProfileLinkResult
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-0556, 1109: where renamed books went is forgotten when Parrot Cloud's session ends. This drives the real
 * repository's signOut and deleteAccount over a local fake of the two Supabase calls they make, so removing their
 * `replaceCurrentProfileSession(.., null)` fails here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionEndClearsRedirectsTest {
    private lateinit var server: HttpServer
    private val calls = mutableListOf<String>()

    @BeforeTest
    fun setup() {
        prepareHostPlatform()
        // Auth's platform setup launches on Dispatchers.Main, which a host JVM does not have.
        Dispatchers.setMain(StandardTestDispatcher())
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                calls += exchange.requestURI.path
                exchange.respond(if (exchange.requestURI.path.endsWith("/logout")) 204 else 200)
            }
            start()
        }
        LibraryBookRedirects.clear()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        Dispatchers.resetMain()
        LibraryBookRedirects.clear()
    }

    @Test
    fun `sign out forgets where renamed books went`() = runTest {
        endSession { repository -> repository.signOut(PROFILE) }
        assertEquals(listOf("/auth/v1/logout"), calls)
    }

    @Test
    fun `account deletion forgets where renamed books went`() = runTest {
        endSession { repository -> repository.deleteAccount(PROFILE) }
        assertEquals(listOf("/functions/v1/delete-cloud-account"), calls)
    }

    private suspend fun endSession(end: suspend (SupabaseCloudAccountDataRepository) -> Unit) {
        val provider = SupabaseClientProvider(
            configuration = CloudConfiguration(
                supabaseUrl = "http://127.0.0.1:${server.address.port}",
                publishableKey = "test-key",
            ),
            cloudSessionManager = CloudSessionManager(InMemoryPreferences()),
            userRegistry = ProfileRegistry,
        )
        val repository = SupabaseCloudAccountDataRepository(provider, NoLauncher, NoLinks, NoSignUpStatus)
        provider.withProfileSession(PROFILE) {
            provider.client.auth.importSession(session(), autoRefresh = false)
            LibraryBookRedirects.openProfile(PROFILE, listOf("older-tombstone"))
            LibraryBookRedirects.record("old-book", "new-book")
            LibraryBookRedirects.recordDeleted("new-tombstone", persisted = true)
            LibraryBookRedirects.recordDeleted("hard-deleted")
            assertEquals("new-book", LibraryBookRedirects.target("old-book"))

            end(repository)
        }
        assertNull(LibraryBookRedirects.target("old-book"))
        assertFalse(LibraryBookRedirects.wasDeleted("hard-deleted"))
        assertTrue(LibraryBookRedirects.wasDeleted("older-tombstone"))
        assertTrue(LibraryBookRedirects.wasDeleted("new-tombstone"))
    }

    private fun HttpExchange.respond(status: Int) {
        val body = if (status == 204) null else "{}".toByteArray()
        sendResponseHeaders(status, if (body == null) -1 else body.size.toLong())
        body?.let { responseBody.write(it) }
        close()
    }

    private fun session() = UserSession(
        accessToken = "access-token",
        refreshToken = "refresh-token",
        expiresIn = 3600,
        tokenType = "bearer",
        user = UserInfo(aud = "authenticated", id = "account-a"),
    )

    private object NoLauncher : CloudOAuthUrlLauncher {
        override fun open(url: String) = Unit
    }

    private object NoSignUpStatus : CloudSignUpStatus {
        override suspend fun isClosed() = false
    }

    private object NoLinks : CloudProfileLinkRepository {
        override suspend fun getForLocalProfile(localProfileId: String): CloudProfileLink? = null
        override suspend fun getForCloudAccount(cloudUserId: String): CloudProfileLink? = null
        override fun observeForLocalProfile(localProfileId: String): Flow<CloudProfileLink?> = flowOf(null)
        override suspend fun link(localProfileId: String, cloudUserId: String): CloudProfileLinkResult = error("Not used")
        override suspend fun setSyncEnabled(localProfileId: String, enabled: Boolean) = Unit
        override suspend fun setAutoBackupEnabled(localProfileId: String, enabled: Boolean) = Unit
        override suspend fun setUploadAttestation(localProfileId: String, cloudUserId: String, attestation: UploadAttestationRecord) = Unit
        override suspend fun deactivate(localProfileId: String) = Unit
        override suspend fun unlink(localProfileId: String) = Unit
    }

    private object ProfileRegistry : UserRegistry {
        private val profile = UserProfile(id = PROFILE, name = "Profile A", createdAt = 0L)
        private val active = MutableStateFlow(profile)
        override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(listOf(profile))
        override suspend fun getAllProfiles(): List<UserProfile> = listOf(profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = profile.takeIf { it.id == profileId }
        override fun observeActiveProfile(): Flow<UserProfile?> = active
        override suspend fun getActiveProfile(): UserProfile = profile
        override fun getActiveProfileId(): String = PROFILE
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = true
        override fun isProfileActive(): Boolean = true
    }

    private companion object {
        const val PROFILE = "profile-a"
    }
}

/** What an app gives the Supabase SDK at startup; a host JVM has none (the same as lib/cloud/implementation's test setup). */
private fun prepareHostPlatform() {
    val initializer = Class.forName("com.russhwolf.settings.SettingsInitializer").getDeclaredConstructor().newInstance()
    initializer.javaClass.getMethod("create", Context::class.java).invoke(initializer, HostContext)
    ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
        override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
        override fun postToMainThread(runnable: Runnable) = runnable.run()
        override fun isMainThread(): Boolean = true
    })
}

private object HostContext : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this
    override fun getPackageName(): String = "com.retro99.cloudaccount.data.test"
    private val values = mutableMapOf<String, Any?>()

    private val preferences = proxy<SharedPreferences> { method, args ->
        when (method) {
            "contains" -> args[0] in values
            "getAll" -> values.toMap()
            "edit" -> editor
            "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
            else -> if (args[0] in values) values[args[0]] else args[1]
        }
    }

    private val editor: SharedPreferences.Editor = proxy { method, args ->
        when (method) {
            "commit", "apply" -> Unit
            "clear" -> values.clear()
            "remove" -> values.remove(args[0])
            else -> values[args[0] as String] = args[1]
        }
        if (method == "commit") true else editor
    }

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = preferences
}

private inline fun <reified T> proxy(crossinline handle: (String, Array<Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        handle(method.name, args ?: emptyArray())
    } as T

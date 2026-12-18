package com.retro99.reader.data.ask

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.ask.AskConfigProblem
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskSettingsStoreTest {
    private class OneProfile(private val id: String) : UserRegistry {
        private val profile = UserProfile(id, "Test", createdAt = 0)
        override fun observeAllProfiles() = flowOf(listOf(profile))
        override suspend fun getAllProfiles() = listOf(profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = profile
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String) = profile
        override fun observeActiveProfile() = flowOf(profile)
        override suspend fun getActiveProfile() = profile
        override fun getActiveProfileId() = id
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    private val key = "sk-TOPSECRET-4242"

    private val serviceName = PreferencesKey.AskService.name

    @Test
    fun `the service is kept per profile in one record and the key in it is the platform's stored form`() = runTest {
        val preferences = InMemoryPreferences()
        val store = AskSettingsStore(preferences, OneProfile("p1"))
        assertEquals(AskServiceConfig(), store.current())
        store.save(AskServiceConfig(" https://api.example.com/v1 ", " gpt-test ", " $key "))
        assertEquals(AskServiceConfig("https://api.example.com/v1", "gpt-test", key), store.current())
        assertEquals(store.current(), store.service.first())
        // One record holds the address, the model and the key, so a save is all or nothing.
        val record = preferences.getStringOrNull(PreferencesKey.UserScoped("p1", serviceName)).orEmpty()
        assertTrue("api.example.com" in record)
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("p1", "AskServiceKey")), "no second record for the key")
        // The stored form of the key is the platform's: plain in the encrypted store on Android and iPhone, sealed ("wc1:") on the web.
        if (askKeyIsSealed) {
            assertTrue("wc1:" in record, "the web must store the key sealed, not plain")
            assertFalse(key in record)
        } else {
            assertTrue(key in record)
        }
        assertFalse(key in store.current().toString())
        assertEquals(AskServiceConfig(), AskSettingsStore(preferences, OneProfile("p2")).current())
    }

    @Test
    fun `saving without a key drops the old one and clearing removes everything`() = runTest {
        val preferences = InMemoryPreferences()
        val store = AskSettingsStore(preferences, OneProfile("p1"))
        store.save(AskServiceConfig("http://localhost:11434/v1", "llama3", key))
        store.save(AskServiceConfig("http://localhost:11434/v1", "llama3", ""))
        assertEquals(AskServiceConfig("http://localhost:11434/v1", "llama3", ""), store.current())
        store.save(AskServiceConfig("https://api.example.com/v1", "m", key))
        store.clear()
        assertEquals(AskServiceConfig(), store.current())
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("p1", serviceName)))
    }

    /** Counts writes and fails on demand, like a full disk or a storage that was locked. */
    private class FlakyPreferences(private val inner: Preferences) : Preferences by inner {
        var writes = 0
        var failWrites = false
        override fun putString(key: PreferencesKey, value: String) {
            check(!failWrites) { "disk full" }
            writes++
            inner.putString(key, value)
        }
    }

    private class JsLikeError : Throwable("Could not seal the key")

    @Test
    fun `a key the browser cannot seal fails the save with an Exception the screens catch`() = runTest {
        val store = AskSettingsStore(InMemoryPreferences(), OneProfile("p1"))
        store.keyVault = AskKeyVault(seal = { throw JsLikeError() }, open = { null }) // Kotlin/Wasm: a rejected promise is a JsException, a Throwable
        assertFailsWith<Exception> { store.save(AskServiceConfig("https://api.example.com/v1", "gpt-a", key)) }
        assertNull(store.current().let { if (it.apiKey.isEmpty()) null else it })
    }

    @Test
    fun `a save is one write so the address and the key can never be out of step and a failed save changes nothing`() = runTest {
        val preferences = FlakyPreferences(InMemoryPreferences())
        val store = AskSettingsStore(preferences, OneProfile("p1"))
        val first = AskServiceConfig("https://api.example.com/v1", "gpt-a", key)
        store.save(first)
        assertEquals(1, preferences.writes, "address, model and key are one record")
        assertEquals(first, store.current())
        preferences.failWrites = true
        assertFails { store.save(AskServiceConfig("https://other.example.com/v1", "gpt-b", "sk-other")) }
        assertEquals(first, store.current(), "the old service and its key stay together")
    }

    @Test
    fun `a stored key that cannot be opened is told apart from no key and is cleared by typing it again`() = runTest {
        val store = AskSettingsStore(InMemoryPreferences(), OneProfile("p1"))
        store.save(AskServiceConfig("https://api.example.com/v1", "m", key))
        store.keyVault = AskKeyVault(seal = { "wc1:$it" }, open = { null }) // the browser lost the key that sealed it
        val lost = store.current()
        assertEquals("", lost.apiKey)
        assertTrue(lost.keyUnreadable)
        assertEquals(AskConfigProblem.KEY_UNREADABLE, lost.problem())
        assertEquals(lost, store.service.first())
        store.save(AskServiceConfig("https://api.example.com/v1", "m", "sk-typed-again"))
        store.keyVault = AskKeyVault(seal = { "wc1:$it" }, open = { it.removePrefix("wc1:") }) // the browser key is back
        assertEquals(AskServiceConfig("https://api.example.com/v1", "m", "sk-typed-again"), store.current())
        // A service saved without a key has nothing to lose.
        store.save(AskServiceConfig("http://localhost:11434/v1", "llama3", ""))
        store.keyVault = AskKeyVault(seal = { it }, open = { null })
        assertFalse(store.current().keyUnreadable)
    }

    @Test
    fun `the stored text of the service and the setup hold the key nowhere in clear text where the platform seals it`() = runTest {
        val preferences = InMemoryPreferences()
        val store = AskSettingsStore(preferences, OneProfile("p1"))
        store.keyVault = AskKeyVault(seal = { "wc1:" + it.reversed() }, open = { it.removePrefix("wc1:").reversed() })
        store.save(AskServiceConfig("https://api.example.com/v1", "m", key))
        val record = preferences.getStringOrNull(PreferencesKey.UserScoped("p1", serviceName)).orEmpty()
        assertFalse(key in record)
        assertEquals(key, store.current().apiKey)
        assertFalse(key in store.toString())
    }

    @Test
    fun `the note is remembered per host`() = runTest {
        val store = AskSettingsStore(InMemoryPreferences(), OneProfile("p1"))
        assertFalse(store.noticeAccepted("api.example.com").first())
        store.acceptNotice("api.example.com")
        assertTrue(store.noticeAccepted("API.example.com").first())
        assertFalse(store.noticeAccepted("openrouter.ai").first())
    }
}

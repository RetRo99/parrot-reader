package com.retro99.reader.data.tts

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.data.ask.askKeyIsSealed
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechServerKind
import com.retro99.reader.domain.tts.endpoint.withKind
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechEndpointStoreTest {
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
    private val recordName = PreferencesKey.SpeechEndpoint.name

    @Test
    fun `an unknown stored kind stays stored and is unusable`() = runTest {
        val preferences = InMemoryPreferences()
        val recordKey = PreferencesKey.UserScoped("p1", recordName)
        val raw = """{"baseUrl":"https://tts.example.com/v1","model":"future","voice":"v","kind":"FUTURE"}"""
        preferences.putString(recordKey, raw)
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        assertFalse(store.current().isUsable)
        assertFalse(store.config.first().isUsable)
        assertEquals(raw, preferences.getStringOrNull(recordKey))
        val definition = store.definition()!!
        assertTrue("FUTURE" in Json.encodeToString(SpeechEndpointStore.Definition.serializer(), definition))
    }

    @Test
    fun `saving over a newer app's server kind is refused and keeps its definition`() = runTest {
        val preferences = InMemoryPreferences()
        val recordKey = PreferencesKey.UserScoped("p1", recordName)
        val raw = """{"baseUrl":"https://tts.example.com/v1","model":"future","voice":"v","kind":"FUTURE"}"""
        preferences.putString(recordKey, raw)
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        assertFailsWith<IllegalStateException> { store.save(SpeechEndpointConfig("https://typed.example.org/v1", "typed", "v", key), keyTyped = true) }
        assertEquals(raw, preferences.getStringOrNull(recordKey))
    }

    @Test
    fun `an empty stored kind uses the legacy OpenAI format`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.applyDefinition(SpeechEndpointStore.Definition("https://tts.example.com/v1", "original", "nova", kind = ""))

        assertEquals(SpeechEndpointConfig("https://tts.example.com/v1", "original", "nova"), store.current())
        assertEquals("", store.definition()?.kind)
    }

    @Test
    fun `the reader can save an explicit format over an empty kind`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.applyDefinition(SpeechEndpointStore.Definition("https://tts.example.com/v1", "original", "nova", kind = " "))
        val edited = SpeechEndpointConfig("https://tts.example.com/v1", "updated", "nova", kind = SpeechServerKind.OPENAI)

        store.save(edited)

        assertEquals(edited, store.current())
        assertEquals("OPENAI", store.definition()?.kind)
    }

    @Test
    fun `a stored server of a newer app's kind reads back as empty and flagged`() = runTest {
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.UserScoped("p1", recordName), """{"baseUrl":"https://tts.example.com/v1","model":"future","voice":"v","kind":"FUTURE"}""")
        val current = SpeechEndpointStore(preferences, OneProfile("p1")).current()
        assertTrue(current.fromNewerApp)
        assertEquals("", current.baseUrl)
        assertFalse(SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1")).current().fromNewerApp)
    }

    @Test
    fun `the server is kept per profile in one record and the key in it is the platform's stored form`() = runTest {
        val preferences = InMemoryPreferences()
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        assertEquals(SpeechEndpointConfig(), store.current())
        store.save(SpeechEndpointConfig(" https://tts.example.com/v1 ", " kokoro ", " af_bella ", " $key "))
        assertEquals(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), store.current())
        assertEquals(store.current(), store.config.first())
        val record = preferences.getStringOrNull(PreferencesKey.UserScoped("p1", recordName)).orEmpty()
        assertTrue("tts.example.com" in record)
        if (askKeyIsSealed) assertTrue("wc1:" in record && key !in record) else assertTrue(key in record)
        assertFalse(key in store.current().toString())
        assertEquals(SpeechEndpointConfig(), SpeechEndpointStore(preferences, OneProfile("p2")).current())
    }

    @Test
    fun `saving without a key drops the old one and clearing removes everything`() = runTest {
        val preferences = InMemoryPreferences()
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", ""))
        assertEquals("", store.current().apiKey)
        assertFalse(key in preferences.getStringOrNull(PreferencesKey.UserScoped("p1", recordName)).orEmpty())
        store.clear()
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("p1", recordName)))
        assertEquals(SpeechEndpointConfig(), store.current())
    }

    @Test
    fun `the notice is per origin and per device`() = runTest {
        val preferences = InMemoryPreferences()
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        val origin = "https://tts.example.com:443"
        assertFalse(store.isNoticeAccepted(origin))
        store.acceptNotice(origin)
        assertTrue(store.isNoticeAccepted("https://TTS.example.com:443"))
        assertTrue(store.noticeAccepted(origin).first())
        assertFalse(store.isNoticeAccepted("https://other.example.com:443"))
        assertFalse(store.isNoticeAccepted("https://tts.example.com:8443"), "another port asks again")
        assertFalse(store.isNoticeAccepted("http://tts.example.com:80"), "another scheme asks again")
        // Another profile on this phone has accepted it too: the note belongs to the device.
        assertTrue(SpeechEndpointStore(preferences, OneProfile("p2")).isNoticeAccepted(origin))
    }

    @Test
    fun `a key that was not typed is never carried to another origin`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), keyTyped = true)
        for (moved in listOf("https://tts.example.com:8443/v1", "http://tts.example.com/v1", "https://other.example.com/v1")) {
            store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), keyTyped = true)
            store.save(SpeechEndpointConfig(moved, "kokoro", "af_bella", key), keyTyped = false)
            assertEquals(moved, store.current().baseUrl)
            assertEquals("", store.current().apiKey, "the old key does not follow the server to $moved")
        }
    }

    @Test
    fun `a key the reader typed goes with the new origin and the same origin keeps its key`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), keyTyped = true)
        store.save(SpeechEndpointConfig("https://tts.example.com:443/v2", "tts-1", "nova", key), keyTyped = false)
        assertEquals(key, store.current().apiKey, "same origin, another path")
        store.save(SpeechEndpointConfig("https://other.example.com/v1", "tts-1", "nova", key), keyTyped = true)
        assertEquals(key, store.current().apiKey, "the reader typed this key for the new address")
        store.save(SpeechEndpointConfig("https://third.example.com/v1", "tts-1", "nova", "sk-ANOTHER"), keyTyped = false)
        assertEquals("sk-ANOTHER", store.current().apiKey, "a different key is not the stored one")
    }

    @Test
    fun `the definition holds the address the model and the voice and never the key`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        assertNull(store.definition())
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key))
        val definition = store.definition()!!
        assertEquals(SpeechEndpointStore.Definition("https://tts.example.com/v1", "kokoro", "af_bella"), definition)
        assertFalse(key in Json.encodeToString(SpeechEndpointStore.Definition.serializer(), definition))
    }

    @Test
    fun `a pulled definition keeps the key only for the same address and never sends it to a new one`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key))
        store.applyDefinition(SpeechEndpointStore.Definition("https://tts.example.com/v1/", "tts-1", "nova"))
        assertEquals(SpeechEndpointConfig("https://tts.example.com/v1/", "tts-1", "nova", key), store.current())
        store.applyDefinition(SpeechEndpointStore.Definition("https://other.example.com/v1", "tts-1", "nova"))
        assertEquals(SpeechEndpointConfig("https://other.example.com/v1", "tts-1", "nova", ""), store.current())
        store.applyDefinition(null)
        assertEquals(SpeechEndpointConfig(), store.current())
    }

    @Test
    fun `a new phone gets the definition and no key`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.applyDefinition(SpeechEndpointStore.Definition("https://tts.example.com/v1", "kokoro", "af_bella"))
        val config = store.current()
        assertEquals("", config.apiKey)
        assertTrue(config.isUsable)
        assertFalse(store.isNoticeAccepted("https://tts.example.com:443"), "the notice is asked again on this phone before anything is sent")
    }

    @Test
    fun `removing the server or moving it to another origin makes its notice ask again`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        val a = "https://tts.example.com:443"
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key)); store.acceptNotice(a)
        store.clear()
        assertFalse(store.isNoticeAccepted(a), "clear")
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key)); store.acceptNotice(a)
        store.applyDefinition(SpeechEndpointStore.Definition("https://tts.example.com/v2", "kokoro", "af_bella"))
        assertTrue(store.isNoticeAccepted(a), "same origin keeps it")
        store.applyDefinition(SpeechEndpointStore.Definition("https://other.example.com/v1", "kokoro", "af_bella"))
        assertFalse(store.isNoticeAccepted(a), "moved")
        val b = "https://other.example.com:443"
        store.acceptNotice(b); store.applyDefinition(null)
        assertFalse(store.isNoticeAccepted(b), "removed by sync")
    }

    @Test
    fun `the request type is kept with the server and an older record reads as OpenAI-compatible`() = runTest {
        val preferences = InMemoryPreferences()
        val store = SpeechEndpointStore(preferences, OneProfile("p1"))
        val mimo = SpeechEndpointConfig("https://api.xiaomimimo.com/v1", "mimo-v2.5-tts", "Mia", key, kind = SpeechServerKind.MIMO)
        store.save(mimo, keyTyped = true)
        assertEquals(mimo, store.current())
        assertEquals("MIMO", store.definition()!!.kind)
        preferences.putString(PreferencesKey.UserScoped("p1", recordName), """{"baseUrl":"https://tts.example.com/v1","model":"kokoro","voice":"af_bella"}""")
        assertEquals(SpeechServerKind.OPENAI, store.current().kind)
    }

    @Test
    fun `a key is never carried to MiMo from another server by switching the type`() = runTest {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile("p1"))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), keyTyped = true)
        val switched = store.current().withKind(SpeechServerKind.MIMO)
        store.save(switched, keyTyped = false)
        assertEquals("", store.current().apiKey)
        // A row from Parrot Cloud that turns the server into MiMo elsewhere carries no key either.
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key), keyTyped = true)
        store.applyDefinition(SpeechEndpointStore.Definition("https://api.xiaomimimo.com/v1", "mimo-v2.5-tts", "Mia", SpeechServerKind.MIMO.name))
        assertEquals("", store.current().apiKey)
        assertEquals(SpeechServerKind.MIMO, store.current().kind)
    }
}

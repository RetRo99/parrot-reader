package com.retro99.reader.data.tts

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.SyncedDefinitions
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertIs

class SpeechEndpointDefinitionsTest {
    private class OneProfile : UserRegistry {
        private val profile = UserProfile("p1", "Test", createdAt = 0)
        override fun observeAllProfiles() = flowOf(listOf(profile))
        override suspend fun getAllProfiles() = listOf(profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = profile
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String) = profile
        override fun observeActiveProfile() = flowOf(profile)
        override suspend fun getActiveProfile() = profile
        override fun getActiveProfileId() = "p1"
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    private val key = "sk-TOPSECRET-4242"
    private fun definitions(): Pair<SpeechEndpointStore, SpeechEndpointDefinitions> {
        val store = SpeechEndpointStore(InMemoryPreferences(), OneProfile())
        return store to SpeechEndpointDefinitions(store)
    }

    @Test
    fun `unknown synced kinds survive alongside known definitions`() = runTest {
        val (store, definitions) = definitions()
        val future = """{"baseUrl":"https://tts.example.com/v1","model":"future","voice":"v","kind":"FUTURE"}"""
        val known = future.replace("FUTURE", "OPENAI")
        val list = kotlinx.serialization.json.Json.decodeFromString<List<SpeechEndpointStore.Definition>>("[$future,$known]")
        assertEquals(2, list.size)
        assertTrue(definitions.accepts("tts:endpoint", future))
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "known", "v", key), keyTyped = true)
        definitions.apply("tts:endpoint", future)
        assertFalse(store.current().isUsable)
        assertTrue(definitions.holds("tts:endpoint"))
        val roundTrip = definitions.current().getValue("tts:endpoint")
        assertTrue("FUTURE" in roundTrip)
        definitions.apply("tts:endpoint", known)
        assertTrue(store.current().isUsable)
        assertEquals(key, store.current().apiKey)
    }

    @Test
    fun `speech endpoint definitions implements the cloud sync contract`() {
        assertIs<SyncedDefinitions>(definitions().second)
    }

    @Test
    fun `one row named tts endpoint holds the address the model and the voice and no key`() = runTest {
        val (store, definitions) = definitions()
        assertTrue(definitions.owns("tts:endpoint"))
        assertFalse(definitions.owns("ask:service"))
        assertEquals(emptyMap(), definitions.current())
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "kokoro", "af_bella", key))
        val row = definitions.current().getValue("tts:endpoint")
        assertFalse(key in row)
        assertTrue("tts.example.com" in row && "af_bella" in row)
    }

    @Test
    fun `a row from another phone is applied and removing it removes the server here`() = runTest {
        val (store, definitions) = definitions()
        definitions.apply("tts:endpoint", """{"baseUrl":"https://tts.example.com/v1","model":"kokoro","voice":"af_bella"}""")
        assertEquals("af_bella", store.current().voice)
        assertTrue(definitions.holds("tts:endpoint"))
        definitions.apply("tts:endpoint", null)
        assertFalse(definitions.holds("tts:endpoint"))
        assertEquals(SpeechEndpointConfig(), store.current())
    }

    @Test
    fun `a row that could carry a secret or is not a usable server is refused`() {
        val (_, definitions) = definitions()
        fun row(url: String, model: String = "kokoro", voice: String = "af_bella") = """{"baseUrl":"$url","model":"$model","voice":"$voice"}"""
        assertTrue(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1")))
        assertTrue(definitions.accepts("tts:endpoint", row("http://192.168.1.20:8880/v1")))
        assertFalse(definitions.accepts("tts:other", row("https://tts.example.com/v1")))
        assertFalse(definitions.accepts("tts:endpoint", "not json"))
        assertFalse(definitions.accepts("tts:endpoint", row("ftp://tts.example.com/v1")))
        assertFalse(definitions.accepts("tts:endpoint", row("https://user:pw@tts.example.com/v1")))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1?key=sk-1")))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1#sk-1")))
        assertFalse(definitions.accepts("tts:endpoint", row("http://203.0.113.9/v1")))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1", model = "")))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1", voice = "x".repeat(300))))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/" + "a".repeat(2100))))
        assertFalse(definitions.accepts("tts:endpoint", row("https://tts.example.com/v1", model = "a\\u0000b")))
    }

    @Test
    fun `an endpoint saved after the sync read this phone is not replaced by the pulled row`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "old", "v", key), keyTyped = true)
        val read = definitions.current()["tts:endpoint"]
        store.save(SpeechEndpointConfig("https://typed.example.org/v1", "typed", "v", "sk-TYPED"), keyTyped = true)

        val taken = definitions.applyIfHeld("tts:endpoint", """{"baseUrl":"https://other.example.net/v1","model":"theirs","voice":"v"}""", read)

        assertEquals("taken false, https://typed.example.org/v1 typed sk-TYPED", "taken $taken, ${store.current().baseUrl} ${store.current().model} ${store.current().apiKey}")
    }

    @Test
    fun `a pulled row is taken when this phone still holds what the sync read`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig("https://tts.example.com/v1", "old", "v", key), keyTyped = true)
        val read = definitions.current()["tts:endpoint"]

        assertTrue(definitions.applyIfHeld("tts:endpoint", """{"baseUrl":"https://tts.example.com/v1","model":"theirs","voice":"v"}""", read))
        assertEquals("theirs", store.current().model)
        assertEquals(key, store.current().apiKey)
        assertTrue(definitions.applyIfHeld("tts:endpoint", null, definitions.current()["tts:endpoint"]))
        assertFalse(definitions.holds("tts:endpoint"))
    }
}

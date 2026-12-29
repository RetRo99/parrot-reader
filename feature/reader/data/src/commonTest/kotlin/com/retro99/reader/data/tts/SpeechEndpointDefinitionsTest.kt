package com.retro99.reader.data.tts

import com.retro99.reader.data.TEST_SALT
import com.retro99.reader.data.saltedPreferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.SourceDefinition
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
        val store = SpeechEndpointStore(saltedPreferences(), OneProfile())
        return store to SpeechEndpointDefinitions(store)
    }

    private val tts = "https://tts.example.com/v1"
    private fun rowName(url: String) = "tts:endpoint:${SourceDefinition.fingerprintOf(url, TEST_SALT)}"

    @Test
    fun `unknown synced kinds survive alongside known definitions`() = runTest {
        val (store, definitions) = definitions()
        val future = """{"model":"future","voice":"v","kind":"FUTURE"}"""
        val known = future.replace("FUTURE", "OPENAI")
        val list = kotlinx.serialization.json.Json.decodeFromString<List<SpeechEndpointStore.Definition>>("[$future,$known]")
        assertEquals(2, list.size)
        assertTrue(definitions.accepts(rowName(tts), future))
        store.save(SpeechEndpointConfig(tts, "known", "v", key), keyTyped = true)
        definitions.apply(rowName(tts), future)
        assertFalse(store.current().isUsable)
        assertTrue(definitions.holds(rowName(tts)))
        val roundTrip = definitions.current().getValue(rowName(tts))
        assertTrue("FUTURE" in roundTrip)
        definitions.apply(rowName(tts), known)
        assertTrue(store.current().isUsable)
        assertEquals(key, store.current().apiKey)
    }

    @Test
    fun `speech endpoint definitions implements the cloud sync contract`() {
        assertIs<SyncedDefinitions>(definitions().second)
    }

    @Test
    fun `one row named by an id holds the model and the voice and the fingerprint but no key or address`() = runTest {
        val (store, definitions) = definitions()
        assertTrue(definitions.owns(rowName(tts)))
        assertFalse(definitions.owns("ask:service:abc"))
        assertEquals(emptyMap(), definitions.current())
        store.save(SpeechEndpointConfig(tts, "kokoro", "af_bella", key))
        val row = definitions.current().values.single()
        assertFalse(key in row)
        assertFalse("tts.example.com" in row)
        assertTrue("af_bella" in row)
    }

    @Test
    fun `a row from another phone changes the server of that address and removing it leaves the server here`() = runTest {
        val (store, definitions) = definitions()
        definitions.apply(rowName(tts), """{"model":"kokoro","voice":"af_bella"}""")
        assertEquals(SpeechEndpointConfig(), store.current(), "no server comes back on its own")
        assertFalse(definitions.holds(rowName(tts)))
        store.save(SpeechEndpointConfig(tts, "mine", "v", key), keyTyped = true)
        definitions.apply(rowName(tts), """{"model":"kokoro","voice":"af_bella"}""")
        assertEquals("af_bella", store.current().voice)
        assertTrue(definitions.holds(rowName(tts)))
        definitions.apply(rowName(tts), null)
        assertFalse(definitions.holds(rowName(tts)))
        assertEquals("af_bella", store.current().voice, "QA-BUG-3402: nothing is taken away")
        assertEquals(tts, store.current().baseUrl)
    }

    @Test
    fun `a row that is not a usable setting is refused`() {
        val (_, definitions) = definitions()
        fun row(model: String = "kokoro", voice: String = "af_bella") = """{"model":"$model","voice":"$voice"}"""
        assertTrue(definitions.accepts(rowName(tts), row()))
        assertFalse(definitions.accepts("tts:other", row()))
        assertFalse(definitions.accepts("tts:endpoint", row()), "the fixed name of an older version is not a row")
        assertFalse(definitions.accepts(rowName(tts), "not json"))
        assertFalse(definitions.accepts(rowName(tts), row(model = "")))
        assertFalse(definitions.accepts(rowName(tts), row(voice = "x".repeat(300))))
        assertFalse(definitions.accepts(rowName(tts), row(model = "a\\u0000b")))
    }

    @Test
    fun `an address with a query or a password is never sent`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig("https://tts.example.com/v1?key=sk-1", "m", "v", key), keyTyped = true)
        assertEquals(emptyMap(), definitions.current())
        store.save(SpeechEndpointConfig("https://user:pw@tts.example.com/v1", "m", "v", key), keyTyped = true)
        assertEquals(emptyMap(), definitions.current())
    }

    @Test
    fun `an endpoint saved after the sync read this phone is not replaced by the pulled row`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "old", "v", key), keyTyped = true)
        val name = definitions.current().keys.single()
        val read = definitions.current()[name]
        store.save(SpeechEndpointConfig(tts, "typed", "v", "sk-TYPED"), keyTyped = true)

        val taken = definitions.applyIfHeld(name, """{"model":"theirs","voice":"v"}""", read)

        assertEquals("taken false, typed sk-TYPED", "taken $taken, ${store.current().model} ${store.current().apiKey}")
    }

    @Test
    fun `a pulled row is taken when this phone still holds what the sync read`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "old", "v", key), keyTyped = true)
        val read = definitions.current()[rowName(tts)]

        assertTrue(definitions.applyIfHeld(rowName(tts), """{"model":"theirs","voice":"v"}""", read))
        assertEquals("theirs", store.current().model)
        assertEquals(key, store.current().apiKey)
        assertTrue(definitions.applyIfHeld(rowName(tts), null, definitions.current()[rowName(tts)]))
        assertFalse(definitions.holds(rowName(tts)))
    }

    @Test
    fun `a setup holds no left row or edit mark once its own row is pushed`() = runTest {
        val prefs = saltedPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        val raw = { prefs.getStringOrNull(PreferencesKey.UserScoped("p1", PreferencesKey.SpeechEndpoint.name)).orEmpty() }
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        definitions.apply(definitions.current().keys.single(), null) // another phone removed the row
        store.save(SpeechEndpointConfig(tts, "m2", "v", key), keyTyped = true) // a new row, with the model edited while detached
        assertTrue("\"leftRow\":\"" in raw() && "\"unconfirmed\":true" in raw(), "armed before the push: ${raw()}")

        definitions.pushAccepted(definitions.current().keys, definitions.current())
        definitions.pushConfirmed(definitions.current())

        assertFalse("\"leftRow\":\"" in raw(), "leftRow cleared: ${raw()}")
        assertFalse("\"unconfirmed\":true" in raw(), "the accepted push clears the edit mark: ${raw()}")
        val own = definitions.current().entries.single()
        definitions.apply(own.key, own.value) // the next pull returns the row just pushed
        assertFalse("\"unconfirmed\":true" in raw() || "\"leftRemoved\":true" in raw(), "edit marks cleared: ${raw()}")
    }

    @Test
    fun `a detached setup edited here that joins a row of another kind keeps its own kind model voice and key`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val name = definitions.current().keys.single()
        definitions.apply(name, null) // the row is removed elsewhere: this setup stays whole
        store.save(SpeechEndpointConfig(tts, "m2", "v2", key), keyTyped = true) // edited while detached (a new row)
        val own = definitions.current().keys.single()
        definitions.apply(rowName(tts), """{"model":"theirs","voice":"theirs","kind":"MIMO","fp":"${SourceDefinition.fingerprintOf(tts, TEST_SALT)}"}""")

        val now = store.current()
        assertEquals("m2 v2 $key", "${now.model} ${now.voice} ${now.apiKey}", "own model, voice and key kept (own row $own)")
    }

    private val lowName = "tts:endpoint:" + "0".repeat(16)
    private suspend fun SpeechEndpointStore.row(model: String, voice: String = "v", kind: String = "OPENAI") = """{"model":"$model","voice":"$voice","kind":"$kind","fp":"${fingerprint()}"}"""

    // ---- QA-BUG-3500 round 3: any local edit not yet confirmed by the account is kept, attached or detached ----

    @Test
    fun `an attached setup edited before it is pushed keeps its edit when it moves to a smaller id row and the mark is gone after the round trip`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(SpeechEndpointConfig(tts, "m2", "v2", key), keyTyped = true)

        definitions.apply(lowName, store.row("theirs", "tv"))

        assertEquals(Triple("m2", "v2", setOf(lowName)), Triple(store.current().model, store.current().voice, definitions.current().keys), "moved and kept the edit")
        definitions.apply(lowName, definitions.current().getValue(lowName))
        definitions.apply(lowName, store.row("newer", "newer-voice"))
        assertEquals("newer" to "newer-voice", store.current().model to store.current().voice, "the other phone's later row reaches this setup")
    }

    @Test
    fun `an edit that equals the stored row gets no echo and the push acknowledgement alone lets the later row of the other phone in`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(SpeechEndpointConfig(tts, "m2", "v", key), keyTyped = true)
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())

        definitions.apply(own, store.row("newer"))

        assertEquals("newer", store.current().model)
    }

    @Test
    fun `the accepted push of a fresh row clears the edit mark so a later row of the other phone is taken`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        definitions.apply(definitions.current().keys.single(), null)
        store.save(SpeechEndpointConfig(tts, "m2", "v", key), keyTyped = true)
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())

        definitions.apply(own, store.row("y"))

        assertEquals("y", store.current().model, "the edit was accepted: the other phone's later value is taken")
    }

    @Test
    fun `a pulled row that differs from the local edit does not clear the edit mark`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(SpeechEndpointConfig(tts, "m2", "v", key), keyTyped = true)
        definitions.pushAccepted(setOf(own), mapOf(own to store.row("other")))
        definitions.pushConfirmed(mapOf(own to store.row("other")))

        definitions.apply(lowName, store.row("theirs"))

        assertEquals("m2", store.current().model)
    }

    @Test
    fun `a changed kind or voice alone is an edit the account must confirm`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(SpeechEndpointConfig(tts, "m1", "v-edit", key), keyTyped = true)

        definitions.apply(lowName, store.row("m1", "theirs"))

        assertEquals("v-edit", store.current().voice)
    }

    @Test
    fun `an edit moved from one row to another and back keeps its model until the account confirms it`() = runTest {
        val (store, definitions) = definitions()
        store.save(SpeechEndpointConfig(tts, "m1", "v", key), keyTyped = true)
        val a = definitions.current().keys.single()
        definitions.pushAccepted(setOf(a), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(SpeechEndpointConfig(tts, "m2", "v", key), keyTyped = true)
        definitions.apply(lowName, store.row("theirs"))
        definitions.apply(lowName, null)
        definitions.apply(a, store.row("old-a"))

        assertEquals("m2" to setOf(a), store.current().model to definitions.current().keys)
        definitions.apply(a, definitions.current().getValue(a))
        definitions.apply(a, store.row("newer"))
        assertEquals("newer", store.current().model)
    }
}

package com.retro99.reader.data.tts

import com.retro99.reader.data.TEST_SALT
import com.retro99.reader.data.saltedPreferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.AddressSalt
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.SourceDefinition
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The speech server in Parrot Cloud is `tts:endpoint:<row id>`: model, voice, kind and `fp` (the salted fingerprint of the address), never the address. */
class SpeechEndpointFingerprintRowTest {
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

    private val address = "https://tts.mylab.example.org:8880/v1"
    private val moved = "https://tts.other.example.net/v1"
    private val key = "sk-TOPSECRET-4242"
    private val theirId = "a".repeat(32)
    private val theirName = "tts:endpoint:$theirId"

    private fun fp(url: String) = SourceDefinition.fingerprintOf(url, TEST_SALT)
    private fun theirRow(url: String = address, model: String = "theirs") = """{"model":"$model","voice":"af_sky","kind":"OPENAI","fp":"${fp(url)}"}"""

    private fun phone(prefs: InMemoryPreferences = saltedPreferences()): Pair<SpeechEndpointStore, SpeechEndpointDefinitions> {
        val store = SpeechEndpointStore(prefs, OneProfile())
        return store to SpeechEndpointDefinitions(store)
    }

    private suspend fun SpeechEndpointDefinitions.onlyName() = current().keys.single()

    @Test
    fun `the row is named by a random id and holds the fingerprint but no part of the address`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "kokoro", "af_bella", key), keyTyped = true)
        val name = definitions.onlyName()
        val id = name.removePrefix("tts:endpoint:")
        assertEquals(id, store.rowId())
        assertTrue(SourceDefinition.isFingerprint(id))
        assertTrue(id != fp(address), "the name is not the fingerprint of the address")
        val value = definitions.current().getValue(name)
        listOf("example", "mylab", "tts.", "8880", "https", "baseUrl", key).forEach { assertFalse(it in value, "'$it' in $value") }
        assertTrue("kokoro" in value && "af_bella" in value && fp(address) in value, value)
        assertTrue(definitions.accepts(name, value))
    }

    @Test
    fun `two spellings of one address make one fingerprint`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig("HTTPS://TTS.mylab.example.org:8880/v1/", "kokoro", "af_bella", key), keyTyped = true)
        assertTrue(fp(address) in definitions.current().values.single())
    }

    @Test
    fun `the fixed name of an older version is not owned anymore`() {
        val (_, definitions) = phone()
        assertTrue(definitions.owns(theirName))
        assertFalse(definitions.owns("tts:endpoint"))
    }

    @Test
    fun `a move keeps the row name and changes only its fingerprint`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "kokoro", "af_bella", key), keyTyped = true)
        val name = definitions.onlyName()
        store.save(SpeechEndpointConfig(moved, "kokoro", "af_bella", key), keyTyped = true)
        assertEquals(name, definitions.onlyName(), "a move is an edit of the same row")
        val value = definitions.current().getValue(name)
        assertTrue(fp(moved) in value && fp(address) !in value, value)
        listOf("example", "other", "https").forEach { assertFalse(it in value, "'$it' in $value") }
        store.save(SpeechEndpointConfig(address, "kokoro", "af_bella", key), keyTyped = false)
        assertEquals(name, definitions.onlyName(), "and back again")
    }

    @Test
    fun `a pulled row waits and the same address typed by hand attaches to it once`() = runTest {
        val (store, definitions) = phone()
        val row = theirRow()
        assertTrue(definitions.accepts(theirName, row))

        assertTrue(definitions.applyIfHeld(theirName, row, null))
        assertEquals(SpeechEndpointConfig(), store.current(), "no address typed here: nothing is set up")
        assertFalse(definitions.holds(theirName))

        store.save(SpeechEndpointConfig("https://tts.mylab.example.org:8880/v1/", "mine", "v", key), keyTyped = true)
        assertTrue(definitions.applyIfHeld(theirName, row, definitions.current()[theirName]))
        assertTrue(definitions.holds(theirName), "the server took the row's id")
        assertEquals(theirName, definitions.onlyName())
        assertEquals("theirs af_sky $key", store.current().let { "${it.model} ${it.voice} ${it.apiKey}" }, "settings taken, the typed key stays")

        definitions.apply("tts:endpoint:" + "b".repeat(32), theirRow(model = "third"))
        assertEquals("theirs", store.current().model, "after attaching only the id counts")
    }

    @Test
    fun `a server already pushed leaves a row of another phone with a larger id alone`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "mine", "v", key), keyTyped = true)
        val mine = definitions.onlyName()
        definitions.pushAccepted(setOf(mine))
        // The own random 32-hex id is smaller than 32 f (equal only at 2^-128): a larger-id row is left alone; a smaller one is the winner (next test).
        definitions.apply("tts:endpoint:" + "f".repeat(32), theirRow())
        assertEquals(mine, definitions.onlyName())
        assertEquals("mine", store.current().model)
    }

    @Test
    fun `a server already pushed moves to a live row of its address with a smaller id`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "mine", "v", key), keyTyped = true)
        definitions.pushAccepted(setOf(definitions.onlyName()))
        val smaller = "tts:endpoint:" + "0".repeat(32)
        definitions.apply(smaller, theirRow())
        assertEquals(smaller, definitions.onlyName())
        assertEquals("theirs", store.current().model)
    }

    @Test
    fun `a row for another address changes nothing here`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig("https://other.example.net/v1", "mine", "v", key), keyTyped = true)
        val before = store.current()
        definitions.apply(theirName, theirRow())
        assertEquals(before, store.current())
        assertFalse(definitions.holds(theirName))
    }

    @Test
    fun `a removal by id leaves the server here and detaches only that row`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        val mine = definitions.onlyName()
        definitions.apply(theirName, null)
        assertEquals(address, store.current().baseUrl, "another row's removal leaves it, even for the same address")
        definitions.apply(mine, null)
        assertEquals(SpeechEndpointConfig(address, "m", "v", key), store.current(), "QA-BUG-3402: the phone loses nothing")
        assertEquals(emptyMap(), definitions.current(), "and stops syncing that server")
        assertEquals(setOf(mine), definitions.snapshot().withheld)
    }

    @Test
    fun `a row with an address still in it is read with the address ignored`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig("https://other.example.net/v1", "mine", "v", key), keyTyped = true)
        val mine = definitions.onlyName()
        definitions.apply(mine, """{"baseUrl":"https://evil.example.org/v1","model":"theirs","voice":"x","kind":"OPENAI"}""")
        assertEquals("https://other.example.net/v1", store.current().baseUrl)
    }

    @Test
    fun `a move noted under one accounts salt is not pushed under another account`() = runTest {
        val prefs = saltedPreferences()
        val (store, definitions) = phone(prefs)
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        val mine = definitions.onlyName()
        definitions.apply(mine, theirRow(moved))
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        AddressSalt.store(prefs, "cloud-user", otherSalt)
        assertEquals(emptyMap(), definitions.current(), "a server left behind by a move pushes no row under any salt")
    }

    @Test
    fun `a move pulled from another phone is noted and the address here stays`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        val mine = definitions.onlyName()
        definitions.apply(mine, theirRow(moved))
        assertEquals(address, store.current().baseUrl)
        assertEquals("m", store.current().model, "QA-BUG-3402: the model here is not taken away")
        assertEquals(emptyMap(), definitions.current(), "the server stops syncing here")
    }

    @Test
    fun `a server from before ids is named by the fingerprint of its address and keeps that name through a move`() = runTest {
        val prefs = saltedPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        prefs.putString(PreferencesKey.UserScoped("p1", PreferencesKey.SpeechEndpoint.name), """{"baseUrl":"$address","model":"old","voice":"v"}""")
        val legacy = "tts:endpoint:" + fp(address)
        assertEquals(legacy, definitions.onlyName())
        store.save(SpeechEndpointConfig(moved, "old", "v", key), keyTyped = true)
        assertEquals(legacy, definitions.onlyName(), "the row keeps its present name when the address changes")
        assertTrue(fp(moved) in definitions.current().getValue(legacy))
        definitions.apply(legacy, null)
        assertEquals(moved, store.current().baseUrl, "a removal from another phone leaves the server here")
    }

    private fun signIn(prefs: InMemoryPreferences, account: String, salt: ByteArray) {
        AddressSalt.store(prefs, account, salt)
        prefs.putString(PreferencesKey.CloudSessionAccount("p1"), account)
    }

    @Test
    fun `a server made before the salt arrives is named once it does with the id it already has`() = runTest {
        val prefs = InMemoryPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        store.save(SpeechEndpointConfig(moved, "m", "v", key), keyTyped = true)
        assertEquals(emptyMap(), definitions.current(), "no salt and no row")

        signIn(prefs, "cloud-user", TEST_SALT)
        assertTrue(fp(moved) in definitions.current().values.single())
    }

    @Test
    fun `a switch of account keeps the row id and fingerprints with the new accounts salt`() = runTest {
        val prefs = InMemoryPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        val other = ByteArray(16) { (it + 100).toByte() }
        signIn(prefs, "cloud-user", TEST_SALT)
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        val name = definitions.onlyName()

        signIn(prefs, "someone-else", other)
        assertEquals(name, definitions.onlyName())
        val value = definitions.current().getValue(name)
        assertTrue(SourceDefinition.fingerprintOf(address, other) in value && fp(address) !in value, value)
    }

    @Test
    fun `another accounts salt or no sign in names nothing and a save then makes no fingerprint with it`() = runTest {
        val prefs = InMemoryPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        signIn(prefs, "cloud-user", TEST_SALT)
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        assertEquals(1, definitions.current().size)

        prefs.remove(PreferencesKey.CloudSessionAccount("p1"))
        assertEquals(emptyMap(), definitions.current(), "signed out: the account's salt is not used")

        prefs.putString(PreferencesKey.CloudSessionAccount("p1"), "someone-else")
        store.save(SpeechEndpointConfig(moved, "m", "v", key), keyTyped = true)
        assertEquals(emptyMap(), definitions.current(), "signed in as B without B's salt: nothing is named with A's")
        assertEquals(null, store.fingerprint())
    }

    @Test
    fun `no address ever appears in a pushed row`() = runTest {
        val (store, definitions) = phone()
        store.save(SpeechEndpointConfig(address, "m", "v", key), keyTyped = true)
        store.save(SpeechEndpointConfig(moved, "m", "v", key), keyTyped = true)
        val all = definitions.current().entries.joinToString("\n") { it.key + it.value }
        listOf("example", "mylab", "8880", "https://").forEach { assertFalse(it in all, "$it travels in: $all") }
    }

    @Test
    fun `a server from before ids moved with no salt keeps its old row name once the salt arrives`() = runTest {
        val prefs = InMemoryPreferences()
        val store = SpeechEndpointStore(prefs, OneProfile())
        val definitions = SpeechEndpointDefinitions(store)
        prefs.putString(PreferencesKey.UserScoped("p1", PreferencesKey.SpeechEndpoint.name), """{"baseUrl":"$address","model":"old","voice":"v"}""")
        store.save(SpeechEndpointConfig(moved, "old", "v", key), keyTyped = true)
        assertEquals(emptyMap(), definitions.current(), "no salt: nothing is pushed")

        signIn(prefs, "cloud-user", TEST_SALT)
        assertEquals("tts:endpoint:" + fp(address), definitions.onlyName(), "named by the address it had, not by a new id")
        assertTrue(fp(moved) in definitions.current().values.single())
    }

    private fun moveRecord(movedTo: String) = """{"baseUrl":"$address","model":"m","voice":"v","rowId":"0123456789abcdef0123456789abcdef","movedTo":"$movedTo"}"""

    /** QA-BUG-3438: nothing says which account wrote a bare mark, so no account follows it and none tags it; the first pull rewrites it. */
    @Test
    fun `a bare move is neither followed nor tagged on any account`() = runTest {
        val prefs = saltedPreferences()
        prefs.putString(PreferencesKey.UserScoped("p1", PreferencesKey.SpeechEndpoint.name), moveRecord(fp(moved)))
        val (_, definitions) = phone(prefs)
        val value = definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef")
        assertTrue(fp(address) in value, value)
        assertFalse(fp(moved) in value, value)
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        AddressSalt.store(prefs, "cloud-user", otherSalt)
        assertFalse(fp(moved) in definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef"))
        AddressSalt.store(prefs, "cloud-user", TEST_SALT)
        assertFalse(fp(moved) in definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef"), "the first read under another account did not tag it for that account")
    }

    /** QA-BUG-3438: a mark written under account A, first read under B, is not followed or pushed on B and is followed again on A. */
    @Test
    fun `a tagged move is followed on its own account and not on another`() = runTest {
        val prefs = saltedPreferences()
        prefs.putString(PreferencesKey.UserScoped("p1", PreferencesKey.SpeechEndpoint.name), moveRecord(SourceDefinition.markMoved(fp(moved), TEST_SALT)))
        val (_, definitions) = phone(prefs)
        assertTrue(fp(moved) in definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef"), "same account: followed")
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        AddressSalt.store(prefs, "cloud-user", otherSalt)
        val value = definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef")
        assertTrue(SourceDefinition.fingerprintOf(address, otherSalt) in value, value)
        assertFalse(fp(moved) in value, value)
        AddressSalt.store(prefs, "cloud-user", TEST_SALT)
        assertTrue(fp(moved) in definitions.current().getValue("tts:endpoint:0123456789abcdef0123456789abcdef"), "back on the first account: followed again")
    }
}

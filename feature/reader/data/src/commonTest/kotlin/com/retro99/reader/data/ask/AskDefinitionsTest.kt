package com.retro99.reader.data.ask

import com.retro99.reader.data.TEST_SALT
import com.retro99.reader.data.saltedPreferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.ask.AskConfigProblem
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.server.api.SourceDefinition
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskDefinitionsTest {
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

    private val secret = "sk-TOPSECRET-4242"
    private val preferences = saltedPreferences()
    private val store = AskSettingsStore(preferences, OneProfile("p1"))
    private val definitions = AskDefinitions(store)

    private fun phone() = AskSettingsStore(saltedPreferences(), OneProfile("p1")).let { it to AskDefinitions(it) }

    private fun rowName(url: String) = "ask:service:${SourceDefinition.fingerprintOf(url, TEST_SALT)}"
    private val api = "https://api.example.com/v1"
    private val other = "https://other.example.org/v1"

    @Test
    fun theRowHoldsTheModelButNeverTheAddressOrTheKey() = runTest {
        store.save(AskServiceConfig(api, "gpt-test", secret))
        val name = definitions.current().keys.single()
        val row = definitions.current().getValue(name)
        assertFalse(secret in row, row)
        assertFalse("api.example.com" in row || "baseUrl" in row, row)
        assertTrue("gpt-test" in row)
        assertTrue(definitions.accepts(name, row))
    }

    @Test
    fun noServiceMeansNoRow() = runTest {
        assertEquals(emptyMap(), definitions.current())
    }

    @Test
    fun anAddressWithAPasswordOrAQueryIsNotSent() = runTest {
        store.save(AskServiceConfig("https://me:pw@api.example.com/v1", "m", secret))
        assertEquals(emptyMap(), definitions.current())
        store.save(AskServiceConfig("https://api.example.com/v1?key=$secret", "m", secret))
        assertEquals(emptyMap(), definitions.current())
    }

    @Test
    fun aNewPhoneKeepsTheRowWaitingAndTheSameAddressTypedByHandTakesItAndAsksForTheKeyOnce() = runTest {
        store.save(AskServiceConfig(api, "gpt-test", secret))
        val nameA = definitions.current().keys.single()
        val row = definitions.current().getValue(nameA)

        val (b, onB) = phone()
        onB.apply(nameA, row)
        assertEquals(AskServiceConfig(), b.current(), "no server comes back on its own")

        b.save(AskServiceConfig(api, "typed", ""))
        onB.apply(nameA, row)
        val config = b.current()
        assertEquals(api, config.baseUrl)
        assertEquals("gpt-test", config.model)
        assertEquals("", config.apiKey)
        assertEquals(AskConfigProblem.KEY_UNREADABLE, config.problem(), "enter the key again")
        assertEquals(row, onB.current().getValue(nameA), "taking the row changes nothing in what this phone would send")

        b.save(config.copy(apiKey = "typed-on-b"))
        assertNull(b.current().problem())
        assertEquals(row, onB.current().getValue(nameA), "typing the key does not change the row")
    }

    @Test
    fun aServiceThatNeedsNoKeyIsUsableAtOnceWhenTypedOnANewPhone() = runTest {
        store.save(AskServiceConfig("http://192.168.1.10:11434/v1", "llama", ""))
        val name = definitions.current().keys.single()
        val (b, onB) = phone()
        b.save(AskServiceConfig("http://192.168.1.10:11434/v1", "x", ""))
        onB.apply(name, definitions.current().getValue(name))
        assertNull(b.current().problem())
        assertEquals("llama", b.current().model)
    }

    @Test
    fun aRowForAnotherAddressNeverTouchesTheServiceOrItsKey() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig("https://old.example.com/v1", "m", secret))
        onB.apply(rowName(other), "{\"model\":\"m2\",\"hasKey\":true}")
        assertEquals(AskServiceConfig("https://old.example.com/v1", "m", secret), b.current())
        assertFalse(onB.holds(rowName(other)))
    }

    @Test
    fun aChangedModelKeepsTheKey() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig(other, "m1", "k2"))
        onB.apply(rowName(other), "{\"model\":\"m4\",\"hasKey\":true}")
        assertEquals("k2", b.current().apiKey)
        assertEquals("m4", b.current().model)
    }

    @Test
    fun aPulledRemovalDetachesThatRowIdOnlyAndLeavesTheServiceHere() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig(api, "m", secret))
        onB.apply(rowName(other), null)
        onB.apply(rowName(api), null)
        assertEquals(api, b.current().baseUrl, "a row of another id leaves it, even one named by the fingerprint of its address")
        onB.apply("ask:service:" + b.rowId(), null)
        assertEquals(AskServiceConfig(api, "m", secret), b.current(), "QA-BUG-3402: nothing is taken away")
        assertEquals(emptyMap(), onB.current())
    }

    @Test
    fun aBadRowIsNotAccepted() = runTest {
        assertFalse(definitions.accepts(rowName(api), "not json"))
        assertFalse(definitions.accepts("ask:other", "{\"model\":\"m\"}"))
        assertFalse(definitions.accepts("ask:service", "{\"model\":\"m\"}"), "the fixed name of an older version is not a row")
        assertNotNull(preferences)
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("p1", PreferencesKey.AskService.name)))
    }

    @Test
    fun anAddressWithATokenInItsPathIsNotSent() = runTest {
        store.save(AskServiceConfig("https://api.example.com/t/aB3dE5fG7hJ9kL1mN2pQ/v1", "m", secret))
        assertEquals(emptyMap(), definitions.current())
        store.save(AskServiceConfig("https://api.example.com/openai/v1", "m", secret))
        assertEquals(1, definitions.current().size, "a normal path is synced")
    }

    @Test
    fun aPulledRowWithAnOverlongOrControlCharacterModelIsNotAccepted() = runTest {
        assertFalse(definitions.accepts(rowName(api), "{\"model\":\"" + "m".repeat(500) + "\"}"))
        assertFalse(definitions.accepts(rowName(api), "{\"model\":\"m\\u0007\"}"))
        assertTrue(definitions.accepts(rowName(api), "{\"model\":\"gpt-4o\"}"))
    }

    @Test
    fun aLocalServiceThatIsNotSyncedIsNeverReplacedOrClearedByAPullOrATombstone() = runTest {
        val (b, onB) = phone()
        val address = "https://api.example.com/t/aB3dE5fG7hJ9kL1mN2pQ/v1"
        val local = AskServiceConfig(address, "mine", secret)
        b.save(local)
        assertEquals(emptyMap(), onB.current(), "a secret-shaped address is not synced")

        onB.apply(rowName(address), "{\"model\":\"theirs\",\"hasKey\":true}")
        assertEquals(local, b.current(), "a pulled row leaves it, key included")
        onB.apply(rowName(address), null)
        assertEquals(local, b.current(), "a tombstone leaves it too")
    }

    // ---- final review: a key typed between the sync's read of this phone and its apply ----

    @Test
    fun aKeyTypedAfterTheSyncReadThisPhoneIsNotDroppedByThePulledRow() = runTest {
        store.save(AskServiceConfig(api, "old", secret))
        val name = definitions.current().keys.single()
        val read = definitions.current()[name] // what the sync decided on
        store.save(AskServiceConfig(api, "typed", "sk-TYPED-JUST-NOW")) // typed in the window

        val taken = definitions.applyIfHeld(name, """{"model":"theirs","hasKey":true}""", read)

        val now = store.current()
        assertEquals("taken false, typed sk-TYPED-JUST-NOW", "taken $taken, ${now.model} ${now.apiKey}")
    }

    @Test
    fun aPulledRowIsTakenWhenThisPhoneStillHoldsWhatTheSyncRead() = runTest {
        store.save(AskServiceConfig(api, "old", secret))
        val read = definitions.current()[rowName(api)]

        assertTrue(definitions.applyIfHeld(rowName(api), """{"model":"theirs","hasKey":true}""", read))
        assertEquals("theirs", store.current().model)
        assertEquals(secret, store.current().apiKey, "the same address keeps its key")
        assertTrue(definitions.applyIfHeld(rowName(api), null, definitions.current()[rowName(api)]))
        assertEquals(emptyMap(), definitions.current())
    }

    @Test
    fun aSetupHoldsNoLeftRowOrEditMarkOnceItsOwnRowIsPushed() = runTest {
        val raw = { preferences.getStringOrNull(PreferencesKey.UserScoped("p1", PreferencesKey.AskService.name)).orEmpty() }
        store.save(AskServiceConfig(api, "m1", secret))
        definitions.apply(definitions.current().keys.single(), null) // another phone removed the row
        store.save(AskServiceConfig(api, "m2", secret)) // a new row, with the model edited while detached
        assertTrue("\"leftRow\":\"" in raw() && "\"unconfirmed\":true" in raw(), "armed before the push: ${raw()}")

        definitions.pushAccepted(definitions.current().keys, definitions.current())
        definitions.pushConfirmed(definitions.current())

        assertFalse("\"leftRow\":\"" in raw(), "leftRow cleared: ${raw()}")
        assertFalse("\"unconfirmed\":true" in raw(), "the accepted push clears the edit mark: ${raw()}")
        val own = definitions.current().entries.single()
        definitions.apply(own.key, own.value) // the next pull returns the row just pushed
        assertFalse("\"unconfirmed\":true" in raw() || "\"leftRemoved\":true" in raw(), "edit marks cleared: ${raw()}")
    }

    private val lowName = "ask:service:" + "0".repeat(16)
    private suspend fun row(model: String) = """{"model":"$model","hasKey":true,"fp":"${store.fingerprint()}"}"""

    // ---- QA-BUG-3500 round 3: any local edit not yet confirmed by the account is kept, attached or detached ----

    @Test
    fun `an attached setup edited before it is pushed keeps its edit when it moves to a smaller id row and the mark is gone after the round trip`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current()) // attached: its own row is on the account
        definitions.pushConfirmed(definitions.current())
        store.save(AskServiceConfig(api, "m2", secret)) // edited, not pushed yet

        definitions.apply(lowName, row("theirs")) // another phone's row for the address, smaller id

        assertEquals("m2" to setOf(lowName), store.current().model to definitions.current().keys, "moved to the smaller id row and kept the edit")
        val moved = definitions.current().getValue(lowName)
        definitions.apply(lowName, moved) // the push onto that row comes back
        definitions.apply(lowName, row("newer")) // later a newer model from the other phone
        assertEquals("newer", store.current().model, "the mark is gone: the other phone's model reaches this setup")
    }

    @Test
    fun `an edit that equals the stored row gets no echo and the push acknowledgement alone lets the later model of the other phone in`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(AskServiceConfig(api, "m2", secret))
        definitions.pushAccepted(setOf(own), definitions.current()) // the server saw no change: no row comes back
        definitions.pushConfirmed(definitions.current())

        definitions.apply(own, """{"model":"newer","hasKey":true,"fp":"${store.fingerprint()}"}""")

        assertEquals("newer", store.current().model)
    }

    @Test
    fun `the accepted push of a fresh row clears the edit mark so a later row of the other phone is taken`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        definitions.apply(definitions.current().keys.single(), null) // another phone removed the row
        store.save(AskServiceConfig(api, "m2", secret)) // a new fresh row, edited
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current()) // the server accepted the setup's own values
        definitions.pushConfirmed(definitions.current())

        definitions.apply(own, row("y")) // the other phone edited the row meanwhile and only that value comes back

        assertEquals("y", store.current().model, "the edit was accepted: the other phone's later value is taken")
    }

    @Test
    fun `a model padded with spaces in the account's answer still confirms the edit`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(AskServiceConfig(api, "m2", secret))
        definitions.pushAccepted(setOf(own), mapOf(own to row(" m2 ")))
        definitions.pushConfirmed(mapOf(own to row(" m2 ")))

        definitions.apply(lowName, row("theirs"))

        assertEquals("theirs", store.current().model, "confirmed: the winner row's model is taken")
    }

    @Test
    fun `a pulled row that differs from the local edit does not clear the edit mark`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        val own = definitions.current().keys.single()
        definitions.pushAccepted(setOf(own), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(AskServiceConfig(api, "m2", secret))
        definitions.pushAccepted(setOf(own), mapOf(own to """{"model":"other","hasKey":true,"fp":"${store.fingerprint()}"}""")) // markAccepted also fires for pulled rows
        definitions.pushConfirmed(mapOf(own to """{"model":"other","hasKey":true,"fp":"${store.fingerprint()}"}"""))

        definitions.apply(lowName, row("theirs"))

        assertEquals("m2", store.current().model, "the edit was never confirmed: it still moves with the setup")
    }

    @Test
    fun `an edit moved from one row to another and back keeps its model until the account confirms it`() = runTest {
        store.save(AskServiceConfig(api, "m1", secret))
        val a = definitions.current().keys.single()
        definitions.pushAccepted(setOf(a), definitions.current())
        definitions.pushConfirmed(definitions.current())
        store.save(AskServiceConfig(api, "m2", secret))
        definitions.apply(lowName, row("theirs")) // A to B
        definitions.apply(lowName, null) // B removed on another phone: the setup stays whole
        definitions.apply(a, row("old-a")) // A is live again: B to A

        assertEquals("m2" to setOf(a), store.current().model to definitions.current().keys, "back on A with the edit")
        definitions.apply(a, definitions.current().getValue(a))
        definitions.apply(a, row("newer"))
        assertEquals("newer", store.current().model)
    }
}

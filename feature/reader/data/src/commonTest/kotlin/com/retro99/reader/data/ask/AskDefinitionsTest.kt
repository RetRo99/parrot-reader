package com.retro99.reader.data.ask

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.ask.AskConfigProblem
import com.retro99.reader.domain.ask.AskServiceConfig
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
    private val preferences = InMemoryPreferences()
    private val store = AskSettingsStore(preferences, OneProfile("p1"))
    private val definitions = AskDefinitions(store)

    private fun phone() = AskSettingsStore(InMemoryPreferences(), OneProfile("p1")).let { it to AskDefinitions(it) }

    @Test
    fun theRowHoldsTheAddressAndTheModelButNeverTheKey() = runTest {
        store.save(AskServiceConfig("https://api.example.com/v1", "gpt-test", secret))
        val row = definitions.current().getValue("ask:service")
        assertFalse(secret in row, row)
        assertTrue("api.example.com" in row && "gpt-test" in row)
        assertTrue(definitions.accepts("ask:service", row))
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
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"https://api.example.com/v1?key=1\",\"model\":\"m\"}"))
    }

    @Test
    fun aNewPhoneGetsTheServiceAndIsAskedForTheKeyOnceAndNothingIsSent() = runTest {
        store.save(AskServiceConfig("https://api.example.com/v1", "gpt-test", secret))
        val row = definitions.current().getValue("ask:service")

        val (b, onB) = phone()
        onB.apply("ask:service", row)
        val config = b.current()
        assertEquals("https://api.example.com/v1", config.baseUrl)
        assertEquals("gpt-test", config.model)
        assertEquals("", config.apiKey)
        assertEquals(AskConfigProblem.KEY_UNREADABLE, config.problem(), "enter the key again")
        assertEquals(row, onB.current().getValue("ask:service"), "taking the row changes nothing in what this phone would send")

        b.save(config.copy(apiKey = "typed-on-b"))
        assertNull(b.current().problem())
        assertEquals(row, onB.current().getValue("ask:service"), "typing the key does not change the row")
    }

    @Test
    fun aServiceThatNeedsNoKeyIsUsableAtOnceOnANewPhone() = runTest {
        store.save(AskServiceConfig("http://192.168.1.10:11434/v1", "llama", ""))
        val (b, onB) = phone()
        onB.apply("ask:service", definitions.current().getValue("ask:service"))
        assertNull(b.current().problem())
    }

    @Test
    fun aChangedAddressNeverKeepsTheKeyTypedForAnotherHost() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig("https://old.example.com/v1", "m", secret))
        onB.apply("ask:service", "{\"baseUrl\":\"https://other.example.org/v1\",\"model\":\"m2\",\"hasKey\":true}")
        val now = b.current()
        assertEquals("https://other.example.org/v1", now.baseUrl)
        assertEquals("", now.apiKey, "the key stays with the address it was typed for")

        onB.apply("ask:service", "{\"baseUrl\":\"https://other.example.org/v1\",\"model\":\"m3\",\"hasKey\":true}")
        b.save(now.copy(apiKey = "k2"))
        onB.apply("ask:service", "{\"baseUrl\":\"https://other.example.org/v1\",\"model\":\"m4\",\"hasKey\":true}")
        assertEquals("k2", b.current().apiKey, "a changed model keeps the key")
        assertEquals("m4", b.current().model)
    }

    @Test
    fun aPulledRemovalClearsTheService() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig("https://api.example.com/v1", "m", secret))
        onB.apply("ask:service", null)
        assertEquals(AskServiceConfig(), b.current())
    }

    @Test
    fun aBadRowIsNotAccepted() = runTest {
        assertFalse(definitions.accepts("ask:service", "not json"))
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"ftp://x\",\"model\":\"m\"}"))
        assertFalse(definitions.accepts("ask:other", "{\"baseUrl\":\"https://x.example.org\",\"model\":\"m\"}"))
        assertNotNull(preferences)
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("p1", PreferencesKey.AskService.name)))
    }

    @Test
    fun anAddressWithATokenInItsPathIsNeitherSentNorAccepted() = runTest {
        store.save(AskServiceConfig("https://api.example.com/t/aB3dE5fG7hJ9kL1mN2pQ/v1", "m", secret))
        assertEquals(emptyMap(), definitions.current())
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"https://api.example.com/t/aB3dE5fG7hJ9kL1mN2pQ/v1\",\"model\":\"m\"}"))
        store.save(AskServiceConfig("https://api.example.com/openai/v1", "m", secret))
        assertTrue(definitions.current().containsKey("ask:service"), "a normal path is synced")
    }

    @Test
    fun aPulledRowWithAnOverlongOrControlCharacterFieldIsNotAccepted() = runTest {
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"https://x.example.org/" + "a/".repeat(1500) + "\",\"model\":\"m\"}"))
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"https://x.example.org\",\"model\":\"" + "m".repeat(500) + "\"}"))
        assertFalse(definitions.accepts("ask:service", "{\"baseUrl\":\"https://x.example.org\",\"model\":\"m\\u0007\"}"))
        assertTrue(definitions.accepts("ask:service", "{\"baseUrl\":\"https://x.example.org\",\"model\":\"gpt-4o\"}"))
    }

    @Test
    fun aLocalServiceThatIsNotSyncedIsNeverReplacedOrClearedByAPullOrATombstone() = runTest {
        val (b, onB) = phone()
        val local = AskServiceConfig("https://api.example.com/t/aB3dE5fG7hJ9kL1mN2pQ/v1", "mine", secret)
        b.save(local)
        assertEquals(emptyMap(), onB.current(), "a secret-shaped address is not synced")

        onB.apply("ask:service", "{\"baseUrl\":\"https://other.example.org/v1\",\"model\":\"theirs\",\"hasKey\":true}")
        assertEquals(local, b.current(), "a pulled definition leaves it, key included")
        onB.apply("ask:service", null)
        assertEquals(local, b.current(), "a tombstone leaves it too")
    }

    @Test
    fun aPulledAddressThatReplacesTheLocalOneDropsTheKeyAndStillNamesTheAddress() = runTest {
        val (b, onB) = phone()
        b.save(AskServiceConfig("https://old.example.com/v1", "m", secret))
        onB.apply("ask:service", "{\"baseUrl\":\"https://other.example.org/v1\",\"model\":\"m\",\"hasKey\":true}")
        val now = b.current()
        assertTrue(now.keyUnreadable)
        assertEquals("other.example.org", now.host, "the state names the address the key would go to")
    }

    // ---- final review: a key typed between the sync's read of this phone and its apply ----

    @Test
    fun aKeyTypedAfterTheSyncReadThisPhoneIsNotDroppedByThePulledRow() = runTest {
        store.save(AskServiceConfig("https://api.example.com/v1", "old", secret))
        val read = definitions.current()["ask:service"] // what the sync decided on
        store.save(AskServiceConfig("https://typed.example.org/v1", "typed", "sk-TYPED-JUST-NOW")) // typed in the window

        val taken = definitions.applyIfHeld("ask:service", """{"baseUrl":"https://other.example.net/v1","model":"theirs","hasKey":true}""", read)

        val now = store.current()
        assertEquals("taken false, https://typed.example.org/v1 typed sk-TYPED-JUST-NOW", "taken $taken, ${now.baseUrl} ${now.model} ${now.apiKey}")
    }

    @Test
    fun aPulledRowIsTakenWhenThisPhoneStillHoldsWhatTheSyncRead() = runTest {
        store.save(AskServiceConfig("https://api.example.com/v1", "old", secret))
        val read = definitions.current()["ask:service"]

        assertTrue(definitions.applyIfHeld("ask:service", """{"baseUrl":"https://api.example.com/v1","model":"theirs","hasKey":true}""", read))
        assertEquals("theirs", store.current().model)
        assertEquals(secret, store.current().apiKey, "the same address keeps its key")
        assertTrue(definitions.applyIfHeld("ask:service", null, definitions.current()["ask:service"]))
        assertEquals(emptyMap(), definitions.current())
    }
}

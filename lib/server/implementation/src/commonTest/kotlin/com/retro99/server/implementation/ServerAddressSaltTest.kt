package com.retro99.server.implementation

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDefinition
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A server row is named with the account's salt (fix 6 of server-fingerprint-sync): two accounts, two names; two phones of one account, one name; no salt, no row. */
class ServerAddressSaltTest {
    private val saltA = ByteArray(16) { it.toByte() }
    private val saltB = ByteArray(16) { (255 - it).toByte() }

    /** A phone with one Audiobookshelf server at [address]; signed in to [account] with [salt], or with no salt yet. */
    private suspend fun phone(account: String?, salt: ByteArray?, address: String): ServerSourceDefinitions {
        val preferences = InMemoryPreferences()
        if (account != null && salt != null) {
            AddressSalt.store(preferences, account, salt)
            preferences.putString(PreferencesKey.CloudSessionAccount("a"), account)
        }
        val registry = ServerRegistryImpl(
            preferences, RegistryUser("a"), emptyList(), OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), emptyList(),
        )
        registry.addServer("Shelf", ServerType.Audiobookshelf, address, listOf("inst"))
        return ServerSourceDefinitions(registry, emptyList())
    }

    private fun fpOf(row: Map<String, String>) = SourceDefinition.decode(row.values.single())!!.fp

    @Test
    fun theSameAddressHasADifferentFingerprintInTwoAccounts() = runTest {
        val first = phone("account-1", saltA, "https://abs.example.org").current()
        val second = phone("account-2", saltB, "https://abs.example.org").current()
        assertNotEquals(fpOf(first), fpOf(second))
        assertEquals(SourceDefinition.fingerprintOf("https://abs.example.org", saltA), fpOf(first))
    }

    @Test
    fun twoPhonesOfOneAccountMakeOneFingerprintOfOneAddressAndTwoRowNames() = runTest {
        val one = phone("account-1", saltA, "https://abs.example.org").current()
        val two = phone("account-1", saltA.copyOf(), "https://ABS.example.org/").current()
        assertEquals(fpOf(one), fpOf(two))
        assertNotEquals(one.keys, two.keys, "a name is a random id made on the phone that made the setup")
    }

    @Test
    fun withoutASaltNoRowIsMadeAndNothingLooksRemoved() = runTest {
        val unsalted = phone(null, null, "https://abs.example.org")
        assertEquals(emptyMap(), unsalted.current())
        assertEquals(emptySet(), unsalted.snapshot().withheld)
        assertNull(AddressSalt.read(InMemoryPreferences()))
    }

    @Test
    fun theSaltIsKeptPerAccountAndReadBack() {
        val preferences = InMemoryPreferences()
        AddressSalt.store(preferences, "account-1", saltA)
        assertTrue(saltA.contentEquals(AddressSalt.read(preferences)))
        assertTrue(saltA.contentEquals(AddressSalt.read(preferences, "account-1")))
        assertNull(AddressSalt.read(preferences, "account-2"), "another account's salt is not this account's")
    }
}

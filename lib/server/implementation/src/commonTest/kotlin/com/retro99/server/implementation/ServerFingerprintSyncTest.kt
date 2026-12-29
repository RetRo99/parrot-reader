package com.retro99.server.implementation

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.putObject
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.AddressSalt
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDefinition
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Server rows carry a fingerprint of the address (their name) and the settings, never the address (server-fingerprint-sync).
 * A pulled row waits until the user adds the same address by hand; then its settings apply.
 */
class ServerFingerprintSyncTest {
    private fun registry(preferences: InMemoryPreferences = saltedPreferences()): ServerRegistry {
        return ServerRegistryImpl(
            preferences, RegistryUser("a"), emptyList(), OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), emptyList(),
        )
    }

    private fun nameOf(type: ServerType, url: String, ids: List<String> = emptyList()) = SourceDefinition.nameOf(type, url, ids, TEST_SALT)

    /** A row as a new phone writes it: no address. */
    private fun waiting(type: String, name: String = "Shared", enabled: Boolean = true, extra: String = "") =
        "{\"type\":\"$type\",\"name\":\"$name\"${if (enabled) "" else ",\"enabled\":false"}$extra}"

    @Test
    fun noPushedRowHoldsAnyPartOfTheAddress() = runTest {
        val a = registry()
        a.addServer("Rok shelf", ServerType.Audiobookshelf, "https://abs.example.org:13378/audio/books", listOf("inst-1"))
        a.addServer("Reading", ServerType.Opds, "http://192.168.1.5/opds/feed", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(2, rows.size)
        val all = rows.values.joinToString("\n")
        listOf("abs.example.org", "example.org", "13378", "/audio", "/books", "192.168", "opds/feed", "\"url\"", "http").forEach {
            assertFalse(all.contains(it), "$it travels in: $all")
        }
        rows.values.forEach { assertEquals("", SourceDefinition.decode(it)?.url, it) }
    }

    @Test
    fun aRowStillCarriesTheSettingsAndTheFingerprintName() = runTest {
        val a = registry()
        val abs = a.addServer("Rok shelf", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        a.updateServer(abs.copy(enabled = false))
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        val (name, value) = rows.entries.single()
        assertEquals(SourceDefinition.rowName(ServerType.Audiobookshelf, abs.rowId!!), name)
        val def = SourceDefinition.decode(value)!!
        assertEquals(SourceDefinition.fingerprintOf("https://abs.example.org", TEST_SALT), def.fp)
        assertEquals("Rok shelf", def.name)
        assertFalse(def.enabled)
        assertEquals(listOf("inst-1"), def.instanceIds)
    }

    @Test
    fun aNameThatHoldsTheHostOrAPartOfTheAddressDoesNotTravel() = runTest {
        val a = registry()
        a.addServer("abs.example.org", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        a.addServer("https://shelf.example.net:8443/audio", ServerType.Audiobookshelf, "https://shelf.example.net:8443/audio", emptyList())
        a.addServer("Stories from audio", ServerType.Audiobookshelf, "https://one.example.net/audio", emptyList())
        a.addServer("My stories at nextcloud", ServerType.Opds, "https://nextcloud.example.com/opds", emptyList())
        a.addServer("Rok shelf", ServerType.Audiobookshelf, "https://plain.example.org", emptyList())
        val names = ServerSourceDefinitions(a, emptyList()).current().values.map { SourceDefinition.decode(it)!!.name }
        assertEquals(4, names.count { it == "" }, names.toString())
        assertEquals(1, names.count { it == "Rok shelf" }, names.toString())
    }

    @Test
    fun aPulledRowWithoutAnAddressIsAcceptedAndAddsNoServer() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Audiobookshelf, "https://abs.example.org")
        val row = waiting("audiobookshelf", "Home", enabled = false, extra = ",\"instanceIds\":[\"inst-1\"]")
        assertTrue(defs.accepts(name, row))
        defs.apply(name, row)
        assertTrue(defs.applyIfHeld(name, row, null))
        assertEquals(emptyList(), b.getAllServers())
        assertFalse(defs.holds(name), "a waiting row is not held, so it is never answered with a removal")
    }

    @Test
    fun addingTheSameAddressByHandAppliesTheWaitingSettings() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Audiobookshelf, "https://abs.example.org")
        val row = waiting("audiobookshelf", "Home", enabled = false, extra = ",\"instanceIds\":[\"inst-1\"]")
        defs.apply(name, row)
        val typed = b.addServer("Typed here", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-9"))
        assertTrue(defs.applyIfHeld(name, row, defs.current()[name]))
        val now = b.getServer(typed.id)!!
        assertEquals("Home", now.name)
        assertFalse(now.enabled)
        assertEquals(setOf("inst-1", "inst-9"), now.instanceIds.toSet())
        assertEquals(typed.id, now.id)
        assertEquals(1, b.getAllServers().size)
    }

    @Test
    fun aCatalogueRowAppliesItsAccountNameWhenTheAddressIsAddedByHand() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Opds, "https://opds.example.org/feed")
        b.addServer("My catalogue", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        val row = waiting("opds", "Shared catalogue", extra = ",\"listEntriesAreBooks\":true,\"accountName\":\"reader\"")
        assertTrue(defs.applyIfHeld(name, row, defs.current()[name]))
        val now = b.getAllServers().single()
        assertEquals("Shared catalogue", now.name)
        assertTrue(now.listEntriesAreBooks)
        assertEquals("reader", now.accountName)
    }

    @Test
    fun twoSpellingsOfOneAddressMeetTheSameWaitingRow() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Audiobookshelf, "https://abs.example.org")
        val typed = b.addServer("Typed", ServerType.Audiobookshelf, "HTTPS://ABS.Example.org:443/", emptyList())
        assertTrue(defs.applyIfHeld(name, waiting("audiobookshelf", "Home", enabled = false), defs.current()[name]))
        assertEquals("Home", b.getServer(typed.id)!!.name)
        assertEquals(name, defs.current().keys.single(), "both spellings are one row")
    }

    @Test
    fun aRemovalStillRemovesTheServerOnTheOtherPhone() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val own = b.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val name = SourceDefinition.rowName(ServerType.Audiobookshelf, own.rowId!!)
        assertTrue(defs.applyIfHeld(name, null, defs.current()[name]))
        assertEquals(emptyList(), b.getAllServers())
    }

    @Test
    fun aWaitingRowForAnAddressNeverAddedChangesNothing() = runTest {
        val b = registry()
        val own = b.addServer("Mine", ServerType.Audiobookshelf, "https://mine.example.org", emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        val other = nameOf(ServerType.Audiobookshelf, "https://theirs.example.org")
        assertTrue(defs.applyIfHeld(other, waiting("audiobookshelf", "Theirs", enabled = false), null))
        assertTrue(defs.applyIfHeld(other, null, null))
        assertEquals(own, b.getServer(own.id))
        assertEquals(1, b.getAllServers().size)
    }

    @Test
    fun aRowThatTheNameDoesNotMatchEditsNothing() = runTest {
        val b = registry()
        val own = b.addServer("Mine", ServerType.Audiobookshelf, "https://mine.example.org", emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        val wrongType = nameOf(ServerType.Opds, "https://mine.example.org")
        defs.applyIfHeld(wrongType, waiting("audiobookshelf", "Other", enabled = false), null)
        assertEquals(own, b.getServer(own.id))
    }

    @Test
    fun aBlankOrAddressRevealingPulledNameKeepsThisPhonesName() = runTest {
        val b = registry()
        val own = b.addServer("Mine", ServerType.Audiobookshelf, "https://mine.example.org", emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Audiobookshelf, "https://mine.example.org")
        assertTrue(defs.applyIfHeld(name, waiting("audiobookshelf", "", enabled = false), defs.current()[name]))
        assertEquals("Mine", b.getServer(own.id)!!.name)
        assertFalse(b.getServer(own.id)!!.enabled)
        assertTrue(defs.applyIfHeld(name, waiting("audiobookshelf", "mine.example.org", enabled = true), defs.current()[name]))
        assertEquals("Mine", b.getServer(own.id)!!.name)
        assertTrue(b.getServer(own.id)!!.enabled)
    }

    @Test
    fun aLegacyRowWithAnAddressNeverAddsAServer() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val url = "https://abs.example.org"
        val name = nameOf(ServerType.Audiobookshelf, url)
        val legacy = SourceDefinition("audiobookshelf", "Home", url).encode()
        assertTrue(defs.accepts(name, legacy))
        defs.apply(name, legacy)
        assertTrue(defs.applyIfHeld(name, legacy, null))
        assertEquals(emptyList(), b.getAllServers())
    }

    @Test
    fun aLegacyRowTakenByAServerHereIsAnsweredWithoutTheAddress() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val url = "https://abs.example.org"
        val name = nameOf(ServerType.Audiobookshelf, url)
        b.addServer("Mine", ServerType.Audiobookshelf, url, emptyList())
        val legacy = SourceDefinition("audiobookshelf", "Home", url, enabled = false).encode()
        assertTrue(defs.applyIfHeld(name, legacy, defs.current()[name]))
        assertFalse(b.getAllServers().single().enabled)
        val answer = defs.current().getValue(name)
        assertFalse(answer.contains("example.org"), answer)
        assertEquals("", SourceDefinition.decode(answer)!!.url)
    }

    @Test
    fun dropboxKeepsItsFixedPublicAddressAndIsStillAddedOnPull() = runTest {
        val a = registry()
        a.addServer("Dropbox", ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("dbid:one"))
        val pushed = ServerSourceDefinitions(a, emptyList()).current().values.single()
        assertEquals(SourceDefinition.DROPBOX_URL, SourceDefinition.decode(pushed)!!.url)

        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOf(ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("dbid:one"))
        assertTrue(defs.accepts(name, pushed))
        defs.apply(name, pushed)
        assertEquals(ServerType.Dropbox, b.getAllServers().single().type)
        assertNull(b.getAllServers().single().takeIf { it.baseUrl != SourceDefinition.DROPBOX_URL })
    }

    private fun signIn(prefs: InMemoryPreferences, account: String, salt: ByteArray) {
        AddressSalt.store(prefs, account, salt)
        prefs.putString(PreferencesKey.CloudSessionAccount("a"), account)
    }

    private fun rowNameOf(server: ServerConfig) = SourceDefinition.rowName(server.type, server.rowId!!)

    @Test
    fun aNewSetupGetsARandomRowIdThatNoAddressDerives() = runTest {
        val a = registry()
        val first = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val same = registry().addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        assertTrue(SourceDefinition.isFingerprint(first.rowId!!))
        assertTrue(first.rowFresh)
        assertTrue(first.rowId != same.rowId, "two setups of one address get two ids")
        assertTrue(first.rowId != SourceDefinition.fingerprintOf("https://abs.example.org", TEST_SALT))
    }

    @Test
    fun aMoveKeepsTheRowNameAndOnlyTheFingerprintChanges() = runTest {
        val a = registry()
        val defs = ServerSourceDefinitions(a, emptyList())
        val server = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        val name = rowNameOf(server)
        assertEquals(setOf(name), defs.current().keys)
        assertEquals(SourceDefinition.fingerprintOf("https://abs.example.org", TEST_SALT), SourceDefinition.decode(defs.current().getValue(name))!!.fp)

        a.updateServer(server.copy(baseUrl = "https://shelf.example.net"))
        assertEquals(setOf(name), defs.current().keys, "the same row after the move")
        assertEquals(SourceDefinition.fingerprintOf("https://shelf.example.net", TEST_SALT), SourceDefinition.decode(defs.current().getValue(name))!!.fp)
        val all = defs.current().entries.joinToString("\n") { it.key + it.value }
        listOf("abs.example", "shelf.example", "https://").forEach { assertFalse(it in all, "$it travels in: $all") }
    }

    @Test
    fun aRowOfAnotherPhonesMovedAddressIsKeptAsItsFingerprintNotAsTheAddressHere() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val typed = b.addServer("Typed", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val name = rowNameOf(typed)
        val moved = SourceDefinition.fingerprintOf("https://shelf.example.net", TEST_SALT)
        assertTrue(defs.applyIfHeld(name, waiting("audiobookshelf", "Home", extra = ",\"fp\":\"$moved\""), defs.current()[name]))
        val now = b.getServer(typed.id)!!
        assertEquals("https://abs.example.org", now.baseUrl, "this phone keeps its address")
        assertEquals("Home", now.name)
        assertEquals(SourceDefinition.markMoved(moved, TEST_SALT), now.movedTo)
        assertEquals(moved, SourceDefinition.decode(defs.current().getValue(name))!!.fp, "and it does not push its own address as the row's")
    }

    @Test
    fun aMoveNotedUnderOneAccountsSaltIsNotPushedUnderAnotherAccount() = runTest {
        val prefs = saltedPreferences()
        val b = registry(prefs)
        val defs = ServerSourceDefinitions(b, emptyList())
        val typed = b.addServer("Typed", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val name = rowNameOf(typed)
        val moved = SourceDefinition.fingerprintOf("https://shelf.example.net", TEST_SALT)
        assertTrue(defs.applyIfHeld(name, waiting("audiobookshelf", "Home", extra = ",\"fp\":\"$moved\""), defs.current()[name]))
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        AddressSalt.store(prefs, "cloud-user", otherSalt)
        val pushed = SourceDefinition.decode(defs.current().getValue(name))!!.fp
        assertEquals(SourceDefinition.fingerprintOf("https://abs.example.org", otherSalt), pushed, "the address here, under the salt of the account signed in")
    }

    @Test
    fun aPulledRowOfTheSameAddressAttachesToANewSetupOnceAndKeepsItsAddress() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val typed = b.addServer("Typed", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-9"))
        val other = SourceDefinition.rowName(ServerType.Audiobookshelf, "0123456789abcdef0123456789abcdef")
        val fp = SourceDefinition.fingerprintOf("https://abs.example.org", TEST_SALT)
        val row = waiting("audiobookshelf", "Home", enabled = false, extra = ",\"fp\":\"$fp\",\"instanceIds\":[\"inst-1\"]")
        assertTrue(defs.applyIfHeld(other, row, null))
        val now = b.getServer(typed.id)!!
        assertEquals("0123456789abcdef0123456789abcdef", now.rowId)
        assertFalse(now.rowFresh)
        assertEquals("https://abs.example.org", now.baseUrl)
        assertEquals("Home", now.name)
        assertFalse(now.enabled)
        assertEquals(setOf("inst-1", "inst-9"), now.instanceIds.toSet())
        assertEquals(setOf(other), defs.current().keys)

        val second = SourceDefinition.rowName(ServerType.Audiobookshelf, "fedcba9876543210fedcba9876543210")
        assertTrue(defs.applyIfHeld(second, row, null))
        assertEquals(setOf(other), defs.current().keys, "a second row of the address does not attach to a setup that has an id")
        assertEquals(1, b.getAllServers().size)
    }

    @Test
    fun aSetupAlreadyPushedNeverAttaches() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val typed = b.addServer("Typed", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        defs.pushAccepted(setOf(rowNameOf(typed)))
        assertFalse(b.getServer(typed.id)!!.rowFresh, "a setup whose row the account holds is no longer new")
        val other = SourceDefinition.rowName(ServerType.Audiobookshelf, "0123456789abcdef0123456789abcdef")
        val fp = SourceDefinition.fingerprintOf("https://abs.example.org", TEST_SALT)
        defs.applyIfHeld(other, waiting("audiobookshelf", "Home", extra = ",\"fp\":\"$fp\""), null)
        assertEquals(rowNameOf(typed), SourceDefinition.rowName(ServerType.Audiobookshelf, b.getServer(typed.id)!!.rowId!!))
        assertEquals("Typed", b.getServer(typed.id)!!.name)
    }

    @Test
    fun aRemovalOnlyRemovesTheSetupWhoseRowIdItNames() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val first = b.addServer("One", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val second = b.addServer("Two", ServerType.Audiobookshelf, "https://shelf.example.net", emptyList())
        // the removal of the row the first setup is: the second stays, whatever its address.
        defs.applyIfHeld(rowNameOf(first), null, defs.current()[rowNameOf(first)])
        assertEquals(listOf(second.id), b.getAllServers().map { it.id })
        assertEquals("https://shelf.example.net", b.getServer(second.id)!!.baseUrl)
    }

    @Test
    fun anotherAccountsSaltOrNoSignInNamesNothing() = runTest {
        val prefs = InMemoryPreferences()
        val a = registry(prefs)
        val defs = ServerSourceDefinitions(a, emptyList())
        signIn(prefs, "cloud-user", TEST_SALT)
        a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        assertEquals(1, defs.current().size)
        assertEquals(TEST_SALT.toList(), a.addressSalt()!!.toList())

        prefs.remove(PreferencesKey.CloudSessionAccount("a"))
        assertEquals(emptyMap(), defs.current(), "signed out: the account's salt is not used")
        assertEquals(null, a.addressSalt())

        prefs.putString(PreferencesKey.CloudSessionAccount("a"), "someone-else")
        assertEquals(emptyMap(), defs.current(), "signed in as B without B's salt: nothing is named with A's")
        assertEquals(null, a.addressSalt())
    }

    @Test
    fun aDropboxRowIsNamedByTheSaltedHashOfTheAccount() = runTest {
        val a = registry()
        val defs = ServerSourceDefinitions(a, emptyList())
        a.addServer("Dropbox", ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("dbid:one"))
        val (name, value) = defs.current().entries.single()
        assertEquals(nameOf(ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("dbid:one")), name)
        assertTrue(defs.accepts(name, value))
    }

    @Test
    fun aSetupFromBeforeIdsMovedWithNoSaltKeepsItsOldRowNameOnceTheSaltArrives() = runTest {
        val prefs = InMemoryPreferences()
        val old = "https://abs.example.org"
        val moved = "https://abs.other.example.net"
        prefs.putObject(PreferencesKey.UserScoped("a", "RegisteredServers"), listOf(ServerConfig("s1", "Home", ServerType.Audiobookshelf, old, 0L)))
        val a = registry(prefs)
        val defs = ServerSourceDefinitions(a, emptyList())
        a.updateServer(a.getAllServers().single().copy(baseUrl = moved))
        assertNull(a.getAllServers().single().rowId, "no salt: no id is made for a row that is already named by its old address")
        assertEquals(emptyMap(), defs.current())

        signIn(prefs, "cloud-user", TEST_SALT)
        val (name, value) = defs.current().entries.single()
        assertEquals(nameOf(ServerType.Audiobookshelf, old), name)
        assertEquals(SourceDefinition.fingerprintOf(moved, TEST_SALT), SourceDefinition.decode(value)!!.fp)
    }

    @Test
    fun aRowNamedByAnAddressTwoOldSetupsShareAttachesToNothing() = runTest {
        val prefs = saltedPreferences()
        val base = "https://opds.example.org/feed"
        val old = listOf(
            ServerConfig("s1", "First", ServerType.Opds, "$base?library_id=1", 0L),
            ServerConfig("s2", "Second", ServerType.Opds, "$base?library_id=2", 0L),
        )
        prefs.putObject(PreferencesKey.UserScoped("a", "CatalogueSources"), old)
        val b = registry(prefs)
        val fresh = b.addServer("Typed", ServerType.Opds, base, emptyList())
        assertTrue(fresh.rowFresh)
        val defs = ServerSourceDefinitions(b, emptyList())
        val shared = nameOf(ServerType.Opds, base)
        val fp = SourceDefinition.fingerprintOf(base, TEST_SALT)
        assertEquals(setOf("s1", "s2"), b.getAllServers().filter { it.rowId == null }.map { it.id }.toSet())
        val before = b.getAllServers().toSet()
        assertTrue(defs.applyIfHeld(shared, waiting("opds", "Theirs", enabled = false, extra = ",\"fp\":\"$fp\""), null))
        assertEquals(before, b.getAllServers().toSet(), "a row two setups share is applied to none of them")
        assertEquals(fresh, b.getServer(fresh.id), "the new setup of the address is not given a row two other setups already are")
    }

    private val shared = "https://opds.example.org/feed"

    /** [count] setups from before row ids, all of one address (they differ only by a query, which never travels). */
    private fun oldSetups(count: Int, prefs: InMemoryPreferences = saltedPreferences()): InMemoryPreferences {
        prefs.putObject(
            PreferencesKey.UserScoped("a", "CatalogueSources"),
            (1..count).map { ServerConfig("s$it", "Setup $it", ServerType.Opds, "$shared?library_id=$it", 0L) },
        )
        return prefs
    }

    private fun SourceDefinition.disabled() = copy(enabled = false).encode()

    /** Every row this phone pushes, applied back with the setup switched off: each row must reach exactly one setup. */
    private suspend fun assertEverySetupSyncs(a: ServerRegistry, expected: Int) {
        val defs = ServerSourceDefinitions(a, emptyList())
        val rows = defs.current()
        assertEquals(expected, rows.size, "one distinct row per setup: $rows")
        assertEquals(emptySet(), defs.withheldNamesForPush())
        for ((name, value) in rows) assertTrue(defs.applyIfHeld(name, SourceDefinition.decode(value)!!.disabled(), value), name)
        assertEquals(List(expected) { false }, a.getAllServers().map { it.enabled }, "each setup took its own row")
    }

    @Test
    fun editingOneOfTwoOldSetupsOfOneAddressKeepsBothSyncing() = runTest {
        val a = registry(oldSetups(2))
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        assertEverySetupSyncs(a, 2)
    }

    @Test
    fun editingOneOfThreeOldSetupsOfOneAddressKeepsAllThreeSyncing() = runTest {
        val a = registry(oldSetups(3))
        a.updateServer(a.getServer("s2")!!.copy(baseUrl = "https://opds.example.org/other"))
        assertEverySetupSyncs(a, 3)
        assertEquals(3, a.getAllServers().map { it.rowId ?: nameOf(ServerType.Opds, shared) }.toSet().size)
    }

    @Test
    fun editingOneOfTwoOldServersOfOneAddressKeepsBothSyncing() = runTest {
        val prefs = saltedPreferences()
        val address = "https://abs.example.org"
        prefs.putObject(
            PreferencesKey.UserScoped("a", "RegisteredServers"),
            listOf(ServerConfig("s1", "One", ServerType.Audiobookshelf, address, 0L), ServerConfig("s2", "Two", ServerType.Audiobookshelf, address, 0L)),
        )
        val a = registry(prefs)
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://abs.other.example.net"))
        assertEverySetupSyncs(a, 2)
    }

    @Test
    fun editingWithNoSaltMintsNoIdForAnySetupOfTheGroupAndTheEditedOneWaits() = runTest {
        val a = registry(oldSetups(2, InMemoryPreferences()))
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        assertEquals(null, a.getServer("s1")!!.rowId)
        assertEquals(shared, a.getServer("s1")!!.legacyAddress, "it waits for the salt under the address it had")
        assertEquals(null, a.getServer("s2")!!.rowId, "a random id for the sibling is what two phones can never agree on (QA-BUG-3437)")
    }

    /** QA-BUG-3437: A edits before its salt is known, then the salt arrives, then B (which has it) edits: the account ends with one row per setup. */
    @Test
    fun editingBeforeTheSaltThenTheSaltThenTheOtherPhoneEditingLeavesNoStrayRow() = runTest {
        val prefsA = oldSetups(2, InMemoryPreferences())
        val a = registry(prefsA)
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        signIn(prefsA, "cloud-user", TEST_SALT)
        val b = registry(oldSetups(2))
        b.updateServer(b.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        assertEquals(2, syncBoth(a, b).size, "one row per setup, no stray one")
        assertEquals(listOf("https://opds.example.org/other", "$shared?library_id=2"), a.getAllServers().map { it.baseUrl }, "nothing lost here")
        assertEverySetupSyncs(b, 2)
        a.updateServer(a.getServer("s2")!!.copy(baseUrl = "https://opds.example.org/else"))
        assertEquals(2, syncBoth(a, b).size, "the next edit with the salt joins the rows B made")
        assertEverySetupSyncs(a, 2)
        assertEverySetupSyncs(b, 2)
    }

    @Test
    fun aPhoneThatHasNotSeenTheNewIdsKeepsBothOldSetupsOnThePull() = runTest {
        val a = registry(oldSetups(2))
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        val b = registry(oldSetups(2))
        val defs = ServerSourceDefinitions(b, emptyList())
        val before = b.getAllServers().toSet()
        for ((name, value) in rows) {
            defs.apply(name, value)
            defs.applyIfHeld(name, value, defs.current()[name])
        }
        assertEquals(before, b.getAllServers().toSet(), "no setup lost, none added, none changed")
    }

    @Test
    fun aBareMarkIsNeverFollowedAndATaggedOneIsFollowedOnlyUnderItsOwnSalt() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        assertNull(SourceDefinition.movedFp(moved, TEST_SALT), "nothing says which account's salt made a bare mark (QA-BUG-3438)")
        assertEquals(moved, SourceDefinition.movedFp(SourceDefinition.markMoved(moved, TEST_SALT), TEST_SALT))
        assertNull(SourceDefinition.movedFp(null, TEST_SALT))
        assertNull(SourceDefinition.movedFp(SourceDefinition.markMoved(moved, TEST_SALT), ByteArray(32) { 7 }))
    }

    @Test
    fun aSetupWithABareMovedToPushesItsOwnAddressAndLeavesTheMarkAsItIs() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        val prefs = saltedPreferences()
        val a = bareMove(prefs, moved)
        val value = ServerSourceDefinitions(a, emptyList()).current().values.single()
        assertEquals(SourceDefinition.fingerprintOf(shared, TEST_SALT), SourceDefinition.decode(value)!!.fp)
        assertEquals(moved, a.getServer("s1")!!.movedTo, "a first read does not tag it with whatever salt is there now")
    }

    /** QA-BUG-3438: a bare mark written under account A, first read signed in as B, is not followed or pushed on B. */
    @Test
    fun aBareMoveFirstReadUnderAnotherAccountIsNotFollowedThere() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        val prefs = saltedPreferences()
        val a = bareMove(prefs, moved)
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        signIn(prefs, "cloud-user", otherSalt)
        val value = ServerSourceDefinitions(a, emptyList()).current().values.single()
        assertEquals(SourceDefinition.fingerprintOf(shared, otherSalt), SourceDefinition.decode(value)!!.fp)
        assertEquals(moved, a.getServer("s1")!!.movedTo)
    }

    /** The tagged mark of the same account is still followed, and a first read under another account neither follows nor loses it. */
    @Test
    fun aTaggedMoveReadUnderAnotherAccountIsNotFollowedThereAndIsFollowedAgainBackOnItsOwn() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        val prefs = saltedPreferences()
        val defs = ServerSourceDefinitions(bareMove(prefs, SourceDefinition.markMoved(moved, TEST_SALT)), emptyList())
        val otherSalt = ByteArray(16) { (it + 7).toByte() }
        signIn(prefs, "cloud-user", otherSalt)
        assertEquals(SourceDefinition.fingerprintOf(shared, otherSalt), SourceDefinition.decode(defs.current().values.single())!!.fp)
        signIn(prefs, "cloud-user", TEST_SALT)
        assertEquals(moved, SourceDefinition.decode(defs.current().values.single())!!.fp)
    }

    /** Both phones push what they hold, then each pulls the other's rows; the names the account ends with. */
    private suspend fun syncBoth(a: ServerRegistry, b: ServerRegistry): Set<String> {
        val defsA = ServerSourceDefinitions(a, emptyList())
        val defsB = ServerSourceDefinitions(b, emptyList())
        val rowsA = defsA.current()
        val rowsB = defsB.current()
        for ((name, value) in rowsA) { defsB.apply(name, value); defsB.applyIfHeld(name, value, defsB.current()[name]) }
        for ((name, value) in rowsB) { defsA.apply(name, value); defsA.applyIfHeld(name, value, defsA.current()[name]) }
        return rowsA.keys + rowsB.keys
    }

    private suspend fun editBoth(a: ServerRegistry, b: ServerRegistry, id: String, idB: String = id) {
        for ((phone, key) in listOf(a to id, b to idB)) phone.updateServer(phone.getServer(key)!!.copy(baseUrl = "https://opds.example.org/other"))
    }

    @Test
    fun twoPhonesEditingTheSameOldSetupLeaveNoStrayRowOnTheAccount() = runTest {
        val a = registry(oldSetups(2))
        val b = registry(oldSetups(2))
        editBoth(a, b, "s1")
        assertEquals(2, syncBoth(a, b).size, "one row per setup, no stray one")
        assertEverySetupSyncs(a, 2)
        assertEverySetupSyncs(b, 2)
    }

    @Test
    fun twoPhonesEditingOneOfThreeOldSetupsLeaveNoStrayRowOnTheAccount() = runTest {
        val a = registry(oldSetups(3))
        val b = registry(oldSetups(3))
        editBoth(a, b, "s2")
        assertEquals(3, syncBoth(a, b).size, "one row per setup, no stray one")
        assertEverySetupSyncs(a, 3)
        assertEverySetupSyncs(b, 3)
    }

    @Test
    fun twoPhonesEditingDifferentOldSetupsLoseNoSetupAndEverySetupStillSyncs() = runTest {
        val a = registry(oldSetups(2))
        val b = registry(oldSetups(2))
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        b.updateServer(b.getServer("s2")!!.copy(baseUrl = "https://opds.example.org/else"))
        syncBoth(a, b)
        for (phone in listOf(a, b)) assertEquals(2, phone.getAllServers().size)
        assertEverySetupSyncs(a, 2)
        assertEverySetupSyncs(b, 2)
    }

    /** One edited setup and same-named siblings whose synced settings differ; [order] is the local id each phone gives them. */
    private fun sameNameSetups(
        order: List<Int>,
        enabledOf: (Int) -> Boolean,
        idPrefix: String,
        accountOf: (Int) -> String? = { null },
        headerOf: (Int) -> List<ServerHeader> = { emptyList() },
    ): InMemoryPreferences {
        val prefs = saltedPreferences()
        val edited = ServerConfig("${idPrefix}0", "Edited", ServerType.Opds, "$shared?library_id=0", 0L)
        val siblings = order.mapIndexed { i, k ->
            ServerConfig("$idPrefix${i + 1}", "Same name", ServerType.Opds, "$shared?library_id=$k", 0L, enabled = enabledOf(k), accountName = accountOf(k), headers = headerOf(k))
        }
        prefs.putObject(PreferencesKey.UserScoped("a", "CatalogueSources"), listOf(edited) + siblings)
        return prefs
    }

    private suspend fun assertPhonesAgreeOnWhichRowIsWhich(
        count: Int,
        phones: List<ServerRegistry>,
        enabledOf: (Int) -> Boolean,
        accountOf: (Int) -> String? = { null },
    ) {
        syncBoth(phones[0], phones[1])
        val byEnabled = phones.map { p -> p.getAllServers().filter { it.name == "Same name" }.associate { it.enabled to it.rowId } }
        for (p in phones) assertEquals(
            (1..count).associate { "$shared?library_id=$it" to (enabledOf(it) to accountOf(it)) },
            p.getAllServers().filter { it.name == "Same name" }.associate { it.baseUrl to (it.enabled to it.accountName) },
            "each setup keeps its own settings",
        )
        if (count == 2) assertEquals(byEnabled[0], byEnabled[1], "both phones name the same row for the same setup")
    }

    @Test
    fun twoSameNameSiblingsWithOppositeLocalIdsKeepTheirOwnSettingsOnBothPhones() = runTest {
        val enabledOf = { k: Int -> k == 1 }
        val a = registry(sameNameSetups(listOf(1, 2), enabledOf, "a"))
        val b = registry(sameNameSetups(listOf(2, 1), enabledOf, "b"))
        editBoth(a, b, "a0", "b0")
        assertPhonesAgreeOnWhichRowIsWhich(2, listOf(a, b), enabledOf)
    }

    /** QA-BUG-3440: siblings 1 and 3 used to share every synced field, so a swap between them could not show; now each differs (the account name). */
    @Test
    fun threeSameNameSiblingsWithShuffledLocalIdsKeepTheirOwnSettingsOnBothPhones() = runTest {
        val enabledOf = { k: Int -> k == 2 }
        val accountOf = { k: Int -> "account$k" }
        val a = registry(sameNameSetups(listOf(1, 2, 3), enabledOf, "a", accountOf))
        val b = registry(sameNameSetups(listOf(3, 1, 2), enabledOf, "b", accountOf))
        editBoth(a, b, "a0", "b0")
        assertPhonesAgreeOnWhichRowIsWhich(3, listOf(a, b), enabledOf, accountOf)
    }

    /** Sibling [turnedOff] is switched off on phone A only; phone B (local ids shuffled) mints its ids before it pulled that. */
    private suspend fun assertNoSwapWhenOnePhoneChangedASiblingBeforeTheOtherMints(change: (ServerConfig) -> ServerConfig, stillTheSame: (ServerConfig) -> Boolean) {
        val a = registry(sameNameSetups(listOf(1, 2, 3), { true }, "a"))
        val b = registry(sameNameSetups(listOf(3, 1, 2), { true }, "b"))
        a.updateServer(change(a.getAllServers().first { it.baseUrl.endsWith("library_id=1") }))
        editBoth(a, b, "a0", "b0")
        syncBoth(a, b)
        for (phone in listOf(a, b)) for (k in listOf(2, 3)) {
            assertTrue(stillTheSame(phone.getAllServers().first { it.baseUrl.endsWith("library_id=$k") }), "setup $k took the change made to setup 1")
        }
    }

    /** QA-BUG-3439 */
    @Test
    fun aSiblingSwitchedOffOnOnePhoneBeforeTheOtherMintsSwapsNoSettings() = runTest {
        assertNoSwapWhenOnePhoneChangedASiblingBeforeTheOtherMints({ it.copy(enabled = false) }, { it.enabled })
    }

    /** QA-BUG-3439: a sign-in on A is the account name on the setup. */
    @Test
    fun aSiblingSignedInOnOnePhoneBeforeTheOtherMintsSwapsNoSettings() = runTest {
        assertNoSwapWhenOnePhoneChangedASiblingBeforeTheOtherMints({ it.copy(accountName = "reader") }, { it.accountName == null })
    }

    /** QA-BUG-3440: equal in every synced field, told apart only by headers. A later change on A to one must not land on the other on B. */
    @Test
    fun siblingsEqualInEverySyncedFieldButTheirHeadersSwapNoSettings() = runTest {
        val headerOf = { k: Int -> listOf(ServerHeader("X-Library", "library$k")) }
        val a = registry(sameNameSetups(listOf(1, 2), { true }, "a", headerOf = headerOf))
        val b = registry(sameNameSetups(listOf(2, 1), { true }, "b", headerOf = headerOf))
        editBoth(a, b, "a0", "b0")
        a.updateServer(a.getAllServers().first { it.baseUrl.endsWith("library_id=1") }.copy(enabled = false))
        syncBoth(a, b)
        assertTrue(b.getAllServers().first { it.baseUrl.endsWith("library_id=2") }.enabled, "A switched setup 1 off, not setup 2")
        assertTrue(a.getAllServers().first { it.baseUrl.endsWith("library_id=2") }.enabled)
    }

    /** QA-BUG-3435: A edits setup X and B edits setup Y of one old address before either pulls: one row per setup, both edits kept. */
    @Test
    fun twoPhonesEditingDifferentOldSetupsLeaveOneRowPerSetupAndKeepBothEdits() = runTest {
        val a = registry(oldSetups(2))
        val b = registry(oldSetups(2))
        a.updateServer(a.getServer("s1")!!.copy(baseUrl = "https://opds.example.org/other"))
        b.updateServer(b.getServer("s2")!!.copy(baseUrl = "https://opds.example.org/else"))
        assertEquals(2, syncBoth(a, b).size, "one row per setup, no extra one (QA-BUG-3435)")
        for (phone in listOf(a, b)) assertEquals(2, phone.getAllServers().size)
        assertEquals("https://opds.example.org/other", a.getServer("s1")!!.baseUrl)
        assertEquals("https://opds.example.org/else", b.getServer("s2")!!.baseUrl)
        assertEverySetupSyncs(a, 2)
        assertEverySetupSyncs(b, 2)
    }

    /** A phone whose one setup holds [movedTo] as written (a bare fingerprint or a tagged one). */
    private fun bareMove(prefs: InMemoryPreferences, movedTo: String): ServerRegistry {
        prefs.putObject(PreferencesKey.UserScoped("a", "CatalogueSources"), listOf(ServerConfig("s1", "Home", ServerType.Opds, shared, 0L, rowId = "0123456789abcdef0123456789abcdef", movedTo = movedTo)))
        return registry(prefs)
    }

    @Test
    fun aBareMoveReadUnderOneAccountIsNotPushedUnderAnotherAfterASwitch() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        val prefs = saltedPreferences()
        val defs = ServerSourceDefinitions(bareMove(prefs, moved), emptyList())
        assertEquals(SourceDefinition.fingerprintOf(shared, TEST_SALT), SourceDefinition.decode(defs.current().values.single())!!.fp, "a bare mark is not a move on any account")
        val otherSalt = ByteArray(32) { 7 }
        signIn(prefs, "cloud-user", otherSalt)
        assertEquals(SourceDefinition.fingerprintOf(shared, otherSalt), SourceDefinition.decode(defs.current().values.single())!!.fp)
    }

    @Test
    fun aTaggedMoveStillWorksAndIsNotRetagged() = runTest {
        val moved = SourceDefinition.fingerprintOf("https://opds.example.org/elsewhere", TEST_SALT)
        val prefs = saltedPreferences()
        val defs = ServerSourceDefinitions(bareMove(prefs, SourceDefinition.markMoved(moved, TEST_SALT)), emptyList())
        assertEquals(moved, SourceDefinition.decode(defs.current().values.single())!!.fp)
        signIn(prefs, "cloud-user", ByteArray(32) { 7 })
        assertEquals(SourceDefinition.fingerprintOf(shared, ByteArray(32) { 7 }), SourceDefinition.decode(defs.current().values.single())!!.fp)
    }
}

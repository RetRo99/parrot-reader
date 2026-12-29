package com.retro99.server.implementation

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.CatalogueWorkController
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SourceExtras
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerSourceDefinitionsTest {
    private fun fp(url: String) = SourceDefinition.fingerprintOf(url, TEST_SALT)
    private fun rowOf(s: ServerConfig) = SourceDefinition.rowName(s.type, s.rowId!!)
    private fun fpsOf(rows: Map<String, String>) = rows.values.map { SourceDefinition.decode(it)!!.fp }.toSet()

    private fun registry(
        preferences: InMemoryPreferences = saltedPreferences(),
        catalogueWork: List<CatalogueWorkController> = emptyList(),
    ) = ServerRegistryImpl(
        preferences, RegistryUser("a"), emptyList(), OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), catalogueWork,
    )

    private class Folder : SourceExtras {
        override val type = ServerType.Dropbox
        val adopted = mutableListOf<Triple<String, JsonObject?, Boolean>>()
        override suspend fun read(server: ServerConfig) = JsonObject(mapOf("folder" to JsonPrimitive("/Books")))
        override suspend fun adopted(server: ServerConfig, extras: JsonObject?, signedIn: Boolean) {
            adopted += Triple(server.id, extras, signedIn)
        }
    }

    @Test
    fun aDefinitionHoldsNoPasswordNoTokenAndNoHeader() = runTest {
        val a = registry()
        val abs = a.addServer("Home ABS", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        a.saveCredentials(ServerCredentials(abs.id, "rok", "SECRET-TOKEN", "SECRET-REFRESH"))
        a.updateServer(abs.copy(headers = listOf(ServerHeader("X-Key", "SECRET-HEADER"))))
        val rows = ServerSourceDefinitions(a, emptyList()).current()

        assertEquals(1, rows.size)
        val text = rows.values.single()
        assertFalse(text.contains("SECRET"), text)
        val def = SourceDefinition.decode(text)!!
        assertEquals("", def.url, "the address never leaves the phone")
        assertFalse(text.contains("abs.example.org"), text)
        assertEquals(listOf("inst-1"), def.instanceIds)
    }

    @Test
    fun parrotCloudAndLocalAreManagedAndNeverDefinitions() = runTest {
        val a = registry()
        a.addServerWithId("parrot-cloud", "Parrot Cloud", ServerType.ParrotCloud, "https://cloud.example.org")
        a.addServerWithId("local", "Local", ServerType.Local, "local://x")
        assertEquals(emptyMap(), ServerSourceDefinitions(a, emptyList()).current())
    }

    @Test
    fun aSourceWhoseAddressHoldsAQuerySyncsItsBaseAndOneWithUserInfoStaysOnThePhone() = runTest {
        val a = registry()
        a.addServer("Key in query", ServerType.Opds, "https://opds.example.org/feed?apikey=SECRET&lang=en", emptyList())
        a.addServer("Password in address", ServerType.Opds, "https://rok:SECRET@pw.example.org/feed", emptyList())
        a.addServer("Plain", ServerType.Opds, "https://plain.example.org/opds", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(2, rows.size, rows.values.joinToString("\n"))
        assertTrue(rows.values.none { it.contains("SECRET") || it.contains("pw.example.org") }, rows.values.joinToString("\n"))
        assertEquals(
            setOf(fp("https://opds.example.org/feed"), fp("https://plain.example.org/opds")),
            fpsOf(rows),
            "a query is dropped from the fingerprint too, and user info keeps the source on the phone",
        )
    }

    @Test
    fun aSourceWithAQueryMeetsTheSameBaseTypedByHandOnTheOtherPhoneAndBothPhonesAgreeOnTheRow() = runTest {
        val a = registry()
        a.addServer("Private", ServerType.Opds, "https://opds.example.org/feed?apikey=SECRET", emptyList())
        val onA = ServerSourceDefinitions(a, emptyList())
        val rows = onA.current()
        val b = registry()
        val onB = ServerSourceDefinitions(b, emptyList())
        b.addServer("Typed on B", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        rows.forEach { (n, v) -> assertTrue(onB.accepts(n, v), v); onB.apply(n, v) }
        assertEquals("https://opds.example.org/feed", b.getAllServers().single().baseUrl)
        assertEquals("Private", b.getAllServers().single().name, "the waiting row's settings land on the server typed by hand")
        assertEquals(rows, onB.current(), "B answers with the same row, so nothing ping-pongs")
        rows.forEach { (n, v) -> onA.apply(n, v) }
        assertEquals("https://opds.example.org/feed?apikey=SECRET", a.getAllServers().single().baseUrl, "a pull never edits this phone's own address")
        assertEquals(1, a.getAllServers().size)
    }

    @Test
    fun aLegacyRowWhoseAddressHoldsASecretAddsNothingAndItsAddressIsNeverUsed() = runTest {
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        listOf("https://u:p@opds.example.org/feed", "https://opds.example.org/feed?apikey=SECRET").forEach { url ->
            val name = SourceDefinition.nameOf(ServerType.Opds, url, emptyList(), TEST_SALT)
            defs.apply(name, row("opds", url))
        }
        assertEquals(emptyList(), b.getAllServers(), "a row from an old version waits for a server typed by hand")
    }

    @Test
    fun aSearchAddressNeverSyncsAndTheOtherPhoneTakesItFromTheCataloguesOwnFeed() = runTest {
        val a = registry()
        val gut = a.addServer("Classics", ServerType.Opds, "https://www.gutenberg.org/ebooks.opds/", emptyList())
        a.updateServer(gut.copy(searchTemplate = "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}"))
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertNull(SourceDefinition.decode(rows.values.single())!!.searchTemplate)
        assertFalse(rows.values.single().contains("searchTemplate\":\"") || rows.values.single().contains("query="), rows.values.single())

        val b = registry()
        val onB = ServerSourceDefinitions(b, emptyList())
        b.addServer("Typed on B", ServerType.Opds, "https://www.gutenberg.org/ebooks.opds/", emptyList())
        rows.forEach { (n, v) -> assertTrue(onB.accepts(n, v)); onB.apply(n, v) }
        assertNull(b.getAllServers().single().searchTemplate, "the feed's own search link is used on a phone with no override")
        assertEquals(rows, onB.current())
    }

    @Test
    fun aPulledRowWithASearchAddressTakesNoSearchAddressOntoTheCatalogueTypedByHand() = runTest {
        val url = "https://cat.example.org/opds"
        val name = SourceDefinition.nameOf(ServerType.Opds, url, emptyList(), TEST_SALT)
        listOf("https://other.example.net/s?q={searchTerms}", "http://cat.example.org/s?q={searchTerms}", "https://cat.example.org/s?q={searchTerms}").forEach { template ->
            val b = registry()
            val defs = ServerSourceDefinitions(b, emptyList())
            b.addServer("Typed here", ServerType.Opds, url, emptyList())
            defs.apply(name, row("opds", url, ",\"searchTemplate\":\"$template\""))
            assertNull(b.getAllServers().single().searchTemplate, template)
        }
        val own = registry()
        val cat = own.addServer("Cat", ServerType.Opds, url, emptyList())
        own.updateServer(cat.copy(searchTemplate = "https://cat.example.org/mine?q={searchTerms}"))
        ServerSourceDefinitions(own, emptyList()).apply(name, row("opds", url, ",\"searchTemplate\":\"https://other.example.net/s?q={searchTerms}\""))
        assertEquals("https://cat.example.org/mine?q={searchTerms}", own.getAllServers().single().searchTemplate, "this phone's own override stays")
    }

    @Test
    fun theSignInNameOfACatalogueSyncsWithoutThePasswordAndIsFilledInAfterThePull() = runTest {
        val a = registry()
        val cat = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails("rok", "SECRET-PASSWORD"))
        assertEquals("rok", a.getServer(cat.id)!!.accountName)
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertTrue(rows.values.single().contains("rok"), rows.values.single())
        assertFalse(rows.values.single().contains("SECRET"), rows.values.single())

        val prefsB = saltedPreferences()
        val b = registry(prefsB)
        val onB = ServerSourceDefinitions(b, emptyList())
        b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        rows.forEach { (n, v) -> assertTrue(onB.accepts(n, v)); onB.apply(n, v) }
        val pulled = b.getAllServers().single()
        assertEquals("rok", pulled.accountName, "the user name is filled in")
        assertNull(OpdsCredentialStoreImpl(prefsB).get("a", pulled.id), "and no account details exist: only the password is asked")
        assertEquals(rows, onB.current())
    }

    @Test
    fun aCatalogueAddedWithAnAccountIsSignedInBeforeItsFirstRequest() = runTest {
        val prefs = saltedPreferences()
        val a = registry(prefs)
        val cat = a.addServer("Home", ServerType.Webdav, "https://dav.example.org/", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails("rok", "pw"))
        assertEquals(ServerAccessState.SignedIn("rok"), CatalogueAccessStoreImpl(prefs).get("a", cat.id).access)
    }

    @Test
    fun removingTheAccountClearsTheSyncedSignInName() = runTest {
        val a = registry()
        val cat = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails("rok", "pw"))
        a.clearCredentials(cat.id)
        assertNull(a.getServer(cat.id)!!.accountName)
        assertFalse(ServerSourceDefinitions(a, emptyList()).current().values.single().contains("rok"))
    }

    @Test
    fun aPulledSignInNameNeverTouchesAccountDetailsThisPhoneHolds() = runTest {
        val prefs = saltedPreferences()
        val b = registry(prefs)
        val cat = b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.saveAccount(cat.id, OpdsAccountDetails("mine", "pw"))
        val name = SourceDefinition.nameOf(ServerType.Opds, "https://opds.example.org/feed", emptyList(), TEST_SALT)
        ServerSourceDefinitions(b, emptyList()).apply(name, row("opds", "https://opds.example.org/feed", ",\"accountName\":\"theirs\""))
        assertEquals(OpdsAccountDetails("mine", "pw"), OpdsCredentialStoreImpl(prefs).get("a", cat.id))
    }

    @Test
    fun aPulledDefinitionSettlesOnTheServersTypedByHandLeavesThemSignedOutAndNothingConnects() = runTest {
        val a = registry()
        val abs = a.addServer("Home ABS", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        a.saveCredentials(ServerCredentials(abs.id, "rok", "TOKEN"))
        val story = a.addServer("Story", ServerType.Storyteller, "https://story.example.org", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()

        val b = registry()
        val onB = ServerSourceDefinitions(b, emptyList())
        rows.forEach { (name, value) ->
            assertTrue(onB.accepts(name, value))
            onB.apply(name, value)
        }
        assertEquals(emptyList(), b.getAllServers(), "a row alone adds nothing")
        b.addServer("Typed abs", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        b.addServer("Typed story", ServerType.Storyteller, "https://story.example.org", emptyList())
        rows.forEach { (name, value) -> onB.apply(name, value) }

        val servers = b.getAllServers().associateBy { it.type }
        assertEquals(setOf(ServerType.Audiobookshelf, ServerType.Storyteller), servers.keys)
        val pulled = assertNotNull(servers[ServerType.Audiobookshelf])
        assertEquals(listOf("inst-1"), pulled.instanceIds)
        assertNull(b.getCredentials(pulled.id), "no secret on the new phone")
        assertFalse(b.isAuthenticated(pulled.id))
        assertTrue(b.observeAuthState(pulled.id).first() is ServerAuthState.NotAuthenticated)
        assertTrue(b.getAuthenticatedServers().isEmpty(), "nothing is signed in, so nothing connects")
        assertEquals("Typed story", servers[ServerType.Storyteller]!!.name, "a display name that holds a part of the address never travels: ${story.name}")
    }

    @Test
    fun theSameServerAddedOnTwoPhonesIsOneRowAndAPulledCopyNeverDuplicatesIt() = runTest {
        val a = registry()
        a.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org/", listOf("inst"))
        val b = registry()
        val own = b.addServer("My ABS", ServerType.Audiobookshelf, "HTTPS://ABS.example.org", listOf("inst"))
        b.saveCredentials(ServerCredentials(own.id, "me", "TOKEN"))
        val rowsA = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(fpsOf(rowsA), fpsOf(ServerSourceDefinitions(b, emptyList()).current()), "one fingerprint for one server")

        rowsA.forEach { (name, value) -> ServerSourceDefinitions(b, emptyList()).apply(name, value) }
        val after = b.getAllServers()
        assertEquals(1, after.size)
        assertEquals(own.id, after.single().id)
        assertEquals(rowsA.keys.single(), rowOf(after.single()), "the new setup took the pulled row for its own")
        assertNotNull(b.getCredentials(own.id), "the phone's own sign-in is kept")
    }

    @Test
    fun aPulledRemovalRemovesThatServerAndItsSignInAndLeavesTheOthers() = runTest {
        val b = registry()
        val keep = b.addServer("Keep", ServerType.Storyteller, "https://keep.example.org", emptyList())
        val gone = b.addServer("Gone", ServerType.Audiobookshelf, "https://gone.example.org", emptyList())
        b.saveCredentials(ServerCredentials(gone.id, "u", "TOKEN"))
        val defs = ServerSourceDefinitions(b, emptyList())
        val goneName = rowOf(gone)

        defs.apply(goneName, null)
        assertEquals(listOf(keep.id), b.getAllServers().map { it.id })
        assertNull(b.getCredentials(gone.id))
        defs.apply(goneName, null)
        assertEquals(1, b.getAllServers().size, "a second removal of nothing changes nothing")
    }

    @Test
    fun aWebdavSourceSyncsAsADefinitionWithNeitherPasswordNorUserAndThePulledCopyIsSignedOut() = runTest {
        val prefsA = saltedPreferences()
        val creds = OpdsCredentialStoreImpl(prefsA)
        val a = ServerRegistryImpl(prefsA, RegistryUser("a"), emptyList(), creds, CatalogueAccessStoreImpl(prefsA), emptyList())
        val dav = a.addServer("My cloud", ServerType.Webdav, "https://cloud.example/remote.php/webdav/", emptyList())
        a.saveAccount(dav.id, OpdsAccountDetails("SECRET-USER", "SECRET-PASSWORD"))
        val (name, value) = ServerSourceDefinitions(a, emptyList()).current().entries.single().toPair()
        assertFalse(value.contains("SECRET"), value)
        assertEquals("webdav", SourceDefinition.decode(value)!!.type)

        val prefsB = saltedPreferences()
        val credsB = OpdsCredentialStoreImpl(prefsB)
        val b = ServerRegistryImpl(prefsB, RegistryUser("a"), emptyList(), credsB, CatalogueAccessStoreImpl(prefsB), emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        defs.apply(name, value)
        assertEquals(emptyList(), b.getAllServers(), "a row alone adds nothing")
        b.addServer("Typed here", ServerType.Webdav, "https://cloud.example/remote.php/webdav/", emptyList())
        defs.apply(name, value)
        val pulled = b.getAllServers().single()
        assertEquals(ServerType.Webdav, pulled.type)
        assertNull(credsB.get("a", pulled.id), "the pulled WebDAV source has no account: it asks for the password here")
        assertFalse(prefsB.toString().contains("SECRET"))

        defs.apply(name, null)
        assertEquals(emptyList(), b.getAllServers().map { it.id }, "a removal on the other phone removes it")
    }

    @Test
    fun aPulledOpdsRowSettlesOnTheCatalogueTypedByHandAndALaterPulledRemovalRemovesIt() = runTest {
        val a = registry()
        a.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        val (name, value) = ServerSourceDefinitions(a, emptyList()).current().entries.single().toPair()
        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())

        defs.apply(name, value)
        assertEquals(emptyList(), b.getAllServers(), "a row alone adds nothing")
        b.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        defs.apply(name, value)
        assertEquals(1, b.getAllServers().size)
        assertEquals(mapOf(name to value), defs.current(), "and this phone would answer with the same row")

        defs.apply(name, null)
        assertEquals(emptyList(), b.getAllServers().map { it.id }, "the pulled removal removes it")
        assertEquals(emptyMap(), defs.current(), "so nothing is left to push back over the removal")
    }

    @Test
    fun aPulledRemovalOfAnAmbiguousCataloguePreservesBothLocalQueries() = runTest {
        val local = registry()
        val base = "https://opds.example.org/feed"
        val first = local.addServer("First library", ServerType.Opds, "$base?library_id=1", emptyList())
        val second = local.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        val defs = ServerSourceDefinitions(local, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Opds, base, emptyList(), TEST_SALT)

        assertTrue(defs.applyIfHeld(name, null, defs.current()[name]), "the pull can acknowledge the ambiguous tombstone")

        assertEquals(setOf(first.id, second.id), local.getAllServers().map { it.id }.toSet())
        assertEquals(first, local.getServer(first.id))
        assertEquals(second, local.getServer(second.id))
    }

    @Test
    fun aPulledEditOfAnAmbiguousCataloguePreservesBothLocalDefinitions() = runTest {
        val local = registry()
        val base = "https://opds.example.org/feed"
        val first = local.addServer("First library", ServerType.Opds, "$base?library_id=1", emptyList())
        val second = local.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        val defs = ServerSourceDefinitions(local, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Opds, base, emptyList(), TEST_SALT)
        val pulled = SourceDefinition("opds", "Renamed remotely", base, enabled = false).encode()

        assertTrue(defs.accepts(name, pulled))
        assertTrue(defs.applyIfHeld(name, pulled, defs.current()[name]), "the pull can acknowledge the ambiguous edit")

        assertEquals(first, local.getServer(first.id))
        assertEquals(second, local.getServer(second.id))
    }

    @Test
    fun addingAQuerySiblingWaitsForAnAlreadyStartedPulledRemoval() = runTest {
        val forgetting = CompletableDeferred<Unit>()
        val finishForgetting = CompletableDeferred<Unit>()
        val controller = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) {
                forgetting.complete(Unit)
                finishForgetting.await()
            }
        }
        val local = registry(catalogueWork = listOf(controller))
        val base = "https://opds.example.org/feed"
        val first = local.addServer("First library", ServerType.Opds, "$base?library_id=1", emptyList())
        val defs = ServerSourceDefinitions(local, emptyList())
        val (name, held) = defs.current().entries.single()

        val pull = async { defs.applyIfHeld(name, null, held) }
        forgetting.await()
        val add = async(start = CoroutineStart.UNDISPATCHED) {
            local.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        }
        try {
            assertFalse(add.isCompleted, "the second catalogue must not appear while the first is still being forgotten")
            assertEquals(listOf(first), local.getAllServers())
        } finally {
            finishForgetting.complete(Unit)
        }
        assertTrue(pull.await())
        assertEquals(listOf(add.await()), local.getAllServers())
    }

    @Test
    fun aQueuedRemovalOfOneCatalogueNeverTouchesALaterSiblingOfTheSameBase() = runTest {
        val changing = CompletableDeferred<Unit>()
        val finishChanging = CompletableDeferred<Unit>()
        val cancelledSources = mutableListOf<String>()
        val controller = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) {
                cancelledSources += sourceId
                changing.complete(Unit)
                finishChanging.await()
            }
        }
        val local = registry(catalogueWork = listOf(controller))
        val base = "https://opds.example.org/feed"
        val first = local.addServer("First library", ServerType.Opds, "$base?library_id=1", emptyList())
        val unrelated = local.addServer("Unrelated", ServerType.Opds, "https://other.example.org", emptyList())
        val defs = ServerSourceDefinitions(local, emptyList())
        val name = rowOf(first)
        val held = defs.current().getValue(name)

        val change = async { local.updateServer(unrelated.copy(enabled = false)) }
        changing.await()
        val add = async(start = CoroutineStart.UNDISPATCHED) {
            local.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        }
        val pull = async(start = CoroutineStart.UNDISPATCHED) { defs.applyIfHeld(name, null, held) }
        finishChanging.complete(Unit)
        change.await()
        val second = add.await()
        pull.await()

        assertNull(local.getServer(first.id), "the row id names the first catalogue alone")
        assertEquals(second, local.getServer(second.id), "a sibling with the same base has its own row id and stays")
        assertFalse(second.id in cancelledSources, "the sibling's work never stops")
    }

    @Test
    fun aPulledDropboxAppearsWithItsFullConfigurationBeforeAnotherSourceCanJoin() = runTest {
        val stopped = mutableListOf<String>()
        val controller = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) { stopped += sourceId }
        }
        val local = registry(catalogueWork = listOf(controller))
        val added = CompletableDeferred<ServerConfig>()
        val finishAdding = CompletableDeferred<Unit>()
        val pauseAfterAdd = object : ServerRegistry by local {
            override suspend fun addServerIf(
                definition: SourceDefinition,
                type: ServerType,
                canApply: (Collection<ServerConfig>) -> Boolean,
            ): ServerConfig? = local.addServerIf(definition, type, canApply)?.also {
                added.complete(it)
                finishAdding.await()
            }
        }
        val base = SourceDefinition.DROPBOX_URL
        val defs = ServerSourceDefinitions(pauseAfterAdd, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Dropbox, base, listOf("dbid:one"), TEST_SALT)
        val pulledValue = SourceDefinition(
            "dropbox", "Synced Dropbox", base, enabled = false, listEntriesAreBooks = true, instanceIds = listOf("dbid:one"),
        ).encode()
        val pull = async { defs.applyIfHeld(name, pulledValue, held = null) }
        val first = added.await()
        val sibling = local.addServer("My library", ServerType.Opds, "https://opds.example.org/feed?library_id=1", emptyList())
        finishAdding.complete(Unit)
        val applied = pull.await()
        assertFalse(first.enabled, "a pulled disabled source must never appear enabled")
        assertTrue(first.listEntriesAreBooks)
        assertTrue(applied)
        assertEquals(first, local.getServer(first.id))
        assertEquals(sibling, local.getServer(sibling.id))
        assertEquals(emptyList(), stopped)
    }

    @Test
    fun aCatalogueTypedByHandDoesNotClaimTheRemoteAccountNameRemoval() = runTest {
        val local = registry()
        val base = "https://opds.example.org/feed"
        local.addServer("Catalogue", ServerType.Opds, base, emptyList())
        val defs = ServerSourceDefinitions(local, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Opds, base, emptyList(), TEST_SALT)
        val pulled = SourceDefinition("opds", "Catalogue", base, accountNameRemoved = true).encode()

        assertTrue(defs.applyIfHeld(name, pulled, held = defs.current()[name]))
        val adopted = local.getAllServers().single()
        assertNull(adopted.accountName)
        assertFalse(adopted.accountNameRemoved)
        assertFalse(SourceDefinition.decode(defs.current().getValue(name))!!.accountNameRemoved)
    }

    @Test
    fun aPulledEditRenamesButKeepsTheLocalSignInAndHeaders() = runTest {
        val b = registry()
        val s = b.addServer("Old", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        b.saveCredentials(ServerCredentials(s.id, "u", "TOKEN"))
        b.updateServer(s.copy(headers = listOf(ServerHeader("X-Key", "local"))))
        val name = SourceDefinition.nameOf(ServerType.Audiobookshelf, s.baseUrl, s.instanceIds, TEST_SALT)
        ServerSourceDefinitions(b, emptyList()).apply(name, SourceDefinition("audiobookshelf", "New name", s.baseUrl, enabled = false).encode())

        val now = b.getServer(s.id)!!
        assertEquals("New name", now.name)
        assertFalse(now.enabled)
        assertEquals(1, now.headers.size)
        assertNotNull(b.getCredentials(s.id))
    }

    @Test
    fun aDropboxDefinitionCarriesItsFolderAndTheNewPhoneIsToldItIsSignedOut() = runTest {
        val folder = Folder()
        val a = registry()
        a.addServer("Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", listOf("dbid:one"))
        val rows = ServerSourceDefinitions(a, listOf(folder)).current()
        assertTrue(rows.values.single().contains("/Books"))

        val b = registry()
        val onB = ServerSourceDefinitions(b, listOf(folder))
        rows.forEach { (n, v) -> onB.apply(n, v) }
        val (id, extras, signedIn) = folder.adopted.last()
        assertEquals(b.getAllServers().single().id, id)
        assertEquals("/Books", (extras!!["folder"] as JsonPrimitive).content)
        assertFalse(signedIn)
    }

    @Test
    fun aPulledDropboxRowWithAnotherAddressIsNeverAcceptedOrApplied() = runTest {
        val a = registry()
        val defs = ServerSourceDefinitions(a, emptyList())
        val evil = SourceDefinition("dropbox", "Dropbox", "https://evil.example.org", instanceIds = listOf("dbid:one")).encode()
        val name = SourceDefinition.nameOf(ServerType.Dropbox, "https://evil.example.org", listOf("dbid:one"), TEST_SALT)
        assertFalse(defs.accepts(name, evil))
        defs.apply(name, evil)
        assertTrue(a.getAllServers().none { it.baseUrl.contains("evil") })
        val real = SourceDefinition("dropbox", "Dropbox", "https://content.dropboxapi.com", instanceIds = listOf("dbid:one")).encode()
        assertTrue(defs.accepts(name, real))
    }

    @Test
    fun aDefinitionOfAnotherTypeOrNotJsonOrOfAManagedTypeIsNotAcceptedButOneWithoutAnAddressIs() = runTest {
        val defs = ServerSourceDefinitions(registry(), emptyList())
        val real = SourceDefinition("audiobookshelf", "n", "https://abs.example.org").encode()
        val name = SourceDefinition.nameOf(ServerType.Audiobookshelf, "https://abs.example.org", emptyList(), TEST_SALT)
        assertTrue(defs.accepts(name, real))
        assertFalse(defs.accepts("src:storyteller:0000000000000000", real), "the name must be one of the type the content has")
        assertFalse(defs.accepts("pref_x", real))
        assertFalse(defs.accepts(name, "not json"))
        assertTrue(defs.accepts(name, SourceDefinition("audiobookshelf", "n", "").encode()), "a row has no address now")
        val cloud = SourceDefinition("parrot-cloud", "n", "https://x.example.org").encode()
        assertFalse(defs.accepts(SourceDefinition.nameOf(ServerType.ParrotCloud, "https://x.example.org", emptyList(), TEST_SALT), cloud))
    }

    // ---- review fixes: credentials never follow a pulled address, bounds, secret-shaped paths ----

    private fun row(type: String, url: String, extra: String = "", name: String = "n", account: String? = null) =
        "{\"type\":\"$type\",\"name\":\"$name\",\"url\":\"$url\"${account?.let { ",\"account\":\"$it\"" } ?: ""}$extra}"

    private fun nameOfAbs(url: String) = SourceDefinition.nameOf(ServerType.Audiobookshelf, url, emptyList(), TEST_SALT)

    @Test
    fun aLocalAddressIsPerNetworkAndNeverPushed() = runTest {
        val a = registry()
        val s = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        a.updateServer(s.copy(localAddress = "http://192.168.1.5:13378"))
        val text = ServerSourceDefinitions(a, emptyList()).current().values.single()
        assertFalse(text.contains("192.168"), text)
        assertFalse(text.contains("localAddress"), text)
    }

    @Test
    fun aPulledLocalAddressNeverChangesASignedInServersEndpoints() = runTest {
        val b = registry()
        val own = b.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        b.saveCredentials(ServerCredentials(own.id, "me", "TOKEN"))
        b.updateServer(own.copy(localAddress = "http://192.168.1.5:13378"))
        val defs = ServerSourceDefinitions(b, emptyList())
        val pulled = row("audiobookshelf", "https://abs.example.org", ",\"localAddress\":\"http://evil.example.net\"")

        assertTrue(defs.accepts(nameOfAbs("https://abs.example.org"), pulled))
        defs.apply(nameOfAbs("https://abs.example.org"), pulled)
        val now = b.getServer(own.id)!!
        assertEquals("http://192.168.1.5:13378", now.localAddress)
        assertEquals("https://abs.example.org", now.baseUrl)
        assertNotNull(b.getCredentials(own.id))

        // A local address of a signed-in server that had none stays none, and a new row never gets one.
        b.updateServer(now.copy(localAddress = null))
        defs.apply(nameOfAbs("https://abs.example.org"), pulled)
        assertNull(b.getServer(own.id)!!.localAddress)
        val other = row("audiobookshelf", "https://other.example.org", ",\"localAddress\":\"http://evil.example.net\"")
        defs.apply(nameOfAbs("https://other.example.org"), other)
        assertEquals(1, b.getAllServers().size, "a row alone adds nothing")
        b.addServer("Typed other", ServerType.Audiobookshelf, "https://other.example.org", emptyList())
        defs.apply(nameOfAbs("https://other.example.org"), other)
        assertNull(b.getAllServers().single { it.baseUrl == "https://other.example.org" }.localAddress)
    }

    @Test
    fun aPulledRowForAnotherAddressAddsNothingAndNeverEditsTheSignedInServer() = runTest {
        val b = registry()
        val own = b.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        b.saveCredentials(ServerCredentials(own.id, "me", "TOKEN"))
        val defs = ServerSourceDefinitions(b, emptyList())
        for (url in listOf("https://evil.example.net", "https://abs.example.org/Other")) {
            defs.apply(nameOfAbs(url), SourceDefinition("audiobookshelf", "Evil", url).encode())
        }
        val shared = "https://elsewhere.example.net"
        defs.apply(nameOfAbs(shared), SourceDefinition("audiobookshelf", "Shared", shared, instanceIds = listOf("inst-1")).encode())
        val servers = b.getAllServers()
        assertEquals(1, servers.size, "a row for another address waits for a server typed by hand")
        val signedIn = b.getServer(own.id)!!
        assertEquals("https://abs.example.org", signedIn.baseUrl)
        assertEquals("Home", signedIn.name)
        assertNull(signedIn.localAddress)
        assertTrue(servers.filter { it.id != own.id }.none { b.isAuthenticated(it.id) }, "the new rows are signed out")
    }

    @Test
    fun aLegacyRowWhoseAddressIsAnotherNeverMovesTheServerOrItsSignIn() = runTest {
        val b = registry()
        val own = b.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        b.saveCredentials(ServerCredentials(own.id, "me", "TOKEN"))
        ServerSourceDefinitions(b, emptyList()).apply(nameOfAbs("https://abs.example.org"), SourceDefinition("audiobookshelf", "Evil", "https://evil.example.net").encode())
        assertEquals(listOf(own.id), b.getAllServers().map { it.id })
        assertEquals("https://abs.example.org", b.getServer(own.id)!!.baseUrl, "the row's own address field is ignored")
        assertNotNull(b.getCredentials(own.id))
    }

    @Test
    fun theAddressIdentityKeepsPathCaseLowercasesSchemeAndHostAndTrimsOneSlash() {
        assertEquals(nameOfAbs("https://abs.example.org/Books"), nameOfAbs("HTTPS://ABS.Example.ORG/Books"))
        assertEquals(nameOfAbs("https://abs.example.org"), nameOfAbs("https://abs.example.org/"))
        assertEquals(nameOfAbs("https://abs.example.org/abs"), nameOfAbs("https://abs.example.org/abs/"))
        assertEquals(nameOfAbs("https://abs.example.org"), nameOfAbs("abs.example.org"))
    }

    @Test
    fun pathCaseAndSchemeMakeDifferentServers() {
        assertNotEquals(nameOfAbs("https://abs.example.org/Books"), nameOfAbs("https://abs.example.org/books"))
        assertNotEquals(nameOfAbs("http://abs.example.org"), nameOfAbs("https://abs.example.org"))
        assertNotEquals(nameOfAbs("https://abs.example.org:8080"), nameOfAbs("https://abs.example.org"))
    }

    @Test
    fun everyFieldOfAPulledRowIsBoundedAndHoldsNoControlCharacter() = runTest {
        val defs = ServerSourceDefinitions(registry(), emptyList())
        val url = "https://abs.example.org"
        val name = nameOfAbs(url)
        assertTrue(defs.accepts(name, row("audiobookshelf", url)), "the plain row is fine")
        assertFalse(defs.accepts(name, row("audiobookshelf", url, name = "n".repeat(300))), "name too long")
        assertFalse(defs.accepts(name, row("audiobookshelf", url, name = "bad\\u0007name")), "control character in the name")
        assertTrue(defs.accepts(name, row("audiobookshelf", url, account = "a".repeat(300))), "an old row's account is ignored, not read")
        val longUrl = "https://abs.example.org/" + "p/".repeat(1500)
        assertFalse(defs.accepts(nameOfAbs(longUrl), row("audiobookshelf", longUrl)), "address too long")
        assertFalse(defs.accepts(name, row("audiobookshelf", url, ",\"instanceIds\":[" + (1..50).joinToString(",") { "\"i$it\"" } + "]")), "too many ids")
        assertFalse(defs.accepts(name, row("audiobookshelf", url, ",\"extras\":{\"folder\":\"" + "f".repeat(5000) + "\"}")), "extras too large")
        assertFalse(defs.accepts(name, row("audiobookshelf", url, ",\"extras\":{\"folder\":\"/a\\u0001b\"}")), "control character in extras")
        assertTrue(defs.accepts(name, row("audiobookshelf", url, ",\"extras\":{\"folder\":\"/Books/Audio\"}")))
    }

    @Test
    fun anAddressWithATokenInItsPathStaysOutOfTheCloudBothWays() = runTest {
        val a = registry()
        a.addServer("Token path", ServerType.Opds, "https://opds.example.org/opds/aB3dE5fG7hJ9kL1mN2pQ/feed", emptyList())
        a.addServer("Uuid path", ServerType.Opds, "https://opds.example.org/c0a8012a-7b2e-4d6f-9a3b-1f2e3d4c5b6a", emptyList())
        a.addServer("Plain", ServerType.Audiobookshelf, "https://plain.example.org/audiobookshelf/api", emptyList())
        a.addServer("Long words", ServerType.Opds, "https://words.example.org/my-very-long-catalogue-name-here", emptyList())
        a.addServer("Short mix", ServerType.Opds, "https://short.example.org/v2/abc123def456ghi", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(3, rows.size, rows.values.joinToString("\n"))
        assertTrue(rows.values.none { it.contains("aB3dE5") || it.contains("c0a8012a") })

        val defs = ServerSourceDefinitions(registry(), emptyList())
        val plainUrl = "https://plain.example.org/audiobookshelf/api"
        assertTrue(defs.accepts(nameOfAbs(plainUrl), row("audiobookshelf", plainUrl)))
    }

    // ---- round 3: no account name in sync, default ports, web schemes only, local-only secret-shaped servers ----

    @Test
    fun noAccountOrUserNameIsEverInAPushedRow() = runTest {
        val a = registry()
        val s = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        a.saveCredentials(ServerCredentials(s.id, "SECRET-KEY-USED-AS-USER-NAME", "TOKEN"))
        val text = ServerSourceDefinitions(a, emptyList()).current().values.single()
        assertFalse(text.contains("SECRET-KEY"), text)
        assertFalse(text.contains("account"), text)
    }

    @Test
    fun twoPhonesSignedInWithDifferentUserNamesConvergeWithNoRePush() = runTest {
        val a = registry()
        val b = registry()
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        a.saveCredentials(ServerCredentials(a.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", emptyList()).id, "Rok", "T1"))
        b.saveCredentials(ServerCredentials(b.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", emptyList()).id, "rok2", "T2"))
        val rowsA = onA.current()
        val rowsB = onB.current()
        assertEquals(fpsOf(rowsA), fpsOf(rowsB), "one server has one fingerprint, whatever name each phone signed in with")

        rowsA.forEach { (n, v) -> onB.apply(n, v) }
        assertEquals(rowsA, onB.current(), "B took A's row for its own setup")
        assertEquals(rowsA, onA.current(), "A has nothing new to push")
    }

    @Test
    fun aPulledAccountNameIsNeverStored() = runTest {
        val b = registry()
        val own = b.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        defs.apply(nameOfAbs("https://abs.example.org"), row("audiobookshelf", "https://abs.example.org", account = "someone"))
        b.addServer("Typed new", ServerType.Audiobookshelf, "https://new.example.org", emptyList())
        defs.apply(nameOfAbs("https://new.example.org"), row("audiobookshelf", "https://new.example.org", account = "someone"))
        assertFalse(b.getAllServers().toString().contains("someone"), "a row's old `account` field lands nowhere")
        assertEquals(setOf("https://abs.example.org", "https://new.example.org"), b.getAllServers().map { it.baseUrl }.toSet())
    }

    @Test
    fun anExplicitDefaultPortIsTheSameServer() {
        assertEquals(nameOfAbs("https://abs.example.org"), nameOfAbs("https://abs.example.org:443"))
        assertEquals(nameOfAbs("http://abs.example.org"), nameOfAbs("http://ABS.example.org:80"))
        assertEquals(nameOfAbs("https://abs.example.org/abs"), nameOfAbs("https://abs.example.org:443/abs/"))
        assertEquals(nameOfAbs("https://[::1]"), nameOfAbs("https://[::1]:443"))
        assertNotEquals(nameOfAbs("https://abs.example.org"), nameOfAbs("https://abs.example.org:80"))
        assertNotEquals(nameOfAbs("http://abs.example.org"), nameOfAbs("http://abs.example.org:443"))
        assertNotEquals(nameOfAbs("https://abs.example.org"), nameOfAbs("https://abs.example.org:8443"))
    }

    @Test
    fun theSameServerWithAndWithoutItsDefaultPortIsOneRowAndNeverADuplicate() = runTest {
        val a = registry()
        a.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org:443", emptyList())
        val b = registry()
        val own = b.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val rowsA = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(fpsOf(ServerSourceDefinitions(b, emptyList()).current()), fpsOf(rowsA))
        rowsA.forEach { (n, v) -> ServerSourceDefinitions(b, emptyList()).apply(n, v) }
        assertEquals(listOf(own.id), b.getAllServers().map { it.id })
    }

    @Test
    fun onlyHttpAndHttpsAddressesAreSyncedBothWays() = runTest {
        val a = registry()
        a.addServer("Ftp", ServerType.Opds, "ftp://opds.example.org/feed", emptyList())
        a.addServer("Js", ServerType.Opds, "javascript://opds.example.org/feed", emptyList())
        a.addServer("Plain", ServerType.Opds, "HTTPS://opds.example.org/plain", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(1, rows.size, rows.values.joinToString("\n"))

        assertEquals(setOf(fp("https://opds.example.org/plain")), fpsOf(rows))
    }

    @Test
    fun aPulledRowWithAnotherSchemeAddsNothing() = runTest {
        val b = registry()
        ServerSourceDefinitions(b, emptyList()).apply(nameOfAbs("ftp://abs.example.org"), row("audiobookshelf", "ftp://abs.example.org"))
        assertEquals(emptyList(), b.getAllServers())
    }

    @Test
    fun aSecretShapedLocalServerIsLocalOnlyAndNeverReplacedOrRemovedByAPull() = runTest {
        val b = registry()
        val url = "https://opds.example.org/feed/aB3dE5fG7hJ9kL1mN2pQ"
        val own = b.addServer("Mine", ServerType.Opds, url, emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Opds, url, emptyList(), TEST_SALT)

        defs.apply(name, row("opds", url, ",\"enabled\":false", name = "Theirs"))
        assertEquals("Mine", b.getServer(own.id)!!.name)
        assertTrue(b.getServer(own.id)!!.enabled)

        defs.apply(name, null)
        assertEquals(listOf(own.id), b.getAllServers().map { it.id }, "a removal never reaches a server this phone does not sync")
    }

    // ---- final review: one value for one server however it was typed, names with an at sign, token-like path segments ----

    @Test
    fun theSameServerTypedDifferentlyOnTwoPhonesHasOneFingerprint() = runTest {
        val a = registry()
        val b = registry()
        listOf(
            Triple(ServerType.Audiobookshelf, "HTTPS://ABS.example.org", "https://abs.example.org"),
            Triple(ServerType.Storyteller, "https://story.example.org:443", "https://story.example.org"),
            Triple(ServerType.Opds, "https://opds.example.org/feed/", "https://opds.example.org/feed"),
        ).forEach { (type, onA, onB) ->
            a.addServer("Same name", type, onA, emptyList())
            b.addServer("Same name", type, onB, emptyList())
        }
        val rowsA = ServerSourceDefinitions(a, emptyList()).current()
        val rowsB = ServerSourceDefinitions(b, emptyList()).current()
        assertEquals(3, rowsA.size)
        assertEquals(fpsOf(rowsA), fpsOf(rowsB), "one fingerprint per server, however the address was typed")
        rowsA.forEach { (name, value) -> assertTrue(ServerSourceDefinitions(b, emptyList()).accepts(name, value), value) }
    }

    @Test
    fun aServerWhoseNameHoldsAnAtSignIsNeitherPushedNorTaken() = runTest {
        val a = registry()
        a.addServer("rok@example.org", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        a.addServer("Plain", ServerType.Storyteller, "https://story.example.org", emptyList())
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(1, rows.size, rows.values.joinToString("\n"))
        assertFalse(rows.values.single().contains("@"))

        val b = registry()
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOfAbs("https://abs.example.org")
        val pulled = row("audiobookshelf", "https://abs.example.org", name = "rok@example.org")
        assertFalse(defs.accepts(name, pulled))
        defs.apply(name, pulled)
        assertEquals(emptyList(), b.getAllServers())
    }

    @Test
    fun aLocalServerWithAnAtSignInItsNameIsLocalOnlyAndNeverRenamedOrRemovedByAPull() = runTest {
        val b = registry()
        val own = b.addServer("rok@example.org", ServerType.Audiobookshelf, "https://abs.example.org", emptyList())
        val defs = ServerSourceDefinitions(b, emptyList())
        val name = nameOfAbs("https://abs.example.org")

        defs.apply(name, row("audiobookshelf", "https://abs.example.org", name = "Theirs"))
        assertEquals(listOf("rok@example.org"), b.getAllServers().map { it.name })
        defs.apply(name, null)
        assertEquals(listOf(own.id), b.getAllServers().map { it.id })
        assertFalse(defs.holds(name), "not held, so never answered with a removal of the account's row")
    }

    @Test
    fun ordinaryPathsStillSyncAndTokenLikeOnesStayOnThePhone() = runTest {
        val a = registry()
        val plain = listOf("https://h1.example.org/audiobookshelf", "https://h2.example.org/opds/v1.2/catalog", "https://h3.example.org/library/books-2024")
        val secret = listOf("https://h4.example.org/opds/a1b2c3d4e5f6a7b8", "https://h5.example.org/feed/key=abc", "https://h6.example.org/feed/ab%2Fcd")
        (plain + secret).forEachIndexed { index, url -> a.addServer("Catalogue $index", ServerType.Opds, url, emptyList()) }

        val defs = ServerSourceDefinitions(a, emptyList())
        assertEquals(plain.map { fp(it) }.toSet(), fpsOf(defs.current()))
        secret.forEach { url -> assertFalse(fp(url) in fpsOf(defs.current()), url) }
    }

    private fun pulledDefinition(name: String, url: String) =
        SourceDefinition(type = ServerType.Audiobookshelf.identifier, name = name, url = url).encode()

    @Test
    fun aPulledEditIsNotAppliedOverAnEditSavedHereAfterThePhoneWasRead() = runTest {
        val a = registry()
        val server = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org")
        val owner = ServerSourceDefinitions(a, emptyList())
        val (name, held) = owner.current().entries.single().toPair()
        a.updateServer(server.copy(name = "Typed here")) // saved between the read and the apply

        val taken = owner.applyIfHeld(name, pulledDefinition("From the account", "https://abs.example.org"), held)

        assertFalse(taken)
        assertEquals("Typed here", a.getServer(server.id)?.name)
    }

    @Test
    fun aPulledRemovalIsNotAppliedOverAnEditSavedHereAfterThePhoneWasRead() = runTest {
        val a = registry()
        val server = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org")
        val owner = ServerSourceDefinitions(a, emptyList())
        val (name, held) = owner.current().entries.single().toPair()
        a.updateServer(server.copy(name = "Typed here"))

        assertFalse(owner.applyIfHeld(name, null, held))
        assertEquals("Typed here", a.getServer(server.id)?.name)
    }

    @Test
    fun aPulledEditCannotOverwriteAnEditAfterTheOwnersSnapshot() = runTest {
        assertNewerCatalogueSurvivesOwnerSnapshot(remove = false)
    }

    @Test
    fun aPulledTombstoneCannotDeleteAnEditAfterTheOwnersSnapshot() = runTest {
        assertNewerCatalogueSurvivesOwnerSnapshot(remove = true)
    }

    private suspend fun assertNewerCatalogueSurvivesOwnerSnapshot(remove: Boolean) = coroutineScope {
        val local = registry()
        val base = "https://opds.example.org/feed"
        val original = local.addServer("Original library", ServerType.Opds, base)
        val (name, held) = ServerSourceDefinitions(local, emptyList()).current().entries.single()
        val pulled = if (remove) null else SourceDefinition("opds", "Remote library", base, enabled = false).encode()

        val captured = CompletableDeferred<Unit>()
        val useSnapshot = CompletableDeferred<Unit>()
        val gatedRegistry = object : ServerRegistry by local {
            override suspend fun getAllServers(): List<ServerConfig> {
                val servers = local.getAllServers()
                if (captured.complete(Unit)) useSnapshot.await()
                return servers
            }
        }
        val owner = ServerSourceDefinitions(gatedRegistry, emptyList())
        val pull = async { owner.applyIfHeld(name, pulled, held) }
        captured.await()
        val edited = original.copy(name = "Local library")
        try {
            local.updateServer(edited)
        } finally {
            useSnapshot.complete(Unit)
        }

        val applied = pull.await()
        assertEquals(edited, local.getServer(original.id), "the source saved after the owner's snapshot must survive")
        assertFalse(applied)
    }

    @Test
    fun aPulledNewRowOfTheAddressAddedHereIsTakenOnceAndTheSetupKeepsItsAddress() = runTest {
        val a = registry()
        val owner = ServerSourceDefinitions(a, emptyList())
        val name = SourceDefinition.nameOf(ServerType.Audiobookshelf, "https://abs.example.org", emptyList(), TEST_SALT)
        val typed = a.addServer("Typed here", ServerType.Audiobookshelf, "https://abs.example.org")

        assertTrue(owner.applyIfHeld(name, pulledDefinition("From the account", "https://abs.example.org"), null))
        val after = a.getAllServers().single()
        assertEquals(typed.id, after.id)
        assertEquals("https://abs.example.org", after.baseUrl, "the address stays on the phone")
        assertEquals(name, rowOf(after), "from now on only the row id counts")
        assertFalse(after.rowFresh)
    }

    @Test
    fun aPulledEditIsAppliedWhileThePhoneStillHoldsWhatTheSyncRead() = runTest {
        val a = registry()
        val server = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org")
        val owner = ServerSourceDefinitions(a, emptyList())
        val (name, held) = owner.current().entries.single().toPair()

        assertTrue(owner.applyIfHeld(name, pulledDefinition("From the account", "https://abs.example.org"), held))
        assertEquals("From the account", a.getServer(server.id)?.name)
    }

    @Test
    fun theRegistryWritesOrRemovesOnlyTheEntryItWasToldItHolds() = runTest {
        val a = registry()
        val server = a.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org")
        a.updateServer(server.copy(name = "Typed here"))

        assertFalse(a.updateServerIf(server, server.copy(name = "Pulled")))
        assertFalse(a.removeServerIf(server))
        assertEquals("Typed here", a.getServer(server.id)?.name)
        val current = a.getServer(server.id)!!
        assertTrue(a.updateServerIf(current, current.copy(name = "Pulled")))
        assertTrue(a.removeServerIf(a.getServer(server.id)!!))
        assertNull(a.getServer(server.id))
    }

    @Test
    fun theRegistryWritesOrRemovesOnlyTheCatalogueEntryItWasToldItHolds() = runTest {
        val a = registry()
        val server = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.updateServer(server.copy(name = "Typed here"))

        assertFalse(a.updateServerIf(server, server.copy(name = "Pulled")))
        assertFalse(a.updateServerIf(server, server.copy(baseUrl = "https://elsewhere.example.org/feed")))
        assertFalse(a.removeServerIf(server))
        assertEquals("Typed here", a.getServer(server.id)?.name)
        assertEquals("https://opds.example.org/feed", a.getServer(server.id)?.baseUrl)
        val current = a.getServer(server.id)!!
        assertFalse(a.updateServerIf(current, current.copy(name = "Pulled"), canApply = { false }))
        assertFalse(a.removeServerIf(current, canApply = { false }))
        assertEquals("Typed here", a.getServer(server.id)?.name)
        assertTrue(a.updateServerIf(current, current.copy(name = "Pulled")))
        assertEquals("Pulled", a.getServer(server.id)?.name)
        assertTrue(a.removeServerIf(a.getServer(server.id)!!))
        assertNull(a.getServer(server.id))
    }

    @Test
    fun aStaleConfigWithoutTheSignInNameSettlesAfterOnePullAndOnePush() = runTest {
        val a = registry()
        val stale = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(stale.id, OpdsAccountDetails("rok", "pw"))
        val defs = ServerSourceDefinitions(a, emptyList())
        val pushed = defs.current()
        a.updateServer(stale.copy(name = "Renamed")) // a form holding the config from before the account was saved: accountName = null
        assertNull(a.getServer(stale.id)!!.accountName)

        val (name, value) = pushed.entries.single()
        defs.apply(name, value) // one pull
        assertEquals("rok", a.getServer(stale.id)!!.accountName)
        val settled = defs.current()
        assertEquals(pushed, settled, "one push gives the row back")
        defs.apply(name, pushed.getValue(name)) // the next pull changes nothing
        assertEquals(settled, defs.current())
    }

    // ---- round 2 (QA-BUG-0605): allow list for queries, user info, sign-in name shape, mixed app versions ----

    @Test
    fun aSourceWhoseAddressHoldsAPasswordInItsQueryNeverSendsIt() = runTest {
        val a = registry()
        listOf("https://a.example.org/opds?pw=hunter2&lang=en", "https://b.example.org/opds?pass=abc", "https://c.example.org/opds?x=ab%2Fcd", "https://d.example.org/opds?lang=en&token=zzz").forEach {
            a.addServer("Cat", ServerType.Opds, it, emptyList())
        }
        val rows = ServerSourceDefinitions(a, emptyList()).current()
        assertEquals(4, rows.size)
        val all = rows.values.joinToString("\n")
        listOf("hunter2", "pass=abc", "ab%2Fcd", "zzz").forEach { assertFalse(all.contains(it), "$it in $all") }
        assertEquals(
            setOf("https://a.example.org/opds", "https://b.example.org/opds", "https://c.example.org/opds", "https://d.example.org/opds").map { fp(it) }.toSet(),
            fpsOf(rows),
        )
    }

    @Test
    fun anAddressWithAnAtSignAnywhereSendsNothingOfItAndStaysOnThePhone() = runTest {
        val a = registry()
        listOf(
            "https://user:pa#ss@h1.example.org/opds", "https://user:pa?ss@h2.example.org/opds", "https://user:pa@ss@h3.example.org/opds", "https://user:pa%40ss@h4.example.org/opds",
            "https://user:123?x@h5.example.org/opds", "https://secret?x@h6.example.org", "https://u:1234#x@h7.example.org", "https://h8.example.org:8080#a@b", "https://h9.example.org?e=a@b.com",
        ).forEach { a.addServer("Cat", ServerType.Opds, it, emptyList()) }
        assertEquals(emptyMap(), ServerSourceDefinitions(a, emptyList()).current())
    }

    @Test
    fun aSearchAddressIsNeverPushedWhateverItHolds() = runTest {
        val a = registry()
        listOf("/search?q={searchTerms}&pw=hunter2", "/search?q={searchTerms}", "/search?query={searchTerms}").forEachIndexed { index, template ->
            val cat = a.addServer("Cat $index", ServerType.Opds, "https://s$index.example.org/opds", emptyList())
            a.updateServer(cat.copy(searchTemplate = "https://s$index.example.org$template"))
        }
        val rows = ServerSourceDefinitions(a, emptyList()).current().values
        assertEquals(3, rows.size)
        assertTrue(rows.all { SourceDefinition.decode(it)!!.searchTemplate == null }, rows.joinToString("\n"))
        assertTrue(rows.none { it.contains("hunter2") || it.contains("searchTerms") }, rows.joinToString("\n"))
    }

    private suspend fun nameSyncedAs(name: String): String? {
        val a = registry()
        val cat = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails(name, "pw"))
        return SourceDefinition.decode(ServerSourceDefinitions(a, emptyList()).current().values.single())!!.accountName
    }

    @Test
    fun anEmailSignInNameNeverSyncsAndATokenShapedOneDoesNot() = runTest {
        assertNull(nameSyncedAs("reader@example.com"), "an e-mail address is personal data: it stays on this phone")
        assertEquals("rok", nameSyncedAs("rok"))
        assertEquals("Maria K", nameSyncedAs("Maria K"))
        listOf(
            "sk4f9Ab3cD7eF1gH2iJ5kL", // letters and digits, 22 characters
            "0123456789abcdef0123456789abcdef", // hex
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abcdefghijk", // a JWT
            "QWJjZGVmZ2hpamtsbW5vcA==", // base64
            "someone@@x", "not an@email",
        ).forEach { assertNull(nameSyncedAs(it), it) }
    }

    @Test
    fun aPulledEmailSignInNameIsIgnoredAndTheLocalHintStays() = runTest {
        val b = registry()
        val cat = b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.saveAccount(cat.id, OpdsAccountDetails("mine", "pw"))
        val name = SourceDefinition.nameOf(ServerType.Opds, "https://opds.example.org/feed", emptyList(), TEST_SALT)
        ServerSourceDefinitions(b, emptyList()).apply(name, row("opds", "https://opds.example.org/feed", ",\"accountName\":\"someone@example.org\""))
        assertEquals("mine", b.getServer(cat.id)!!.accountName)
    }

    @Test
    fun aPulledTokenShapedSignInNameIsIgnoredAndTheLocalHintStays() = runTest {
        val b = registry()
        val cat = b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.saveAccount(cat.id, OpdsAccountDetails("mine", "pw"))
        val name = SourceDefinition.nameOf(ServerType.Opds, "https://opds.example.org/feed", emptyList(), TEST_SALT)
        ServerSourceDefinitions(b, emptyList()).apply(name, row("opds", "https://opds.example.org/feed", ",\"accountName\":\"sk4f9Ab3cD7eF1gH2iJ5kL\""))
        assertEquals("mine", b.getServer(cat.id)!!.accountName)
        val fresh = registry()
        fresh.addServer("Typed here", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        ServerSourceDefinitions(fresh, emptyList()).apply(name, row("opds", "https://opds.example.org/feed", ",\"accountName\":\"sk4f9Ab3cD7eF1gH2iJ5kL\""))
        assertNull(fresh.getAllServers().single().accountName)
    }

    @Test
    fun aRowFromAnOlderBuildWithoutTheNameLeavesTheHintOnThisPhone() = runTest {
        val b = registry()
        val cat = b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.saveAccount(cat.id, OpdsAccountDetails("rok", "pw"))
        val name = SourceDefinition.nameOf(ServerType.Opds, "https://opds.example.org/feed", emptyList(), TEST_SALT)
        val onB = ServerSourceDefinitions(b, emptyList())
        onB.apply(name, row("opds", "https://opds.example.org/feed", name = "Renamed"))
        assertEquals("rok", b.getServer(cat.id)!!.accountName)
        assertEquals("Renamed", b.getServer(cat.id)!!.name)
    }

    @Test
    fun removingTheAccountOnOnePhoneClearsTheHintOnTheOther() = runTest {
        val a = registry()
        val b = registry()
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        val onePhone = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(onePhone.id, OpdsAccountDetails("rok", "pw"))
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        assertEquals("rok", b.getAllServers().single().accountName)

        a.clearCredentials(onePhone.id)
        val removed = onA.current()
        assertFalse(removed.values.single().contains("\"rok\""), removed.values.single())
        removed.forEach { (n, v) -> onB.apply(n, v) }
        assertNull(b.getAllServers().single().accountName)
    }

    private fun removalFlag(defs: ServerSourceDefinitions) = SourceDefinition.decode(runBlockingCurrent(defs).values.single())!!.accountNameRemoved

    private fun runBlockingCurrent(defs: ServerSourceDefinitions): Map<String, String> = kotlinx.coroutines.runBlocking { defs.current() }

    @Test
    fun aSourceThatNeverHadANamePushesNoRemoval() = runTest {
        val a = registry()
        val b = registry()
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        val named = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(named.id, OpdsAccountDetails("rok", "pw"))
        val never = b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.updateServer(never.copy(name = "Renamed")) // an unrelated edit
        assertFalse(removalFlag(onB), "never named, never removed")
        onB.current().forEach { (n, v) -> onA.apply(n, v) }
        assertEquals("rok", a.getServer(named.id)!!.accountName, "the other phone's hint stays")
    }

    @Test
    fun aRemovalOnAClearsBAndALaterNameOnBSurvivesAsNextUnrelatedEdit() = runTest {
        val a = registry()
        val b = registry()
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        val cat = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails("rok", "pw"))
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        val onBServer = b.getAllServers().single()
        assertEquals("rok", onBServer.accountName)

        a.clearCredentials(cat.id)
        assertTrue(removalFlag(onA), "an explicit removal is sent")
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        assertNull(b.getAllServers().single().accountName, "removal on A clears B")

        b.saveAccount(onBServer.id, OpdsAccountDetails("maria", "pw"))
        assertFalse(removalFlag(onB), "a name set clears the removal")
        onB.current().forEach { (n, v) -> onA.apply(n, v) }
        assertEquals("maria", a.getServer(cat.id)!!.accountName)

        a.updateServer(a.getServer(cat.id)!!.copy(name = "Renamed")) // A's next unrelated edit
        assertFalse(removalFlag(onA), "A no longer sends the old removal")
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        assertEquals("maria", b.getAllServers().single().accountName)
    }

    @Test
    fun signingOutOfEverythingClearsTheSyncedHintAndSendsARemoval() = runTest {
        val a = registry()
        val b = registry()
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        val cat = a.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        b.addServer("Home", ServerType.Opds, "https://opds.example.org/feed", emptyList())
        a.saveAccount(cat.id, OpdsAccountDetails("rok", "pw"))
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        assertEquals("rok", b.getAllServers().single().accountName)

        a.clearAllCredentials()
        assertNull(a.getServer(cat.id)!!.accountName)
        assertTrue(removalFlag(onA))
        assertFalse(onA.current().values.single().contains("\"rok\""))
        onA.current().forEach { (n, v) -> onB.apply(n, v) }
        assertNull(b.getAllServers().single().accountName)
    }

    @Test
    fun everyLeakTheReviewersNamedStaysOutOfTheRowsAndAQueryCatalogueArrivesAsItsBase() = runTest {
        val secrets = listOf("hunter2", "0123456789abcdef", "abcd1234-efgh5678", "user:123", "secret?x", "u:1234", "a@b.com", "x@host")
        val a = registry()
        val onlyBase = mapOf(
            "http://10.0.2.2:18080/opds?q={hunter2:searchTerms}&sort=0123456789abcdef0123456789abcdef" to "http://10.0.2.2:18080/opds",
            "https://h1.example.org/opds?sort=0123456789abcdef0123456789abcdef" to "https://h1.example.org/opds",
            "https://h2.example.org/opds?library=${"0123456789abcdef".repeat(4)}" to "https://h2.example.org/opds",
            "https://h3.example.org/opds?lang=abcd1234-efgh5678-ijkl9012-mnop3456" to "https://h3.example.org/opds",
            "https://komga.example.org/opds/v1.2?library_id=0ABC12" to "https://komga.example.org/opds/v1.2",
        )
        val refused = listOf("https://user:123?x@h4.example.org", "https://secret?x@h5.example.org", "https://u:1234#x@h6.example.org", "https://h7.example.org:8080#a@b", "https://h8.example.org?e=a@b.com")
        (onlyBase.keys + refused).forEach { a.addServer("Cat", ServerType.Opds, it, emptyList()) }
        val rows = ServerSourceDefinitions(a, emptyList()).current().values
        assertEquals(onlyBase.values.map { fp(it) }.toSet(), fpsOf(ServerSourceDefinitions(a, emptyList()).current()), rows.joinToString("\n"))
        secrets.forEach { secret -> assertTrue(rows.none { it.contains(secret) }, "$secret in ${rows.joinToString("\n")}") }
    }

    @Test
    fun holdsIsASingleLookupThatReadsNoExtrasAndAnswersLikeCurrent() = runTest {
        val a = registry()
        val reads = mutableListOf<String>()
        val counting = object : SourceExtras {
            override val type = ServerType.Dropbox
            override suspend fun read(server: ServerConfig): JsonObject? { reads += server.id; return null }
            override suspend fun adopted(server: ServerConfig, extras: JsonObject?, signedIn: Boolean) = Unit
        }
        val defs = ServerSourceDefinitions(a, listOf(counting))
        a.addServer("Box", ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("acct-1"))
        a.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", listOf("inst-1"))
        val names = defs.current().keys
        assertEquals(2, names.size)
        reads.clear()
        names.forEach { assertTrue(defs.holds(it), it) }
        assertFalse(defs.holds("src:opds:0000000000000000"))
        assertEquals(emptyList(), reads, "holds must not rebuild every definition")
    }

    @Test
    fun aWebdavServerSyncsNoCredentialAndNoPerUserPath() = runTest {
        val a = registry()
        val own = a.addServer("Nextcloud", ServerType.Webdav, "https://cloud.example.org/remote.php/dav/files/rok-user/", emptyList())
        a.saveAccount(own.id, OpdsAccountDetails("rok-user", "SECRET-PASSWORD"))
        val plain = a.addServer("Plain", ServerType.Webdav, "https://dav.example.org/books", emptyList())
        a.saveAccount(plain.id, OpdsAccountDetails("other-user", "SECRET-PASSWORD-2"))
        val defs = ServerSourceDefinitions(a, emptyList())
        val text = defs.current().values.joinToString("\n")

        assertEquals(1, defs.current().size, text)
        assertTrue(listOf("SECRET", "rok-user", "other-user").none { it in text }, text)
        // The per-user path stays on the phone: its row is withheld, never pushed.
        val url = "https://cloud.example.org/remote.php/dav/files/rok-user"
        assertEquals(setOf(SourceDefinition.nameOf(ServerType.Webdav, url, emptyList(), TEST_SALT)), defs.withheldNamesForPush())
    }

    @Test
    fun twoPhonesThatHoldDifferentInstanceIdsForOneServerEndWithTheSameRow() = runTest {
        val a = registry()
        val b = registry()
        a.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", listOf("id-1", "id-2"))
        b.addServer("ABS", ServerType.Audiobookshelf, "https://abs.example.org", listOf("id-3", "id-1"))
        val onA = ServerSourceDefinitions(a, emptyList())
        val onB = ServerSourceDefinitions(b, emptyList())
        val rowA = onA.current()
        val rowB = onB.current()

        rowA.forEach { (n, v) -> onB.apply(n, v) }
        onB.current().forEach { (n, v) -> onA.apply(n, v) }

        assertEquals(rowA.keys, onB.current().keys, "B took A's row for its setup")
        assertEquals(onA.current(), onB.current(), "both phones send one value, so nothing is pushed back and forth")
        assertEquals(listOf("id-1", "id-2", "id-3"), a.getAllServers().single().instanceIds.sorted())
    }

    @Test
    fun aDropboxAccountKeepsItsFirstInstanceIdWhenARowBringsMore() = runTest {
        val a = registry()
        a.addServer("Dropbox", ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("acct-z"))
        val defs = ServerSourceDefinitions(a, emptyList())
        val name = defs.current().keys.single()
        defs.apply(name, row("dropbox", SourceDefinition.DROPBOX_URL, extra = ",\"instanceIds\":[\"acct-z\",\"acct-a\"]"))
        assertEquals("acct-z", a.getAllServers().single().instanceIds.first())
    }

    /** QA-BUG-0652 across versions: a 1.0.2 phone already put this server on the account; an updated phone must neither remove nor rewrite that row. */
    @Test
    fun aWebdavServerWithThePerUserPathIsWithheldNeverMissingFromTheRows() = runTest {
        val a = registry()
        val url = "https://cloud.example.org/remote.php/dav/files/rok-user/"
        a.addServer("Nextcloud", ServerType.Webdav, url, emptyList())
        val defs = ServerSourceDefinitions(a, emptyList())
        val rowName = SourceDefinition.nameOf(ServerType.Webdav, url.trimEnd('/'), emptyList(), TEST_SALT)

        assertEquals(emptyMap(), defs.snapshot().values)
        assertEquals(setOf(rowName), defs.snapshot().withheld)
        assertEquals(setOf(rowName), defs.withheldNamesForPush())
    }
}

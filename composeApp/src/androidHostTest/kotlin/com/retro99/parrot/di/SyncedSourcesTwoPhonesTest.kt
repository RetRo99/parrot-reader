package com.retro99.parrot.di

import com.retro99.auth.domain.usecase.CheckAuthStateUseCase
import com.retro99.base.server.ServerType
import com.retro99.catalogue.domain.CatalogueAcquisitionManager
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.favorites.FavoritesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.data.tts.SpeechEndpointDefinitions
import com.retro99.reader.data.tts.SpeechEndpointStore
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.kosync.KosyncBookLocator
import com.retro99.server.kosync.KosyncProgressSyncAdapter
import com.retro99.server.parrotcloud.ParrotCloudSyncAdapter
import com.retro99.server.parrotcloud.prefs.AppPreferenceSync
import com.retro99.server.parrotcloud.prefs.AppPreferenceSyncPolicy
import com.retro99.sync.data.SyncExecutionContext
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncChange
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.sync.domain.SyncRequest
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * QA-BUG-0614 and -12 in the app's own graph, twice (two phones of one account) against one stand-in Parrot Cloud: the real
 * sync pass (pull, note, reconcile, push, pull) with the real registry, catalogue sessions, download queue and SQLite file. Only the
 * transport to the server is played by the test. Each pass runs as the app runs it: inside the profile's database session, and the
 * owners get their rows after it ([Phone.settle]), outside the session.
 */
class SyncedSourcesTwoPhonesTest {

    @Test
    fun `an ambiguous catalogue ignores pulled changes without echoing the row`() = twoPhones { cloud, a, b ->
        val base = "https://opds.example.org/feed"
        val remote = a.registry.addServer("First library", ServerType.Opds, base, emptyList())
        suspend fun Phone.sync() {
            assertTrue(settle())
            assertNotNull(pass())
            assertTrue(settle())
        }
        repeat(2) { a.sync() }
        repeat(2) { b.sync() }
        val syncedRow = cloud.values("src:").entries.single()
        assertFalse(syncedRow.value.contains("library_id"))
        val originalWrites = cloud.writes("src:")

        val first = b.registry.getAllServers().single { it.type == ServerType.Opds }.copy(baseUrl = "$base?library_id=1")
        b.registry.updateServer(first)
        val second = b.registry.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        suspend fun localCatalogues() = b.registry.getAllServers().filter { it.type == ServerType.Opds }.toSet()
        assertEquals(setOf(first, second), localCatalogues(), "both local query variants exist before the pull")
        b.sync()
        assertEquals(originalWrites, cloud.writes("src:"), "a second local query must not overwrite or remove the cloud row")

        a.registry.updateServer(remote.copy(name = "Renamed remotely"))
        a.sync()
        b.sync()
        b.sync()
        assertEquals(setOf(first, second), localCatalogues(), "a remote edit must not target either local query")
        assertEquals(originalWrites + "added", cloud.writes("src:"), "B must not echo its version of an ambiguous edit")

        a.registry.removeServer(remote.id)
        a.sync()
        b.sync()
        b.sync()
        assertEquals(setOf(first, second), localCatalogues(), "a remote tombstone must not target either local query")
        assertEquals(originalWrites + listOf("added", "removed"), cloud.writes("src:"), "B must not revive the row after accepting its tombstone")
        assertEquals(emptyMap(), cloud.values("src:"))

        b.registry.removeServer(second.id)
        b.sync()
        a.sync()
        assertEquals(setOf(first), localCatalogues(), "an explicit local choice restores the single definition")
        assertEquals(originalWrites + listOf("added", "removed", "added"), cloud.writes("src:"))
        val restored = cloud.values("src:").values.single()
        assertEquals(syncedRow.value, restored, "the remaining source can sync again with its query removed")
    }

    @Test
    fun `a queued source edit cannot leave after a query sibling is added`() =
        queuedSourceEditWithSibling(SiblingArrival.BeforePass)

    @Test
    fun `a queued source edit cannot leave when a sibling joins after initial preflight`() =
        queuedSourceEditWithSibling(SiblingArrival.DuringPull)

    @Test
    fun `a queued source edit cannot leave when a sibling joins after dispatch is recorded`() =
        queuedSourceEditWithSibling(SiblingArrival.AfterDispatch)

    @Test
    fun `a sibling joining at the pending lookup preserves the newest pulled source row`() =
        queuedSourceEditWithSibling(SiblingArrival.AfterPullPendingRead)

    private enum class SiblingArrival { BeforePass, DuringPull, AfterPullPendingRead, AfterDispatch }

    private fun queuedSourceEditWithSibling(arrival: SiblingArrival) = twoPhones(
        instrumentSecondOutbox = arrival == SiblingArrival.AfterDispatch || arrival == SiblingArrival.AfterPullPendingRead,
    ) { cloud, a, b ->
        val simultaneousRemoteEdit = arrival == SiblingArrival.DuringPull || arrival == SiblingArrival.AfterPullPendingRead
        val base = "https://opds.example.org/offline"
        val first = b.registry.addServer("First library", ServerType.Opds, "$base?library_id=1", emptyList())
        assertNotNull(b.pass(), "B receives the initial cloud state")
        assertTrue(b.settle())
        assertNotNull(b.pass(), "the single catalogue syncs before the offline edit")
        assertTrue(b.settle())
        val initial = cloud.values("src:").entries.single()
        val originalWrites = cloud.writes("src:")
        b.registry.updateServer(first.copy(name = "Changed offline"))
        b.preferences.putString(b.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-b"}""")
        assertTrue(b.settle(), "queue edits without making a network pass")
        suspend fun sourceMutations() = b.koin.get<SyncOutboxDatabase>().getPendingIncludingUnassigned(ACCOUNT)
            .filter { it.entityId == AppPreferenceSyncPolicy.rowKey(initial.key) }
        val pending = sourceMutations().single()
        assertTrue(pending.payload.contains("Changed offline"), "the source change is in the real durable outbox")
        assertEquals(originalWrites, cloud.writes("src:"))

        if (simultaneousRemoteEdit) {
            assertNotNull(a.pass())
            assertTrue(a.settle())
            val onA = a.registry.getAllServers().single { it.type == ServerType.Opds }
            a.registry.updateServer(onA.copy(name = "Latest from A"))
            assertTrue(a.settle())
            assertNotNull(a.pass(), "A writes a newer canonical row while B is offline")
        }
        val latestRemote = cloud.values("src:").getValue(initial.key)
        val latestRevision = cloud.revisionOf(initial.key)
        val writesBeforeB = cloud.writes("src:")
        if (simultaneousRemoteEdit) {
            assertTrue(latestRemote.contains("Latest from A"))
            assertEquals(originalWrites + "added", writesBeforeB)
        }

        suspend fun addSibling() = b.registry.addServer("Second library", ServerType.Opds, "$base?library_id=2", emptyList())
        val second = if (arrival != SiblingArrival.BeforePass) {
            // A UI action comes from outside the database session of the pass already in flight.
            val outsidePass = CoroutineScope(Dispatchers.Default)
            val added = CompletableDeferred<ServerConfig>()
            try {
                val addOnOtherCoroutine: suspend () -> Unit = { added.complete(outsidePass.async { addSibling() }.await()) }
                when (arrival) {
                    SiblingArrival.DuringPull -> cloud.duringPull = addOnOtherCoroutine
                    SiblingArrival.AfterPullPendingRead -> cloud.duringPull = {
                        b.afterReadingPending = { rows ->
                            if (rows.any { it.mutationId == pending.mutationId }) {
                                b.afterReadingPending = null
                                addOnOtherCoroutine()
                            }
                        }
                    }
                    SiblingArrival.AfterDispatch -> b.afterMarked = { id ->
                        if (id == pending.mutationId) {
                            b.afterMarked = null
                            addOnOtherCoroutine()
                        }
                    }
                    SiblingArrival.BeforePass -> error("The earlier sibling is added outside the pass")
                }
                assertNotNull(b.pass())
                assertTrue(added.isCompleted, "the local add ran inside the expected part of B's pass")
                added.await()
            } finally {
                outsidePass.cancel()
            }
        } else {
            addSibling()
        }
        assertTrue(b.settle())
        repeat(2) {
            assertNotNull(b.pass())
            assertTrue(b.settle())
        }
        assertEquals(writesBeforeB, cloud.writes("src:"), "the old queued mutation must not cross the collision")
        assertEquals(latestRemote, cloud.values("src:").getValue(initial.key))
        if (simultaneousRemoteEdit) {
            val localSnapshot = b.koin.get<ReaderSettingsDatabase>().getAll()
                .single { it.key == AppPreferenceSyncPolicy.rowKey(initial.key) }
            assertEquals(latestRevision, localSnapshot.remoteRevision, "the current pulled revision must survive the in-flight collision")
            assertEquals(initial.key to latestRemote, AppPreferenceSyncPolicy.decodeRow(localSnapshot.value))
            assertEquals(null, localSnapshot.deletedAt)
        }
        assertEquals(listOf("added"), cloud.writes("ask:service"), "the unrelated queued preference must still send")
        assertTrue(sourceMutations().isEmpty(), "the discarded source mutation must not be backfilled")
        assertEquals("Changed offline", b.registry.getServer(first.id)?.name)
        assertEquals(second, b.registry.getServer(second.id))

        b.registry.removeServer(second.id)
        assertTrue(b.settle())
        assertEquals(latestRevision, sourceMutations().single().baseRevision, "the explicit choice is based on the newest remote write")
        repeat(2) { assertNotNull(b.pass()); assertTrue(b.settle()) }
        assertNotNull(a.pass())
        assertTrue(a.settle())
        assertEquals(writesBeforeB + "added", cloud.writes("src:"))
        assertEquals("Changed offline", a.registry.getAllServers().single { it.type == ServerType.Opds }.name)
    }

    @Test
    fun `retiring one ambiguous row cannot hide another row that becomes ambiguous`() =
        twoPhones(instrumentSecondSettings = true) { cloud, a, b ->
            val base = "https://opds.example.org"
            val names = listOf("first", "second")
            val local = names.map { name ->
                b.registry.addServer(name, ServerType.Opds, "$base/$name?filter=1", emptyList())
            }
            fun rowName(name: String) = SourceDefinition.nameOf(ServerType.Opds, "$base/$name", emptyList())
            fun rowKey(name: String) = AppPreferenceSyncPolicy.rowKey(rowName(name))
            suspend fun Phone.sync() {
                assertNotNull(pass())
                assertTrue(settle())
            }
            repeat(2) { b.sync() }
            a.sync()
            assertEquals(names.toSet(), a.registry.getAllServers().filter { it.type == ServerType.Opds }.map { it.name }.toSet())
            local.forEach { b.registry.updateServer(it.copy(name = "Offline " + it.name)) }
            assertTrue(b.settle())
            val pending = b.koin.get<SyncOutboxDatabase>().getPendingIncludingUnassigned(ACCOUNT)
            assertEquals(names.map(::rowKey).toSet(), pending.filter { it.payload.contains("Offline ") }.map { it.entityId }.toSet())

            for (source in a.registry.getAllServers().filter { it.type == ServerType.Opds }) {
                a.registry.updateServer(source.copy(name = "Newest " + source.name))
            }
            assertTrue(a.settle())
            a.sync()
            val canonical = cloud.values("src:")
            val latest = names.associateWith { cloud.revisionOf(rowName(it)) }
            assertTrue(canonical.getValue(rowName("second")).contains("Newest second"))
            val before = cloud.writes("src:")

            val outsidePass = CoroutineScope(Dispatchers.Default)
            val secondSibling = CompletableDeferred<ServerConfig>()
            suspend fun addSibling(name: String) =
                outsidePass.async { b.registry.addServer("Sibling $name", ServerType.Opds, "$base/$name?filter=2", emptyList()) }.await()
            try {
                cloud.duringPull = {
                    addSibling("first")
                    b.afterDiscardingSettings = { retired ->
                        if (retired.any { it.entityId == rowKey("first") }) {
                            b.afterDiscardingSettings = null
                            secondSibling.complete(addSibling("second"))
                        }
                    }
                }
                b.sync()
                assertTrue(secondSibling.isCompleted, "the second sibling joined after the first SQL retirement")
                val sibling = secondSibling.await()
                assertEquals(sibling, b.registry.getServer(sibling.id))
            } finally {
                outsidePass.cancel()
            }

            val stored = b.koin.get<ReaderSettingsDatabase>().getAll().associateBy { it.key }
            for (name in names) {
                val row = stored.getValue(rowKey(name))
                assertEquals(latest.getValue(name), row.remoteRevision, "the pulled revision for $name must survive")
                assertEquals(rowName(name) to canonical.getValue(rowName(name)), AppPreferenceSyncPolicy.decodeRow(row.value))
                assertEquals(null, row.deletedAt)
            }
            local.forEach { assertEquals("Offline " + it.name, b.registry.getServer(it.id)?.name) }
            assertEquals(before, cloud.writes("src:"))
        }

    @Test
    fun `speech endpoint is in the sync graph and two phones sync without keys with later writes winning`() = twoPhones { cloud, a, b ->
        assertTrue(a.koin.getAll<SyncedDefinitions>().any { it::class == SpeechEndpointDefinitions::class }, "SpeechEndpointDefinitions is missing from Koin SyncedDefinitions")
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val first = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(first)
        suspend fun rounds() = repeat(2) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }
        rounds()

        val pushed = cloud.values("tts:endpoint").getValue("tts:endpoint")
        assertEquals(setOf("baseUrl", "model", "voice", "kind"), Json.parseToJsonElement(pushed).jsonObject.keys)
        assertFalse("key-on-a" in pushed)
        assertEquals(first.copy(apiKey = ""), onB.current())

        onB.save(first.copy(apiKey = "key-on-b"))
        val later = SpeechEndpointConfig("https://new-tts.example.org/v1", "tts-1", "nova", "new-key-on-a")
        onA.save(later, keyTyped = true)
        rounds()
        assertEquals(later.copy(apiKey = ""), onB.current(), "a changed address drops the key on B")
        assertEquals(later, onA.current(), "A keeps its own key")
        val latest = onB.current().copy(model = "tts-2", voice = "alloy", apiKey = "new-key-on-b")
        onB.save(latest, keyTyped = true)
        rounds()
        assertEquals(latest.copy(apiKey = "new-key-on-a"), onA.current(), "the later model and voice win while A keeps its local key")
        assertEquals(latest, onB.current())
        assertFalse("key" in cloud.values("tts:endpoint").getValue("tts:endpoint"))
    }

    @Test
    fun `what one phone removes leaves the other phone and is never pushed back`() = twoPhones { cloud, a, b ->
        // Given: phone A sets everything up, phone B takes it.
        val catalogue = a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        val library = a.registry.addServer("Home", ServerType.Audiobookshelf, "http://abs.example.org:13378", emptyList())
        a.preferences.putString(a.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-a"}""")
        listOf(a, b).forEach { it.koin.get<LibraryBooksDatabase>().upsertLibraryBook(LibraryBookEntity(BOOK, "A book", addedAt = "2026-01-01", remoteRevision = 3)) }
        a.koin.get<FavoritesDatabase>().addFavorite(BOOK)
        a.settle()
        val cancelled = mutableListOf<String>()
        suspend fun round(name: String) = listOf(a, b).forEach { phone ->
            if (phone.pass() == null) cancelled += "$name ${phone.name}"
            phone.settle()
        }
        round("setup 1")
        round("setup 2")
        assertEquals("catalogues [Project Gutenberg], libraries [Home], ask true, favorites [$BOOK]", b.holds(), "phone B after the first passes")

        // When: A removes all four, and both phones sync a few times.
        a.registry.removeServer(catalogue.id)
        a.registry.removeServer(library.id)
        a.preferences.remove(a.askKey)
        a.koin.get<FavoritesDatabase>().removeFavorite(BOOK)
        a.settle()
        repeat(3) { round("after the removal ${it + 1}") }

        // Then: gone on both, and the account saw one write and one removal of each row.
        val nothing = "catalogues [], libraries [], ask false, favorites []"
        assertEquals(
            "A: $nothing; B: $nothing; rows: src:opds [added, removed], src:audiobookshelf [added, removed], ask:service [added, removed], " +
                "book: [added, removed]; passes that never ended: []",
            "A: ${a.holds()}; B: ${b.holds()}; rows: " +
                listOf("src:opds", "src:audiobookshelf", "ask:service", "book:").joinToString { "$it ${cloud.writes(it)}" } +
                "; passes that never ended: $cancelled",
        )
    }

    /**
     * QA-BUG-0616 as Parrot_B showed it: a cold start runs the start-up sync pass and the download queue's start-up
     * (CatalogueAcquisitionStartup) at the same moment. The queue takes its lock and waits for the profile's database session, which
     * the pass holds; the pass pulls the removal of a catalogue and, inside the registry's lock, waits for the queue's lock. Neither
     * ends, and the splash's own check (CheckAuthStateUseCase reads the servers) waits for the registry behind them.
     */
    @Test
    fun `a pass that pulls a catalogue removal while the download queue starts up ends and the splash check with it`() = twoPhones { cloud, a, b ->
        val catalogue = a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        a.settle()
        listOf(a, b, a, b).forEach { it.pass(); it.settle() }
        assertEquals("catalogues [Project Gutenberg], libraries [], ask false, favorites []", b.holds(), "phone B took the catalogue")
        a.registry.removeServer(catalogue.id)
        a.settle()
        a.pass()

        // When: B starts cold. Its pass holds the database session (it is pulling) when the queue's start-up and the splash begin.
        val startUp = CoroutineScope(Dispatchers.Default)
        var splash: Deferred<Boolean?>? = null
        cloud.duringPull = {
            startUp.launch(start = CoroutineStart.UNDISPATCHED) { b.koin.get<CatalogueAcquisitionManager>().restoreAfterRestart() }
            splash = startUp.async { delay(2_000); withTimeoutOrNull(3_000) { b.koin.get<CheckAuthStateUseCase>()() } }
            delay(300)
        }
        val passEnded = b.pass() != null
        val splashEnded = splash?.await() != null
        b.settle()
        startUp.cancel()

        assertEquals(
            "the pass ended: true; the splash check ended: true; B: catalogues [], libraries [], ask false, favorites []; rows: [added, removed]",
            "the pass ended: $passEnded; the splash check ended: $splashEnded; B: ${b.holds()}; rows: ${cloud.writes("src:opds")}",
        )
    }

    /**
     * The same two locks with no pull at all: "Remove catalogue" in Settings holds the registry's lock and waits for the database
     * session (the catalogue's saved pages); a pass that runs then holds the session and must not wait for the registry.
     */
    @Test
    fun `a catalogue removed in Settings while a pass runs does not stop the pass`() = twoPhones { cloud, a, _ ->
        val catalogue = a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        repeat(2) { a.settle(); a.pass() }

        val settings = CoroutineScope(Dispatchers.Default)
        cloud.duringPull = {
            settings.launch(start = CoroutineStart.UNDISPATCHED) { a.registry.removeServer(catalogue.id) }
            delay(300)
        }
        val passEnded = a.pass() != null
        // The removal ends once the pass let go of the session; then the phone's edit goes up as any other.
        val removed = withTimeoutOrNull(5_000) { while (a.registry.getAllServers().any { it.id == catalogue.id }) delay(50) } != null
        a.settle()
        a.pass()
        settings.cancel()

        assertEquals(
            "the pass ended: true; removed: true; rows: [added, removed]",
            "the pass ended: $passEnded; removed: $removed; rows: ${cloud.writes("src:opds")}",
        )
    }

    /**
     * The final review's loop: one server typed differently on two phones (case, a written default port, a trailing slash) has one row
     * name but had two values, and each phone pushed its own spelling over the other's on every pass, for ever.
     */
    @Test
    fun `the same server typed differently on two phones settles on one value and is not pushed again`() = twoPhones { cloud, a, b ->
        a.registry.addServer("Home", ServerType.Audiobookshelf, "HTTPS://ABS.example.org", emptyList())
        b.registry.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org:443", emptyList())
        a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        b.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds", emptyList())
        suspend fun rounds(count: Int) = repeat(count) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }

        rounds(3)
        val pushedAtFirst = cloud.writes("src:").size
        rounds(4)

        assertEquals(
            "A, B and the account hold the same 2 values: true; pushes in 4 more rounds: 0",
            "A, B and the account hold the same 2 values: ${a.sources() == b.sources() && a.sources() == cloud.values("src:") && a.sources().size == 2}; " +
                "pushes in 4 more rounds: ${cloud.writes("src:").size - pushedAtFirst}",
            "A ${a.sources().values}, B ${b.sources().values}, account ${cloud.values("src:").values}, $pushedAtFirst pushes in the first 3 rounds",
        )
    }

    /**
     * QA-BUG-0617, the lock order. A pulled catalogue removal is given to the registry after the Parrot Cloud pass, and
     * the registry held its lock while the catalogue's saved pages and downloads waited for the database session. A pass of another
     * destination that holds the session then (here KOReader sync) keeps that removal, and every reader of the servers, waiting; and a
     * read of the registry from inside the session never comes back: each waits for the other. The KOReader pass itself reads only
     * the saved login there (no lock); the one read found in main code is ServerTokenProviderImpl.refreshToken, on a request of the
     * Storyteller pass whose token has run out. The test plays that read from inside the KOReader pass's session.
     */
    @Test
    fun `a KOReader pass that holds the session while a pulled catalogue removal is applied ends and the registry answers inside it`() = twoPhones { _, a, b ->
        val catalogue = a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        val kosync = b.registry.addServer("KOReader sync", ServerType.Kosync, "https://kosync.example.org", emptyList())
        b.registry.saveCredentials(ServerCredentials(kosync.id, "reader", "key"))
        repeat(2) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }
        assertEquals("catalogues [Project Gutenberg], libraries [], ask false, favorites []", b.holds(), "phone B took the catalogue")
        a.registry.removeServer(catalogue.id)
        a.settle()
        a.pass()
        b.pass() // pulls the removal: noted, not yet with the registry

        // When: B's KOReader pass takes the session after the removal was found due and before the registry is told.
        val other = CoroutineScope(Dispatchers.Default)
        val inSession = CompletableDeferred<Unit>()
        var koreaderPass: Deferred<Unit?>? = null
        var registryAnswered: Boolean? = null
        b.insideKoreaderSession = {
            inSession.complete(Unit)
            Thread.sleep(500) // by now the removal is with the registry and waits for this session
            registryAnswered = runBlocking { withTimeoutOrNull(3_000) { b.registry.getServer(kosync.id) } } != null
        }
        b.whileSettling = {
            koreaderPass = other.async { b.koreaderPass() }
            inSession.await()
        }
        val settled = withTimeoutOrNull(PASS_LIMIT_MS) { b.settle() } != null
        val passEnded = koreaderPass?.await() != null
        other.cancel()

        assertEquals(
            "the registry answered inside the session: true; the KOReader pass ended: true; the removal was applied: true; B: catalogues [], libraries [], ask false, favorites []",
            "the registry answered inside the session: $registryAnswered; the KOReader pass ended: $passEnded; the removal was applied: $settled; B: ${b.holds()}",
        )
    }

    /** One account's rows as Parrot Cloud keeps them: a revision per write, the newest of each row in the change feed, a stale push refused. */
    private class Cloud {
        private class Write(val type: String, val id: String, val payload: String, val revision: Long)
        private val log = mutableListOf<Write>()

        /** Runs once, inside the next pull: the pass that asked holds its phone's database session then. */
        @Volatile var duringPull: (suspend () -> Unit)? = null

        /** Per write of a `pref_` row whose name starts with [prefix], in order: added (a value) or removed. */
        fun writes(prefix: String): List<String> = synchronized(log) {
            log.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.payload) }.filter { it.first.startsWith(prefix) }.map { if (it.second == null) "removed" else "added" }
        }

        /** The newest value of each `pref_` row whose name starts with [prefix]: name -> value (a removed row is left out). */
        fun values(prefix: String): Map<String, String> = synchronized(log) {
            log.groupBy { it.id }.values.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.last().payload) }
                .filter { it.first.startsWith(prefix) }.mapNotNull { (name, value) -> value?.let { name to it } }.toMap()
        }

        fun revisionOf(name: String): Long = synchronized(log) {
            log.last { AppPreferenceSyncPolicy.decodeRow(it.payload)?.first == name }.revision
        }

        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) = synchronized(log) {
                mutations.map { mutation ->
                    val newest = log.lastOrNull { it.type == mutation.entityType && it.id == mutation.entityId }
                    if (newest != null && newest.revision != mutation.baseRevision) {
                        SyncMutationResponse(mutation.mutationId, "conflict", newest.revision, newest.change(), "a newer row")
                    } else {
                        log += Write(mutation.entityType, mutation.entityId, mutation.payload, log.size + 1L)
                        SyncMutationResponse(mutation.mutationId, "accepted", log.size.toLong(), null, null)
                    }
                }
            }

            // Only the settings rows come back: the other kinds a pass sends (shelves) are accepted and are not this test's.
            override suspend fun pull(cursor: String?, limit: Int): SyncChangePage {
                duringPull?.also { duringPull = null }?.invoke()
                return page(cursor, limit)
            }

            private fun page(cursor: String?, limit: Int) = synchronized(log) {
                val newest = log.filter { it.type == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS }.groupBy { it.id }.map { it.value.last() }
                    .filter { it.revision > (cursor?.toLongOrNull() ?: 0L) }.sortedBy { it.revision }
                val page = newest.take(limit)
                SyncChangePage(
                    page.map { SyncChange(it.type, it.change(), it.revision) },
                    nextCursor = (page.lastOrNull()?.revision ?: cursor?.toLongOrNull() ?: 0L).toString(),
                    hasMore = newest.size > page.size,
                )
            }
        }

        private fun Write.change() = """{"setting_key":"$id","value":$payload,"remote_revision":$revision}"""
    }

    private class Phone(
        val name: String, cloud: Cloud, instrumentOutbox: Boolean = false, instrumentSettings: Boolean = false,
    ) : AutoCloseable {
        /** The real SQL outbox writes dispatch state first. The test can then pause before the wire call. */
        @Volatile var afterMarked: (suspend (String) -> Unit)? = null
        @Volatile var afterReadingPending: (suspend (List<SyncOutboxEntry>) -> Unit)? = null
        @Volatile var afterDiscardingSettings: (suspend (List<SyncOutboxEntry>) -> Unit)? = null
        /** Runs once, from inside the next KOReader pass's database session (the pass reads this phone's name there). */
        @Volatile var insideKoreaderSession: (() -> Unit)? = null

        /** Runs once in the next [settle], after it found a pulled row due and before any owner is told. */
        @Volatile var whileSettling: (suspend () -> Unit)? = null

        private val graph = RealAppGraph(
            edges = {
                single<LibraryMutationSyncTransport> { cloud.transport }
                // The phone's name comes from Android; a fixed one, and the test's way into a pass's session.
                single<InstallationDeviceIdentity> {
                    InstallationDeviceIdentity {
                        insideKoreaderSession?.also { insideKoreaderSession = null }?.invoke()
                        SourceDeviceIdentity("device-$name", name)
                    }
                }
                // The reader's downloaded files need an Android Context; no book here has a file for KOReader.
                single<KosyncBookLocator> { KosyncBookLocator { null } }
                // One more kind of definition that owns no row: it is read with the others, which is where [whileSettling] runs.
                single<SyncedDefinitions>(named("the test's own")) {
                    object : SyncedDefinitions {
                        override fun owns(name: String) = false
                        override fun accepts(name: String, value: String) = false
                        override suspend fun apply(name: String, value: String?) = Unit
                        override suspend fun current(): Map<String, String> {
                            whileSettling?.also { whileSettling = null }?.invoke()
                            return emptyMap()
                        }
                    }
                }
            },
        )
        val koin get() = graph.koin
        val registry get() = koin.get<ServerRegistry>()
        val preferences get() = koin.get<Preferences>()
        val askKey = PreferencesKey.UserScoped(PROFILE, PreferencesKey.AskService.name)

        init {
            if (instrumentOutbox) {
                val realOutbox = koin.get<SyncOutboxDatabase>()
                koin.loadModules(listOf(module {
                    single<SyncOutboxDatabase> {
                        object : SyncOutboxDatabase by realOutbox {
                            override suspend fun markDispatched(mutationId: String) {
                                realOutbox.markDispatched(mutationId)
                                afterMarked?.invoke(mutationId)
                            }

                            override suspend fun getPendingIncludingUnassigned(cloudUserId: String): List<SyncOutboxEntry> =
                                realOutbox.getPendingIncludingUnassigned(cloudUserId).also { afterReadingPending?.invoke(it) }
                        }
                    }
                }), allowOverride = true)
            }
            if (instrumentSettings) {
                val realSettings = koin.get<ReaderSettingsDatabase>()
                koin.loadModules(listOf(module {
                    single<ReaderSettingsDatabase> {
                        object : ReaderSettingsDatabase by realSettings {
                            override suspend fun discardQueuedSettings(mutations: List<SyncOutboxEntry>, discardedAt: String) {
                                realSettings.discardQueuedSettings(mutations, discardedAt)
                                afterDiscardingSettings?.invoke(mutations)
                            }
                        }
                    }
                }), allowOverride = true)
            }
        }

        suspend fun start() {
            val users = koin.get<UserRegistry>()
            users.createProfile(PROFILE, name, null)
            users.setActiveProfile(PROFILE)
            koin.get<CloudProfileLinkRepository>().link(PROFILE, ACCOUNT)
        }

        /**
         * One sync pass, as ParrotCloudSyncExecutionContextProvider runs it: inside the profile's database session.
         * Null: it did not end and was cancelled, as when the person leaves the Parrot Cloud screen during "Sync now".
         */
        suspend fun pass() = withTimeoutOrNull(PASS_LIMIT_MS) {
            koin.get<ProfileDatabaseSession>().withProfile(PROFILE) {
                koin.get<ParrotCloudSyncAdapter>().execute(SyncRequest(), SyncExecutionContext(PROFILE, ACCOUNT)) { _, _, _ -> }
            }
        }

        /** A KOReader sync pass as SyncDataRepository runs it after the Parrot Cloud pass; null: it did not end. */
        suspend fun koreaderPass(): Unit? = withTimeoutOrNull(PASS_LIMIT_MS) {
            koin.get<KosyncProgressSyncAdapter>().execute(SyncRequest()) { _, _, _ -> }
            Unit
        }

        /** The servers and catalogues this phone would send: row name -> value. */
        suspend fun sources(): Map<String, String> =
            koin.getAll<SyncedDefinitions>().flatMap { it.current().entries }.filter { it.key.startsWith("src:") }.associate { it.key to it.value }

        /** What AppPreferenceSyncInitializer does half a second after a change on this phone and after a pass that asked for it. */
        suspend fun settle() = koin.get<AppPreferenceSync>().reconcileAfterChange()

        suspend fun holds(): String {
            val servers = registry.getAllServers()
            return "catalogues ${servers.filter { it.type == ServerType.Opds }.map { it.name }}, " +
                "libraries ${servers.filter { it.type == ServerType.Audiobookshelf }.map { it.name }}, " +
                "ask ${preferences.getStringOrNull(askKey) != null}, favorites ${koin.get<FavoritesDatabase>().getAllFavoriteBookUuids()}"
        }

        override fun close() = graph.close()
    }

    private fun twoPhones(
        instrumentSecondOutbox: Boolean = false,
        instrumentSecondSettings: Boolean = false,
        test: suspend (Cloud, Phone, Phone) -> Unit,
    ) {
        val cloud = Cloud()
        Phone("A", cloud).use { a ->
            Phone("B", cloud, instrumentOutbox = instrumentSecondOutbox, instrumentSettings = instrumentSecondSettings).use { b ->
                runBlocking {
                    withTimeout(180_000L) {
                        a.start()
                        b.start()
                        test(cloud, a, b)
                    }
                }
            }
        }
    }

    private companion object {
        const val PROFILE = "profile-1"
        const val ACCOUNT = "cloud-user"
        const val BOOK = "6b1d4a3f-0c2e-5d7a-9b1c-2f3e4d5a6b7c"
        const val PASS_LIMIT_MS = 10_000L
    }
}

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
import com.retro99.preferences.api.putObject
import com.retro99.reader.data.ask.AskSettingsStore
import com.retro99.reader.data.tts.SpeechEndpointDefinitions
import com.retro99.reader.data.tts.SpeechEndpointStore
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.server.api.AddressSalt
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
import kotlin.test.assertNull
import com.retro99.server.parrotcloud.ParrotCloudReaderSettingsSync
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * QA-BUG-0614 and -12 in the app's own graph, twice (two phones of one account) against one stand-in Parrot Cloud: the real
 * sync pass (pull, note, reconcile, push, pull) with the real registry, catalogue sessions, download queue and SQLite file. Only the
 * transport to the server is played by the test. Each pass runs as the app runs it: inside the profile's database session, and the
 * owners get their rows after it ([Phone.settle]), outside the session.
 */
class SyncedSourcesTwoPhonesTest {

    @Test
    fun `speech endpoint is in the sync graph and two phones sync without keys with later writes winning`() = twoPhones { cloud, a, b ->
        assertTrue(a.koin.getAll<SyncedDefinitions>().any { it::class == SpeechEndpointDefinitions::class }, "SpeechEndpointDefinitions is missing from Koin SyncedDefinitions")
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val first = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(first)
        suspend fun rounds() = repeat(2) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }
        rounds()
        assertEquals("", onB.current().baseUrl, "a new phone gets no endpoint on its own")
        onB.save(first.copy(model = "mine", voice = "v", apiKey = "key-on-b")) // B types the same address after its first pull
        rounds()

        val pushed = cloud.values("tts:endpoint:").values.single()
        assertEquals(setOf("model", "voice", "kind", "fp"), Json.parseToJsonElement(pushed).jsonObject.keys)
        assertFalse("key-on-a" in pushed || "tts.example.org" in pushed)
        assertEquals(first.copy(apiKey = "key-on-b"), onB.current(), "B takes the waiting model and voice and keeps its own key")

        val latest = onB.current().copy(model = "tts-2", voice = "alloy")
        onB.save(latest, keyTyped = false)
        rounds()
        assertEquals(latest.copy(apiKey = "key-on-a"), onA.current(), "the later model and voice win while A keeps its local key")
        assertEquals(latest, onB.current())

        onA.save(SpeechEndpointConfig("https://new-tts.example.org/v1", "tts-1", "nova", "new-key-on-a"), keyTyped = true)
        rounds()
        // A move is an edit of the same row, and B (still at the old address) is left whole: address, key, model and voice (QA-BUG-3402).
        assertEquals(latest, onB.current(), "A moving to a new address leaves B's address, key, model and voice as they were")
        assertFalse("key" in cloud.values("tts:endpoint:").values.joinToString())
    }

    private suspend fun rounds(vararg phones: Phone, times: Int = 3) = repeat(times) { phones.forEach { it.settle(); it.pass(); it.settle() } }

    @Test
    fun `what one phone removes leaves the other phone and is never pushed back`() = twoPhones { cloud, a, b ->
        // Given: phone A sets everything up, phone B takes it.
        val catalogue = a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        val library = a.registry.addServer("Home", ServerType.Audiobookshelf, "http://abs.example.org:13378", emptyList())
        a.preferences.putString(a.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-a"}""")
        listOf(a, b).forEach { it.koin.get<LibraryBooksDatabase>().upsertLibraryBook(LibraryBookEntity(BOOK, "A book", addedAt = "2026-01-01", remoteRevision = 3)) }
        a.koin.get<FavoritesDatabase>().addFavorite(BOOK)
        a.publish()
        // A new phone gets no server on its own: B types the same ones (and its own Ask key).
        b.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        b.registry.addServer("Home", ServerType.Audiobookshelf, "http://abs.example.org:13378", emptyList())
        b.preferences.putString(b.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-b"}""")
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

        // Then: gone on A, and on B all but the Ask service, which B keeps whole (QA-BUG-3402) and never pushes back; the account saw one write and one removal of each row.
        val nothing = "catalogues [], libraries [], ask false, favorites []"
        assertEquals(
            "A: $nothing; B: catalogues [], libraries [], ask true, favorites []; rows: src:opds [added, removed], src:audiobookshelf [added, removed], ask:service [added, removed], " +
                "book: [added, removed]; passes that never ended: []",
            "A: ${a.holds()}; B: ${b.holds()}; rows: " +
                listOf("src:opds", "src:audiobookshelf", "ask:service", "book:").joinToString { "$it ${cloud.writes(it)}" } +
                "; passes that never ended: $cancelled",
        )
    }

    /**
     * GATE for the fingerprint-only rows (server-fingerprint-sync): an app that still has today's code must lose nothing when the
     * account holds a row without its address. This test runs the CURRENT accepts/apply code of the old shape and states that a
     * signed-in server stays listed, enabled and signed in, and that no removal is pushed for it.
     */
    @Test
    fun `a signed-in server takes the settings of its waiting row and stays signed in and unremoved`() = twoPhones { cloud, _, b ->
        val server = b.registry.addServer("Home", ServerType.Audiobookshelf, "http://abs.example.org:13378", listOf("inst-1"))
        b.registry.saveCredentials(ServerCredentials(server.id, "reader", "library-token"))
        repeat(2) { b.settle(); b.pass(); b.settle() }
        val (row, own) = cloud.values("src:audiobookshelf").entries.single()
        assertEquals(listOf("added"), cloud.writes(row), "the server's own row is on the account")
        val rowFp = Json.parseToJsonElement(own).jsonObject.getValue("fp").jsonPrimitive.content

        // The same row edited by another phone: the server typed by hand takes its settings.
        cloud.inject(row, """{"type":"audiobookshelf","name":"Renamed","enabled":false,"instanceIds":["inst-1","inst-2"],"fp":"$rowFp"}""")
        repeat(3) { b.settle(); b.pass(); b.settle() }

        val now = b.registry.getAllServers().single()
        assertEquals(
            "Renamed enabled=false signedIn=true, nothing removed on the account",
            "${now.name} enabled=${now.enabled} signedIn=${b.registry.isAuthenticated(server.id)}, " +
                if ("removed" in cloud.writes(row)) "a removal was pushed" else "nothing removed on the account",
        )
    }

    @Test
    fun `the fixed Ask and speech rows an older app left on the account change nothing here`() = twoPhones { cloud, _, b ->
        b.preferences.putString(b.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-b"}""")
        val speech = b.koin.get<SpeechEndpointStore>()
        speech.save(SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "speech-key"))
        repeat(2) { b.settle(); b.pass(); b.settle() }

        cloud.inject("ask:service", """{"model":"other","hasKey":true}""")
        cloud.inject("tts:endpoint", """{"model":"other","voice":"nova","kind":"OPENAI"}""")
        repeat(3) { b.settle(); b.pass(); b.settle() }

        assertEquals(
            "ask kept with its key, speech kept with its key, nothing removed",
            listOf(
                if (b.preferences.getStringOrNull(b.askKey)?.let { "typed-on-b" in it && "ask.example.org" in it } == true) "ask kept with its key" else "ask changed",
                if (speech.current() == SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "speech-key")) "speech kept with its key" else "speech changed: ${speech.current()}",
                if ("removed" in cloud.writes("ask:service") + cloud.writes("tts:endpoint")) "a removal was pushed" else "nothing removed",
            ).joinToString(", "),
        )
    }

    // ---- server-fingerprint-sync: no address leaves the phone, and a server added by hand finds its waiting settings ----

    @Test
    fun `no server catalogue Ask or speech address reaches the account`() = twoPhones { cloud, a, _ ->
        a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org:8443/ebooks.opds/", emptyList())
        a.registry.addServer("Home", ServerType.Audiobookshelf, "http://abs.example.org:13378/audio", listOf("inst-1"))
        a.preferences.putString(a.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"m","key":"typed-on-a"}""")
        a.koin.get<SpeechEndpointStore>().save(SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a"))
        repeat(2) { a.settle(); a.pass(); a.settle() }

        val rows = listOf("src:", "ask:", "tts:").flatMap { cloud.values(it).entries }
        val leaks = rows.filter { (name, value) ->
            listOf("gutenberg", "abs.example", "ask.example", "tts.example", "8443", "13378", "/audio", "http").any { it in name + value }
        }.map { it.key }
        assertEquals("4 rows, no address in: []", "${rows.size} rows, no address in: $leaks")
    }

    @Test
    fun `a new phone gets no server on its own and adding the same address by hand takes the waiting settings`() = twoPhones { cloud, a, b ->
        val shared = a.registry.addServer("Reading room", ServerType.Audiobookshelf, "http://abs.example.org:13378", listOf("inst-1"))
        a.registry.updateServer(shared.copy(enabled = false))
        suspend fun rounds() = repeat(3) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }
        rounds()
        assertEquals("catalogues [], libraries [], ask false, favorites []", b.holds(), "B gets no server from the account on its own")

        b.registry.addServer("Mine", ServerType.Audiobookshelf, "HTTP://ABS.example.org:13378/", listOf("inst-1"))
        rounds()

        val now = b.registry.getAllServers().single { it.type == ServerType.Audiobookshelf }
        assertEquals("Reading room enabled=false", "${now.name} enabled=${now.enabled}")
        assertEquals(listOf("added"), cloud.writes("src:audiobookshelf"), "the row is one write, B's add did not push over it")
    }

    @Test
    fun `an Ask service and a speech endpoint typed by hand on the other phone take the waiting settings and keep their own keys`() = twoPhones { _, a, b ->
        a.preferences.putString(a.askKey, """{"baseUrl":"https://ask.example.org/v1","model":"gpt-a","key":"typed-on-a"}""")
        a.koin.get<SpeechEndpointStore>().save(SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a"))
        suspend fun rounds() = repeat(3) { listOf(a, b).forEach { it.settle(); it.pass(); it.settle() } }
        rounds()
        val speechOnB = b.koin.get<SpeechEndpointStore>()
        assertEquals("ask false, speech none", "ask ${b.preferences.getStringOrNull(b.askKey) != null}, speech ${speechOnB.current().baseUrl.ifEmpty { "none" }}")

        b.preferences.putString(b.askKey, """{"baseUrl":"https://ASK.example.org/v1/","model":"mine","key":"typed-on-b"}""")
        speechOnB.save(SpeechEndpointConfig("https://tts.example.org/v1/", "mine", "v", "key-on-b"))
        rounds()

        val ask = b.preferences.getStringOrNull(b.askKey).orEmpty()
        val speech = speechOnB.current()
        assertEquals(
            "ask model gpt-a with its own key, speech kokoro af_bella with its own key",
            "ask model ${if ("\"model\":\"gpt-a\"" in ask) "gpt-a" else "not taken"} with ${if ("typed-on-b" in ask) "its own" else "no"} key, " +
                "speech ${speech.model} ${speech.voice} with ${if (speech.apiKey == "key-on-b") "its own" else "no"} key",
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
        a.publish()
        b.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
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
        a.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        a.publish()
        b.registry.addServer("Home", ServerType.Audiobookshelf, "https://abs.example.org:443", emptyList())
        b.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds", emptyList())
        b.pass()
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
        a.publish()
        b.registry.addServer("Project Gutenberg", ServerType.Opds, "https://m.gutenberg.org/ebooks.opds/", emptyList())
        b.pass()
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

    // ---- fix round 3: a row is named by a stable id, a move is an edit of the same row (QA-BUG-3404 to 3421, 3422 to 3425) ----

    private suspend fun Phone.libraries() = registry.getAllServers().filter { it.type == ServerType.Audiobookshelf }.sortedBy { it.name }

    private suspend fun Phone.addLibrary(name: String, url: String) = registry.addServer(name, ServerType.Audiobookshelf, url, emptyList())

    private suspend fun Phone.moveLibrary(name: String, url: String) = registry.updateServer(libraries().single { it.name == name }.copy(baseUrl = url))

    private suspend fun Phone.signIn(name: String) = registry.saveCredentials(ServerCredentials(libraries().single { it.name == name }.id, "reader", "token-on-$name-${this.name}"))

    private suspend fun Phone.state(): String {
        val signedIn = libraries().map { it to registry.isAuthenticated(it.id) }
        return signedIn.joinToString { (it, auth) -> "${it.name} ${it.baseUrl} signedIn=$auth" }
    }

    /**
     * The phone's setups reach the account: the first pass marks the first pull done, the settle queues them, the next pass sends them.
     * A phone that types the same address after this finds the row first and takes it (a setup attaches only before it has pushed).
     */
    private suspend fun Phone.publish() {
        pass()
        settle()
        pass()
    }

    private fun Cloud.libraryRows() = values("src:audiobookshelf")

    private fun Cloud.rowFps() = libraryRows().values.map { Json.parseToJsonElement(it).jsonObject["fp"]?.jsonPrimitive?.contentOrNull }.toSet()

    private fun Cloud.removals(prefix: String) = writes(prefix).count { it == "removed" }

    private fun fp(url: String, salt: ByteArray = SALT) = SourceDefinition.fingerprintOf(url, salt)

    /** Finding 2 of round 3: the second move used to delete B's setup; now a move is an edit of one row. */
    @Test
    fun `a library moved twice on phone A stays on phone B with its key and nothing is removed`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.publish()
        b.addLibrary("Home", X)
        b.signIn("Home")
        b.pass()
        rounds(a, b)
        val keptOnB = "Home $X signedIn=true"

        a.moveLibrary("Home", Y)
        rounds(a, b)
        assertEquals(keptOnB, b.state(), "B after the first move")
        assertEquals(setOf(fp(Y)), cloud.rowFps(), "one row, now for the new address")

        a.moveLibrary("Home", Z)
        rounds(a, b)
        assertEquals(keptOnB, b.state(), "B after the second move")
        assertEquals("Home $Z signedIn=false", a.state())
        assertEquals(setOf(fp(Z)), cloud.rowFps())
        assertEquals(0, cloud.removals("src:audiobookshelf"), "no row was ever removed")
    }

    @Test
    fun `a library moved to an address phone B already has keeps both setups on phone B`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.publish()
        b.addLibrary("Home", X)
        b.addLibrary("Shed", Y)
        b.pass()
        rounds(a, b)

        a.moveLibrary("Home", Y)
        rounds(a, b)

        assertEquals("Home $X signedIn=false, Shed $Y signedIn=false", b.state())
        assertEquals(0, cloud.removals("src:audiobookshelf"))
    }

    /** Finding 3 of round 3: a new setup at the old address must not share the moved row. */
    @Test
    fun `a new setup at an address another setup moved away from gets its own row and survives the delete of the moved one`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        rounds(a, b)
        a.moveLibrary("Home", Y)
        rounds(a, b)

        b.addLibrary("Old place", X)
        rounds(a, b)
        assertEquals(setOf(fp(X), fp(Y)), cloud.rowFps(), "two separate rows")

        a.registry.removeServer(a.libraries().single().id)
        rounds(a, b, times = 4)

        assertEquals("Old place $X signedIn=false", b.state(), "B keeps its own setup")
        assertEquals(setOf(fp(X)), cloud.rowFps(), "only the moved one's row is gone")
        assertEquals("", a.state())
    }

    /** Finding 4 of round 3: two setups moved to one address never overwrite each other, whatever phone holds what. */
    @Test
    fun `two libraries moved to one address on two phones are both kept on both phones`() = twoPhones { cloud, a, b ->
        a.addLibrary("Lib X", X)
        a.addLibrary("Lib W", W)
        a.publish()
        b.addLibrary("Lib X", X)
        b.addLibrary("Lib W", W)
        b.signIn("Lib X")
        b.pass()
        rounds(a, b)

        a.moveLibrary("Lib X", Y)
        b.moveLibrary("Lib W", Y)
        rounds(a, b, times = 4)

        assertEquals("Lib W $W signedIn=false, Lib X $Y signedIn=false", a.state())
        assertEquals("Lib W $Y signedIn=false, Lib X $X signedIn=true", b.state(), "B keeps the key of the setup A moved")
        assertEquals(2, cloud.libraryRows().size)
        assertEquals(0, cloud.removals("src:audiobookshelf"))
    }

    /** QA-BUG-3420. */
    @Test
    fun `a library deleted on phone B that phone A made is gone on both and stays gone`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.publish()
        b.addLibrary("Home", X)
        b.pass()
        rounds(a, b)
        b.registry.removeServer(b.libraries().single().id)
        rounds(a, b, times = 3)
        assertEquals("A: [] B: [] rows: 0", "A: ${a.libraries()} B: ${b.libraries()} rows: ${cloud.libraryRows().size}")

        val writes = cloud.writes("src:audiobookshelf").size
        rounds(a, b, times = 3)
        assertEquals("A: [] B: [] rows: 0 writes: $writes", "A: ${a.libraries()} B: ${b.libraries()} rows: ${cloud.libraryRows().size} writes: ${cloud.writes("src:audiobookshelf").size}")
    }

    /**
     * QA-BUG-3421: B's edit was queued before A's delete reached it. The row's usual last-write rule rebases B's edit
     * over the removal, so the row is B's again under the same id: one row, no second copy, and writes stop.
     */
    @Test
    fun `an edit queued on phone B that reaches the account after the delete on phone A is the later write of the same row`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.publish()
        b.addLibrary("Home", X)
        b.pass()
        rounds(a, b)
        val rowName = cloud.libraryRows().keys.single()

        b.registry.updateServer(b.libraries().single().copy(enabled = false))
        b.settle()
        a.registry.removeServer(a.libraries().single().id)
        a.settle(); a.pass(); a.settle()
        b.pass(); b.settle()
        rounds(a, b, times = 3)

        assertEquals(listOf(rowName), cloud.libraryRows().keys.toList(), "the same row, not a second one")
        assertEquals(listOf(false), b.libraries().map { it.enabled }, "B's later edit stands")
        assertEquals(emptyList(), a.libraries(), "A has nothing to show until it adds the setup again")
        val writes = cloud.writes("src:audiobookshelf").size
        rounds(a, b, times = 3)
        assertEquals(writes, cloud.writes("src:audiobookshelf").size, "no flip-flop")

        b.registry.removeServer(b.libraries().single().id)
        rounds(a, b, times = 3)
        assertEquals("A: [] B: [] rows: 0", "A: ${a.libraries()} B: ${b.libraries()} rows: ${cloud.libraryRows().size}")
    }

    @Test
    fun `the same address typed on phone B after it pulled the row of phone A ends as one row and both keep their keys`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.signIn("Home")
        a.publish()
        b.addLibrary("Mine", X)
        b.signIn("Mine")
        b.pass()

        rounds(a, b, times = 4)

        assertEquals(1, cloud.libraryRows().size, "one row on the account")
        assertEquals("Home $X signedIn=true", a.state())
        assertEquals("Home $X signedIn=true", b.state(), "B took the row's name and kept its own key")
    }

    /** Two phones that both push before either pulls make two rows: ordinary last-write behaviour, each setup keeps its key and writes stop. */
    @Test
    fun `the same address added on two phones before either pulled makes two rows and each phone keeps its key`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        b.addLibrary("Mine", X)
        a.signIn("Home")
        b.signIn("Mine")

        rounds(a, b, times = 4)
        val writes = cloud.writes("src:audiobookshelf").size
        rounds(a, b, times = 3)

        assertEquals(2, cloud.libraryRows().size, "each phone pushed its own row")
        assertEquals("Home $X signedIn=true", a.state())
        assertEquals("Mine $X signedIn=true", b.state())
        assertEquals(writes, cloud.writes("src:audiobookshelf").size, "no flip-flop: nothing is written again")
    }

    /** A row an earlier build named by the address's fingerprint is the setup's id for good: it keeps its name when the address moves. */
    @Test
    fun `a library the account holds under an old fingerprint name keeps working and moves like a new one`() = twoPhones { cloud, a, b ->
        val oldName = SourceDefinition.nameOf(ServerType.Audiobookshelf, X, emptyList(), SALT)
        cloud.inject(oldName, """{"type":"audiobookshelf","name":"Home","enabled":true}""")
        a.pass()
        b.pass()
        a.addLibrary("Mine", X)
        b.addLibrary("Mine", X)
        b.signIn("Mine")
        rounds(a, b, times = 4)
        assertEquals(listOf(oldName), cloud.libraryRows().keys.toList(), "both took the row that was there")
        assertEquals("Home $X signedIn=false", a.state())

        a.moveLibrary("Home", Y)
        rounds(a, b, times = 3)

        assertEquals("Home $X signedIn=true", b.state(), "B keeps its setup and key")
        assertEquals(listOf(oldName), cloud.libraryRows().keys.toList(), "still the same row, now for the new address")
        assertEquals(setOf(fp(Y)), cloud.rowFps())
        assertEquals(0, cloud.removals("src:audiobookshelf"))
    }

    /** The registry reads its stored lists again, as at the next start: a switch to another profile and back. */
    private suspend fun Phone.reloadRegistry() {
        val users = koin.get<UserRegistry>()
        users.createProfile("elsewhere", "Elsewhere", null)
        users.setActiveProfile("elsewhere")
        registry.getAllServers()
        users.setActiveProfile(PROFILE)
    }

    /** A library as an app from before row ids stored it (no id: its row is named by the fingerprint of its address), read in by a reload. */
    private suspend fun Phone.holdLegacyLibrary(name: String, url: String) {
        preferences.putString(
            PreferencesKey.UserScoped(PROFILE, "RegisteredServers"),
            """[{"id":"old-$name","name":"$name","type":"audiobookshelf","baseUrl":"$url","addedAt":1}]""",
        )
        reloadRegistry()
        assertEquals(url, libraries().single().baseUrl)
    }

    private suspend fun Phone.catalogues() = registry.getAllServers().filter { it.type == ServerType.Opds }.sortedBy { it.name }

    /** The catalogues as an app from before row ids stored them: none has an id, so two of one address share the row name of that address. */
    private suspend fun Phone.holdLegacyCatalogues(vararg catalogues: Pair<String, String>) {
        preferences.putString(
            PreferencesKey.UserScoped(PROFILE, "CatalogueSources"),
            catalogues.joinToString(",", "[", "]") { (name, url) -> """{"id":"old-$name","name":"$name","type":"opds","baseUrl":"$url","addedAt":1}""" },
        )
        reloadRegistry()
        assertEquals(catalogues.map { it.second }.toSet(), catalogues().map { it.baseUrl }.toSet())
        assertTrue(catalogues().all { it.rowId == null }, "no setup read from before ids has one")
    }

    @Test
    fun `a setup from before ids moved on phone A while it had no salt is still one row and phone B keeps its key`() = twoPhones { cloud, a, b ->
        val oldName = SourceDefinition.nameOf(ServerType.Audiobookshelf, X, emptyList(), SALT)
        a.holdLegacyLibrary("Home", X)
        b.holdLegacyLibrary("Home", X)
        b.signIn("Home")
        rounds(a, b)
        assertEquals(listOf(oldName), cloud.libraryRows().keys.toList(), "both phones are on the one row named by the old address")

        a.preferences.remove(PreferencesKey.CloudSessionAccount(PROFILE))
        a.moveLibrary("Home", Y)
        a.preferences.putString(PreferencesKey.CloudSessionAccount(PROFILE), ACCOUNT)
        rounds(a, b, times = 4)

        assertEquals(listOf(oldName), cloud.libraryRows().keys.toList(), "the move is an edit of the old row: ${cloud.libraryRows().keys}")
        assertEquals(setOf(fp(Y)), cloud.rowFps())
        assertEquals("Home $X signedIn=true", b.state(), "B keeps its setup and key")
        assertEquals("Home $Y signedIn=false", a.state())
        assertEquals(0, cloud.removals("src:audiobookshelf"))
    }

    @Test
    fun `a setup whose push failed still takes the row another phone pushed for its address and both keep their keys`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        a.signIn("Home")
        a.settle()
        b.addLibrary("Mine", X)
        b.signIn("Mine")
        b.publish()
        // A's pass pulls B's row first, then its own push is lost: the account never held A's row.
        cloud.pushesFail = true
        runCatching { a.pass() }
        cloud.pushesFail = false
        assertEquals(1, cloud.libraryRows().size, "only B's row is on the account")
        rounds(a, b, times = 4)

        assertEquals(1, cloud.libraryRows().size, "one row on the account: ${cloud.libraryRows().keys}")
        assertEquals("Mine $X signedIn=true", a.state(), "A took the row and kept its key")
        assertEquals("Mine $X signedIn=true", b.state(), "B kept its setup and key")
    }

    @Test
    fun `a row made with another account's salt is not matched and a pushed fingerprint uses the salt of the account signed in`() = twoPhones { cloud, a, b ->
        AddressSalt.store(b.preferences, ACCOUNT, OTHER_SALT)
        a.addLibrary("Home", X)
        b.addLibrary("Home", X)
        b.signIn("Home")
        rounds(a, b, times = 3)

        assertEquals(setOf(fp(X), fp(X, OTHER_SALT)), cloud.rowFps(), "each phone pushes under its own salt, nothing is matched across")
        assertEquals("Home $X signedIn=true", b.state())
        assertEquals("Home $X signedIn=false", a.state())

        AddressSalt.store(a.preferences, ACCOUNT, OTHER_SALT)
        a.moveLibrary("Home", Y)
        rounds(a, b)
        assertTrue(fp(Y, OTHER_SALT) in cloud.rowFps() && fp(Y) !in cloud.rowFps(), "the move is pushed with the new salt: ${cloud.rowFps()}")
    }

    @Test
    fun `a moved library's row holds a fingerprint of the new address and no address or url`() = twoPhones { cloud, a, b ->
        a.addLibrary("Home", X)
        rounds(a, b)
        a.moveLibrary("Home", Y)
        rounds(a, b)

        val row = Json.parseToJsonElement(cloud.libraryRows().values.single()).jsonObject
        assertEquals(fp(Y), row["fp"]?.jsonPrimitive?.contentOrNull, "the row holds the fingerprint")
        assertEquals("", row["url"]?.jsonPrimitive?.contentOrNull.orEmpty(), "no url")
        assertFalse(listOf("example", "http", "$X", "$Y").any { it in cloud.libraryRows().toString().replace(Regex("fp\":\"[0-9a-f]+"), "") }, "no address text in the row or its name")
    }

    /** The same for an Ask service: a move is an edit of the same row, a second move changes nothing for B. */
    @Test
    fun `an Ask service moved twice on phone A stays on phone B with its key and nothing is removed`() = twoPhones { cloud, a, b ->
        val ask = a.koin.get<AskSettingsStore>()
        ask.save(AskServiceConfig(ASK_OLD, "m", "key-on-a"))
        rounds(a, b)
        b.koin.get<AskSettingsStore>().save(AskServiceConfig(ASK_OLD, "m", "typed-on-b"))
        rounds(a, b)

        ask.save(AskServiceConfig(ASK_NEW, "m", "key-on-a"))
        rounds(a, b)
        ask.save(AskServiceConfig("https://third-ask.example.org/v1", "m", "key-on-a"))
        rounds(a, b)

        val onB = b.preferences.getStringOrNull(b.askKey).orEmpty()
        assertTrue(ASK_OLD in onB && "typed-on-b" in onB, "B keeps its Ask service and key, it has: $onB")
        assertEquals(1, cloud.values("ask:service:").size, "one row")
        assertEquals(0, cloud.removals("ask:service:"), "never removed")
    }

    /**
     * QA-BUG-3402: A moves its Ask service to a new address. B still has the old one, and loses nothing: address, key, model stay as they were,
     * the row is not pushed again from B (so it never comes back old), and B typing the new address joins the row once.
     */
    @Test
    fun `an Ask service another phone moved stays whole on the phone with the old address and the new address joins the row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b"), onB.current(), "B joined A's row and took its model")

        onA.save(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b")) // a save of its own settings is no sync: B must not push a row of the old address
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b"), onB.current(), "B keeps its address, key and model")
        val rows = cloud.values("ask:service:").values.map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(listOf(fp(ASK_NEW)), rows.map { it["fp"]?.jsonPrimitive?.content }, "the account has one row, for the new address, none for the old")
        assertEquals(0, cloud.removals("ask:service:"), "nothing removed")

        onB.save(AskServiceConfig(ASK_NEW, "mine", "key-on-b"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-b"), onB.current(), "B typed the new address: it joined the row and took its model, keeping its key")
        assertEquals(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"), onA.current(), "A is as it was")
        assertEquals(1, cloud.values("ask:service:").size, "still one row")
        assertEquals(0, cloud.removals("ask:service:"), "still nothing removed")
    }

    /** A third address typed on the phone that was left behind is a row of its own: it never takes, changes or removes the moved row. */
    @Test
    fun `a third Ask address typed after the row moved makes a row of its own and leaves the moved row alone`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"))
        rounds(a, b)

        val third = "https://third-ask.example.org/v1"
        onB.save(AskServiceConfig(third, "third-model", "key-on-b"))
        rounds(a, b)
        rounds(a, b) // its own row is pushed and leftRow is cleared: the moved row must still survive further passes

        assertEquals(setOf(fp(ASK_NEW), fp(third)), cloud.values("ask:service:").values.map { Json.parseToJsonElement(it).jsonObject["fp"]?.jsonPrimitive?.content }.toSet(), "two rows, one per address")
        assertEquals(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"), onA.current(), "A kept its row")
        assertEquals(AskServiceConfig(third, "third-model", "key-on-b"), onB.current())
        assertEquals(0, cloud.removals("ask:service:"), "nothing removed")
    }

    /** QA-BUG-3402 for the speech server: the same, with the voice. */
    @Test
    fun `a speech server another phone moved stays whole on the phone with the old address and the new address joins the row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        val new = "https://new-tts.example.org/v1"
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals(old.copy(apiKey = "key-on-b"), onB.current(), "B joined A's row and took its model and voice")

        onA.save(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), keyTyped = true)
        rounds(a, b)
        onB.save(old.copy(apiKey = "key-on-b")) // a save of its own settings is no sync: B must not push a row of the old address
        rounds(a, b)
        assertEquals(old.copy(apiKey = "key-on-b"), onB.current(), "B keeps its address, key, model and voice")
        assertEquals(listOf(fp(new)), cloud.values("tts:endpoint:").values.map { Json.parseToJsonElement(it).jsonObject["fp"]?.jsonPrimitive?.content }, "one row, for the new address")
        assertEquals(0, cloud.removals("tts:endpoint:"), "nothing removed")

        onB.save(SpeechEndpointConfig(new, "mine", "v", "key-on-b"), keyTyped = true)
        rounds(a, b)
        assertEquals(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-b"), onB.current(), "B typed the new address: it joined the row, took its model and voice and kept its key")
        assertEquals(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), onA.current(), "A is as it was")
        assertEquals(1, cloud.values("tts:endpoint:").size, "still one row")
        assertEquals(0, cloud.removals("tts:endpoint:"), "still nothing removed")
    }

    private fun Cloud.fps(prefix: String) = values(prefix).values.map { Json.parseToJsonElement(it).jsonObject["fp"]?.jsonPrimitive?.content }

    /** QA-BUG-3457: A removes the Ask service and adds the same address again; B, detached by the removal, joins the new row. */
    @Test
    fun `an Ask service whose row was removed joins the row again when the other phone adds the same address`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b"), onB.current(), "B is detached and whole")

        onA.save(AskServiceConfig(ASK_OLD, "gpt-again", "key-on-a"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-again", "key-on-b"), onB.current(), "B joined the new row and took its model")
        onB.save(AskServiceConfig(ASK_OLD, "gpt-from-b", "key-on-b"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-from-b", "key-on-a"), onA.current(), "B's later edit reaches A")
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "one row")
    }

    /** QA-BUG-3456: B saves the same address after A removed the row: B pushes a live row; A holds it waiting; nothing is duplicated. */
    @Test
    fun `an Ask service whose row was removed syncs again when the same address is saved`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        assertEquals(emptyList(), cloud.fps("ask:service:"), "the removal left no row")

        onB.save(AskServiceConfig(ASK_OLD, "gpt-b", "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "B pushed one live row for its address")
        assertEquals(AskServiceConfig("", "", ""), onA.current(), "A gets no setup on its own")
        onA.save(AskServiceConfig(ASK_OLD, "typed-on-a", "key-on-a"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-b", "key-on-a"), onA.current(), "A typing the address joins B's row")
        assertEquals(1, cloud.values("ask:service:").size, "still one row")
        assertEquals(1, cloud.removals("ask:service:"), "only A's own removal")
    }

    /** After a move, saving the old address again keeps the setup detached: the account moved on, the old fingerprint is never pushed back. */
    @Test
    fun `an Ask service whose row moved stays detached when the old address is saved again`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "gpt-a2", "key-on-b"))
        onA.save(AskServiceConfig(ASK_NEW, "gpt-newer", "key-on-a"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_NEW)), cloud.fps("ask:service:"), "no row for the old address")
        assertEquals(AskServiceConfig(ASK_OLD, "gpt-a2", "key-on-b"), onB.current(), "B is still detached: A's model did not reach it")
        assertEquals(0, cloud.removals("ask:service:"), "nothing removed")
    }

    /** QA-BUG-3457 for the speech server. */
    @Test
    fun `a speech server whose row was removed joins the row again when the other phone adds the same address`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        assertEquals(old.copy(apiKey = "key-on-b"), onB.current(), "B is detached and whole")

        onA.save(old.copy(model = "tts-again", voice = "nova"))
        rounds(a, b)
        assertEquals(old.copy(model = "tts-again", voice = "nova", apiKey = "key-on-b"), onB.current(), "B joined the new row and took its model and voice")
        onB.save(old.copy(model = "tts-from-b", voice = "alloy", apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals(old.copy(model = "tts-from-b", voice = "alloy"), onA.current(), "B's later edit reaches A")
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "one row")
    }

    /** QA-BUG-3456 for the speech server. */
    @Test
    fun `a speech server whose row was removed syncs again when the same address is saved`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        assertEquals(emptyList(), cloud.fps("tts:endpoint:"), "the removal left no row")

        onB.save(old.copy(model = "tts-b", voice = "nova", apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "B pushed one live row for its address")
        assertEquals("", onA.current().baseUrl, "A gets no setup on its own")
        onA.save(old.copy(model = "typed-on-a", voice = "x"))
        rounds(a, b)
        assertEquals(old.copy(model = "tts-b", voice = "nova"), onA.current(), "A typing the address joins B's row")
        assertEquals(1, cloud.values("tts:endpoint:").size, "still one row")
        assertEquals(1, cloud.removals("tts:endpoint:"), "only A's own removal")
    }

    /** Finding 1, moved: B edited the model while detached; A moving back to the old address does not overwrite it. */
    @Test
    fun `an Ask service edited while detached keeps its model when the other phone moves back to its address`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_NEW, "gpt-new", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_OLD, "gpt-back", "key-on-a"))
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"), onB.current(), "B keeps the model it changed")
        assertEquals(AskServiceConfig(ASK_OLD, "b-edit", "key-on-a"), onA.current(), "A takes B's model")
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "one row")
    }

    /**
     * Round 4: the removal is seen on both phones, B saves a new row and A re-adds the address without seeing B's row. Two rows each
     * accepted by the account are a concurrent conflict: both phones end on the row with the smaller id (owner decision).
     */
    @Test
    fun `an Ask service edited while its row was removed and added again on the other phone ends on one winner row on both phones`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        onA.save(AskServiceConfig(ASK_OLD, "gpt-again", "key-on-a"))
        rounds(a, b)
        val winner = cloud.values("ask:service:").keys.single()
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "one row")
        assertEquals(cloud.modelOf(winner), onB.current().model, "B ends on the winner row")
        assertEquals(cloud.modelOf(winner), onA.current().model, "A ends on the winner row")
    }

    /** Finding 2: A re-adds and pushes; B saves the unchanged address before pulling: one live row, both phones on it. */
    @Test
    fun `an Ask service saved unchanged after its row was removed and re-added makes one live row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_OLD, "gpt-again", "key-on-a"))
        a.settle(); a.pass(); a.settle()
        onB.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "exactly one live row")
        assertEquals(onA.current().model, onB.current().model, "both phones on the one row")
        onB.save(AskServiceConfig(ASK_OLD, "later-b", "key-on-b"))
        rounds(a, b)
        assertEquals("later-b", onA.current().model, "an edit on B reaches A")
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "still one row")
    }

    /** Finding 1 for the speech server, moved. */
    @Test
    fun `a speech server edited while detached keeps its model and voice when the other phone moves back to its address`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        val new = "https://new-tts.example.org/v1"
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.save(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), keyTyped = true)
        rounds(a, b)
        onB.save(old.copy(model = "b-model", voice = "b-voice", apiKey = "key-on-b"))
        rounds(a, b)
        onA.save(old.copy(model = "back", voice = "back-voice"), keyTyped = true)
        rounds(a, b)
        val winner = cloud.values("tts:endpoint:").keys.single()
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "one row")
        assertEquals(cloud.modelOf(winner), onB.current().model, "B ends on the winner row")
        assertEquals(cloud.modelOf(winner), onA.current().model, "A ends on the winner row")
        assertEquals(onA.current().voice, onB.current().voice, "the voice agrees too")
    }

    /** Round 4, for the speech server: a concurrent conflict ends on the winner row on both phones. */
    @Test
    fun `a speech server edited while its row was removed and added again on the other phone ends on one winner row on both phones`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(old.copy(model = "b-model", voice = "b-voice", apiKey = "key-on-b"))
        onA.save(old.copy(model = "again", voice = "again-voice"))
        rounds(a, b)
        val winner = cloud.values("tts:endpoint:").keys.single()
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "one row")
        assertEquals(cloud.modelOf(winner), onB.current().model, "B ends on the winner row")
        assertEquals(cloud.modelOf(winner), onA.current().model, "A ends on the winner row")
        assertEquals(onA.current().voice, onB.current().voice, "the voice agrees too")
    }

    /** Finding 2 for the speech server. */
    @Test
    fun `a speech server saved unchanged after its row was removed and re-added makes one live row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onA.save(old.copy(model = "again", voice = "again-voice"))
        a.settle(); a.pass(); a.settle()
        onB.save(old.copy(apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "exactly one live row")
        assertEquals(onA.current().model, onB.current().model, "both phones on the one row")
        onB.save(old.copy(model = "later-b", voice = "later", apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals("later-b", onA.current().model, "an edit on B reaches A")
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "still one row")
    }

    /** The speech server after a move: the old address saved again stays detached. */
    @Test
    fun `a speech server whose row moved stays detached when the old address is saved again`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        val new = "https://new-tts.example.org/v1"
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.save(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), keyTyped = true)
        rounds(a, b)
        onB.save(old.copy(apiKey = "key-on-b"))
        rounds(a, b)
        onB.save(old.copy(model = "tts-b2", apiKey = "key-on-b"))
        onA.save(SpeechEndpointConfig(new, "tts-newer", "nova", "key-on-a"), keyTyped = true)
        rounds(a, b)
        assertEquals(listOf(fp(new)), cloud.fps("tts:endpoint:"), "no row for the old address")
        assertEquals(old.copy(model = "tts-b2", apiKey = "key-on-b"), onB.current(), "B is still detached: A's model did not reach it")
        assertEquals(0, cloud.removals("tts:endpoint:"), "nothing removed")
    }

    private val LOW_ID = "0".repeat(16)
    private val HIGH_ID = "f".repeat(16)

    /** Fix round 2, F1: B re-saved after a removal (leftRow stays set) and A adds the same address in the same pass: one live row, both phones on it. */
    @Test
    fun `an Ask service re-saved after a removal and one added at once on the other phone end on one live row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "gpt-b", "key-on-b"))
        b.settle(); b.pass(); b.settle()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a2", "key-on-a"))
        a.pass(); b.pass(); a.settle(); b.settle()
        rounds(a, b, times = 2)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "exactly one live row")
        assertEquals(onA.current().model, onB.current().model, "both phones on the one row")
        onA.save(AskServiceConfig(ASK_OLD, "later-a", "key-on-a"))
        rounds(a, b)
        assertEquals("later-a", onB.current().model, "an edit on A reaches B")
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "still one row")
    }

    /** F1: a live row of a larger id loses to B's own row; B keeps its row and does not swap. */
    @Test
    fun `an Ask service re-saved after a removal keeps its own row when another live row for its address has a larger id`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "gpt-b", "key-on-b"))
        rounds(a, b)
        val own = cloud.values("ask:service:").keys.single()
        val before = cloud.removals("ask:service:")
        cloud.inject("ask:service:$HIGH_ID", """{"model":"other","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals(before, cloud.removals("ask:service:"), "B's own row was not removed")
        assertTrue(own in cloud.values("ask:service:").keys, "B kept its own row")
    }

    /** F2: B edited the model while detached, re-saved and pushed; much later a row for its address with a smaller id arrives: B takes that row's model. */
    @Test
    fun `an Ask service edited while detached and pushed takes a later row of its address with its newer model`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        val onB = b.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "gpt-a", "key-on-a"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "mine", "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "B pushed its row")
        cloud.inject("ask:service:$LOW_ID", """{"model":"newer-model","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "newer-model", "key-on-b"), onB.current(), "B took the newer model")
        assertEquals(listOf("ask:service:$LOW_ID"), cloud.values("ask:service:").keys.toList(), "one live row, the smaller id")
        onB.save(AskServiceConfig(ASK_OLD, "b-again", "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "still one row")
    }

    private fun Cloud.modelOf(name: String) = Json.parseToJsonElement(values(name.substringBeforeLast(':') + ":").getValue(name)).jsonObject["model"]?.jsonPrimitive?.content

    /** Fix round 3, F1: an attached setup edited while a smaller-id row of its address arrives keeps the edit, pushes it onto that row, and then takes the other phone's later model. */
    @Test
    fun `an Ask service edited before its push moves to a smaller id row with its edit and then takes the later model of the other phone`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "b1", "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(ASK_OLD)), cloud.fps("ask:service:"), "B pushed its own row")
        cloud.duringPull = {
            onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
            cloud.inject("ask:service:$LOW_ID", """{"model":"theirs","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        }
        b.settle(); b.pass(); b.settle()
        rounds(a, b)
        assertEquals("b-edit", onB.current().model, "B kept the edit it made")
        assertEquals(listOf("ask:service:$LOW_ID"), cloud.values("ask:service:").keys.toList(), "one live row, the smaller id")
        assertEquals("b-edit", cloud.modelOf("ask:service:$LOW_ID"), "the edit was pushed onto it")
        cloud.inject("ask:service:$LOW_ID", """{"model":"later-from-a","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals("later-from-a", onB.current().model, "the edit was confirmed: the other phone's model reaches B")
    }

    /** Round 3: two truly concurrent edits on two rows resolve to the winner row (accepted conflict behaviour, not a bug). */
    @Test
    fun `an acknowledged Ask edit on a pushed row yields to a smaller id row made meanwhile and both end on the winner`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "b1", "key-on-b"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        b.settle(); b.pass(); b.settle() // pushed and acknowledged
        cloud.inject("ask:service:$LOW_ID", """{"model":"a-model","hasKey":true,"fp":"${fp(ASK_OLD)}"}""") // the other phone, offline until now
        rounds(a, b)
        rounds(a, b)
        assertEquals(listOf("ask:service:$LOW_ID"), cloud.values("ask:service:").keys.toList(), "one live row, the smaller id")
        assertEquals("a-model", onB.current().model, "B ends on the winner row values")
        assertEquals("a-model", cloud.modelOf("ask:service:$LOW_ID"), "the winner row is unchanged")
    }

    @Test
    fun `an acknowledged speech edit on a pushed row yields to a smaller id row made meanwhile and both end on the winner`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-b")
        onB.save(old, keyTyped = true)
        rounds(a, b)
        onB.save(old.copy(model = "b-edit", voice = "b-voice"), keyTyped = true)
        b.settle(); b.pass(); b.settle()
        cloud.inject("tts:endpoint:$LOW_ID", """{"model":"a-model","voice":"a-voice","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        rounds(a, b)
        rounds(a, b)
        assertEquals(listOf("tts:endpoint:$LOW_ID"), cloud.values("tts:endpoint:").keys.toList(), "one live row, the smaller id")
        assertEquals("a-model", onB.current().model, "B ends on the winner row values")
        assertEquals("a-voice", onB.current().voice)
        assertEquals("a-model", cloud.modelOf("tts:endpoint:$LOW_ID"), "the winner row is unchanged")
    }

    /** Fix round 3, F1 for the speech server. */
    @Test
    fun `a speech server edited before its push moves to a smaller id row with its edit and then takes the later row of the other phone`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-b")
        onB.save(old, keyTyped = true)
        rounds(a, b)
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "B pushed its own row")
        cloud.duringPull = {
            onB.save(old.copy(model = "b-edit", voice = "b-voice"), keyTyped = true)
            cloud.inject("tts:endpoint:$LOW_ID", """{"model":"theirs","voice":"v","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        }
        b.settle(); b.pass(); b.settle()
        rounds(a, b)
        assertEquals(old.copy(model = "b-edit", voice = "b-voice"), onB.current(), "B kept the edit it made")
        assertEquals(listOf("tts:endpoint:$LOW_ID"), cloud.values("tts:endpoint:").keys.toList(), "one live row, the smaller id")
        assertEquals("b-edit", cloud.modelOf("tts:endpoint:$LOW_ID"), "the edit was pushed onto it")
        cloud.inject("tts:endpoint:$LOW_ID", """{"model":"later-from-a","voice":"later","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        rounds(a, b)
        assertEquals(old.copy(model = "later-from-a", voice = "later"), onB.current(), "the edit was confirmed: the other phone's row reaches B")
    }

    // ---- QA-BUG-3500 round 4: the mark clears only on the account's word ----


    /** Round 5 (2): a queued edit that leaves the outbox without a push is not an accepted one. */
    @Test
    fun `an Ask edit whose outbox entry was discarded without a push keeps its mark and is pushed onto a smaller id row`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "b1", "key-on-b"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        b.settle() // queued
        val outbox = b.koin.get<SyncOutboxDatabase>()
        outbox.getPendingIncludingUnassigned(ACCOUNT).forEach { outbox.delete(it.mutationId) }
        b.settle()
        cloud.inject("ask:service:$LOW_ID", """{"model":"theirs","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals("b-edit", onB.current().model, "the edit the account never saw is kept")
        assertEquals("b-edit", cloud.modelOf("ask:service:$LOW_ID"), "and pushed onto the winner row")
    }

    /** Round 5 (3): the server said accepted and sent no revision: that is still its word. */
    @Test
    fun `an Ask edit accepted without a revision gives way to a later edit of the other phone`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "m0", "key-on-a"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        cloud.acceptsWithoutRevision = true
        onA.save(AskServiceConfig(ASK_OLD, "x", "key-on-a"))
        a.settle()
        cloud.pullsNothing = true // the push is answered, its own row is not pulled back in this pass
        a.pass()
        cloud.pullsNothing = false
        cloud.acceptsWithoutRevision = false
        cloud.inject(cloud.values("ask:service:").keys.single(), """{"model":"y","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        a.pass(); a.settle()
        rounds(a, b)
        assertEquals("y", onA.current().model, "A took the later edit")
        assertEquals("y", cloud.modelOf(cloud.values("ask:service:").keys.single()), "and did not push its own value over it")
    }

    /** Round 5 (4): an own row that differs from the edit in the key flag is not the edit. */
    @Test
    fun `an Ask row that differs from the edit only in the key flag does not clear its mark`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m1", "key-on-b"))
        rounds(a, b)
        cloud.pushesFail = true
        onB.save(AskServiceConfig(ASK_OLD, "m2", "key-on-b"))
        b.settle(); runCatching { b.pass() }; b.settle()
        val own = cloud.values("ask:service:").keys.single()
        cloud.inject(own, """{"model":"m2","hasKey":false,"fp":"${fp(ASK_OLD)}"}""")
        runCatching { b.pass() }; b.settle() // the own row comes back with the model of the edit and no key
        cloud.inject("ask:service:$LOW_ID", """{"model":"theirs","hasKey":false,"fp":"${fp(ASK_OLD)}"}""")
        runCatching { b.pass() }; b.settle(); b.settle()
        cloud.pushesFail = false
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_OLD, "m2", "key-on-b"), onB.current(), "the edit with its key is kept")
        assertTrue(""""hasKey":true""" in cloud.values("ask:service:").getValue("ask:service:$LOW_ID"), "and pushed onto the winner row")
    }

    // ---- Round 5 stress: the mark that clears on an accepted push must not lose an edit ----

    /**
     * Finding 1 (QA-BUG-3501), B to C to B: B is pushed and in flight when C and then B again are edited (the outbox does not coalesce:
     * a queued C stays behind B). B's answer equals local B and clears the mark; whatever is queued behind it must still end both sides on B.
     * Four orderings (the edits settled into the outbox while B is in flight, or not); 50 cycles passed once (6 s), 12 are kept.
     */
    @Test
    fun `an edit that goes to C and back to B while B is in flight ends on B on the server and on both phones`() = twoPhones(instrumentSecondOutbox = true) { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m", "key-on-b"))
        rounds(a, b)
        val outside = CoroutineScope(Dispatchers.Default)
        try {
            repeat(12) { cycle ->
                val one = "b$cycle"
                val two = "c$cycle"
                onB.save(AskServiceConfig(ASK_OLD, one, "key-on-b"))
                assertTrue(b.settle(), "the first edit is queued")
                b.afterMarked = {
                    b.afterMarked = null
                    outside.async {
                        onB.save(AskServiceConfig(ASK_OLD, two, "key-on-b"))
                        if (cycle % 4 >= 2) b.settle()
                        onB.save(AskServiceConfig(ASK_OLD, one, "key-on-b"))
                        if (cycle % 2 == 1) b.settle()
                    }.await()
                }
                assertNotNull(b.pass(), "cycle $cycle: the pass ended")
                assertNull(b.afterMarked, "cycle $cycle: the edits ran while the first one was in flight")
                rounds(a, b)
                val row = cloud.values("ask:service:").keys.single()
                assertEquals(one, cloud.modelOf(row), "cycle $cycle: the server ends on B")
                assertEquals(one, onB.current().model, "cycle $cycle: and so does the phone that edited")
            }
        } finally {
            outside.cancel()
        }
    }

    /** Finding 2 (QA-BUG-3502): the push was accepted and the process died before markAccepted: the memory is gone and the mark stays; the own row coming back clears it. */
    @Test
    fun `an Ask edit whose accepted answer was lost with the process is cleared by its own row and then yields to a later edit`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m0", "key-on-b"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "x", "key-on-b"))
        b.settle()
        cloud.pullsNothing = true // the own row does not come back in the pass that pushes it
        b.pass()
        b.koin.get<ParrotCloudReaderSettingsSync>().takeAccepted() // the process died here: what was in memory is gone
        cloud.pullsNothing = false
        val row = cloud.values("ask:service:").keys.single()
        assertEquals("x", cloud.modelOf(row), "the server holds the edit")
        b.pass(); b.settle() // the own row comes back: the server's word, it clears the mark
        cloud.inject(row, """{"model":"y","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals("y", onB.current().model, "the later edit of the other phone reaches B")
        assertEquals("y", cloud.modelOf(row), "and B did not push x over it")
    }

    /** Finding 2, the known limit (QA-BUG-3505): the pull cursor passed the own row before the accepted answer was lost, so the row is not pulled again. */
    @Test
    fun `an Ask edit whose accepted answer was lost after the pull cursor passed its row ends on the later edit of the other phone`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m0", "key-on-b"))
        rounds(a, b)
        onB.save(AskServiceConfig(ASK_OLD, "x", "key-on-b"))
        b.settle()
        b.pass() // pushes, and pulls its own row in the same pass: the cursor is past it
        b.koin.get<ParrotCloudReaderSettingsSync>().takeAccepted() // lost before the owners were told
        val row = cloud.values("ask:service:").keys.single()
        cloud.inject(row, """{"model":"y","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        rounds(a, b)
        assertEquals("y", cloud.modelOf(row), "B did not push x over the later edit")
        assertEquals("y", onB.current().model)
    }

    /** Finding 3 (QA-BUG-3503): a push accepted under one profile never clears the mark of another profile's setup. */
    @Test
    fun `an accepted push of one profile does not clear the edit mark of the setup of another profile`() = twoPhones { cloud, _, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m0", "key-on-b"))
        b.settle(); b.pass(); b.settle()
        onB.save(AskServiceConfig(ASK_OLD, "x", "key-on-b"))
        b.settle()
        cloud.pullsNothing = true
        b.pass()
        cloud.pullsNothing = false
        val accepted = b.koin.get<ParrotCloudReaderSettingsSync>().takeAccepted()
        assertTrue(accepted.values.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it) }.any { it.first.startsWith("ask:service:") && "\"x\"" in it.second.orEmpty() }, "the push of x under $PROFILE was accepted")
        val users = b.koin.get<UserRegistry>()
        users.createProfile("other", "Other", null)
        users.setActiveProfile("other")
        val otherKey = PreferencesKey.UserScoped("other", PreferencesKey.AskService.name)
        onB.save(AskServiceConfig(ASK_OLD, "m0", "key-on-b"))
        onB.save(AskServiceConfig(ASK_OLD, "x", "key-on-b"))
        assertTrue(""""unconfirmed":true""" in b.preferences.getStringOrNull(otherKey).orEmpty(), "the other profile's setup holds an unconfirmed edit of the same values")
        // markAccepted checks the profile once, before it takes the answers: here the switch comes after the check.
        val values = accepted.values.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it) }.associate { it.first to it.second!! }
        b.koin.getAll<SyncedDefinitions>().forEach { it.pushConfirmed(values.filterKeys(it::owns)) }
        assertTrue(""""unconfirmed":true""" in b.preferences.getStringOrNull(otherKey).orEmpty(), "A's payload did not clear the mark of the other profile's setup")
    }

    /** F1: an edit queued while the push fails is not on the account; a second reconcile must not clear its mark, so a smaller id row does not take it away. */
    @Test
    fun `an Ask edit made while the push fails survives a second reconcile and a smaller id row and is pushed onto it`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "b1", "key-on-b"))
        rounds(a, b)
        cloud.pushesFail = true
        onB.save(AskServiceConfig(ASK_OLD, "b-edit", "key-on-b"))
        cloud.inject("ask:service:$LOW_ID", """{"model":"theirs","hasKey":true,"fp":"${fp(ASK_OLD)}"}""") // the smaller id row arrives while the push still fails
        b.settle(); runCatching { b.pass() }; b.settle(); b.settle()
        cloud.pushesFail = false
        rounds(a, b)
        assertEquals("b-edit", onB.current().model, "the edit the account never saw is kept")
        assertEquals("b-edit", cloud.modelOf("ask:service:$LOW_ID"), "and pushed onto the winner row")
    }

    @Test
    fun `a speech edit made while the push fails survives a second reconcile and a smaller id row and is pushed onto it`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-b")
        onB.save(old, keyTyped = true)
        rounds(a, b)
        cloud.pushesFail = true
        onB.save(old.copy(model = "b-edit", voice = "b-voice"), keyTyped = true)
        cloud.inject("tts:endpoint:$LOW_ID", """{"model":"theirs","voice":"v","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""") // the smaller id row arrives while the push still fails
        b.settle(); runCatching { b.pass() }; b.settle(); b.settle()
        cloud.pushesFail = false
        rounds(a, b)
        assertEquals("b-edit", onB.current().model, "the edit the account never saw is kept")
        assertEquals("b-edit", cloud.modelOf("tts:endpoint:$LOW_ID"), "and pushed onto the winner row")
    }

    /** F2: A's fresh edited row was accepted; another phone then edits that row and only its latest value comes back: A takes it and does not push its own value over it. */
    @Test
    fun `an Ask edit accepted on a fresh row gives way to a later edit of the other phone on the same row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<AskSettingsStore>()
        onA.save(AskServiceConfig(ASK_OLD, "m0", "key-on-a"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onA.save(AskServiceConfig(ASK_OLD, "x", "key-on-a")) // a fresh row, edited while detached
        a.settle()
        a.pass() // the push of the fresh row is accepted
        // The other phone takes A's row and edits it before A reconciles again: A's next pull holds only the latest value, no echo of its own.
        cloud.inject(cloud.values("ask:service:").keys.single(), """{"model":"y","hasKey":true,"fp":"${fp(ASK_OLD)}"}""")
        a.pass(); a.settle()
        rounds(a, b)
        assertEquals("y", onA.current().model, "A took the later edit")
        assertEquals("y", cloud.modelOf(cloud.values("ask:service:").keys.single()), "and did not push its own value over it")
    }

    @Test
    fun `a speech edit accepted on a fresh row gives way to a later edit of the other phone on the same row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onA.save(old.copy(model = "x"))
        a.settle()
        a.pass() // the push of the fresh row is accepted
        cloud.inject(cloud.values("tts:endpoint:").keys.single(), """{"model":"y","voice":"af_bella","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        a.pass(); a.settle()
        rounds(a, b)
        assertEquals("y", onA.current().model, "A took the later edit")
        assertEquals("y", cloud.modelOf(cloud.values("tts:endpoint:").keys.single()), "and did not push its own value over it")
    }

    /** F4: a new address typed over an edited setup starts a row of its own with the local values and takes nothing of the old row back. */
    @Test
    fun `an Ask service moved to a new address while edited pushes the new row with its own values`() = twoPhones { cloud, a, b ->
        val onB = b.koin.get<AskSettingsStore>()
        onB.save(AskServiceConfig(ASK_OLD, "m1", "key-on-b"))
        rounds(a, b)
        cloud.pushesFail = true
        onB.save(AskServiceConfig(ASK_OLD, "m2", "key-on-b"))
        b.settle(); runCatching { b.pass() }; b.settle()
        onB.save(AskServiceConfig(ASK_NEW, "m3", "key-on-b"))
        cloud.pushesFail = false
        rounds(a, b)
        assertEquals(AskServiceConfig(ASK_NEW, "m3", "key-on-b"), onB.current(), "B keeps the new address and its model")
        val rows = cloud.values("ask:service:").filterValues { fp(ASK_NEW) in it }
        assertEquals(listOf("m3"), rows.keys.map { cloud.modelOf(it) }, "the new address has a row with the local model")
    }

    /** Item 3: a third address typed on the phone left behind makes its own row and sends no removal for the row the other phone moved. */
    @Test
    fun `a third speech address typed after the row moved makes a row of its own and leaves the moved row alone`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        val new = "https://new-tts.example.org/v1"
        val third = "https://third-tts.example.org/v1"
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.save(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), keyTyped = true)
        rounds(a, b)
        onB.save(SpeechEndpointConfig(third, "third-model", "tv", "key-on-b"), keyTyped = true)
        rounds(a, b)
        rounds(a, b) // its own row is pushed and leftRow is cleared: the moved row must still survive further passes
        assertEquals(setOf(fp(new), fp(third)), cloud.fps("tts:endpoint:").toSet(), "two rows, one per address")
        assertEquals(SpeechEndpointConfig(new, "tts-1", "nova", "key-on-a"), onA.current(), "A kept its row")
        assertEquals(0, cloud.removals("tts:endpoint:"), "nothing removed")
    }

    /** F1 for the speech server. */
    @Test
    fun `a speech server re-saved after a removal and one added at once on the other phone end on one live row`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(old.copy(model = "tts-b", voice = "nova", apiKey = "key-on-b"))
        b.settle(); b.pass(); b.settle()
        onA.save(old.copy(model = "tts-a2", voice = "alloy"))
        a.pass(); b.pass(); a.settle(); b.settle()
        rounds(a, b, times = 2)
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "exactly one live row")
        assertEquals(onA.current().model, onB.current().model, "both phones on the one row")
        onA.save(old.copy(model = "later-a", voice = "later", apiKey = "key-on-a"))
        rounds(a, b)
        assertEquals("later-a", onB.current().model, "an edit on A reaches B")
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "still one row")
    }

    /** F1 for the speech server: a live row of a larger id loses. */
    @Test
    fun `a speech server re-saved after a removal keeps its own row when another live row for its address has a larger id`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(old.copy(model = "tts-b", voice = "nova", apiKey = "key-on-b"))
        rounds(a, b)
        val own = cloud.values("tts:endpoint:").keys.single()
        val before = cloud.removals("tts:endpoint:")
        cloud.inject("tts:endpoint:$HIGH_ID", """{"model":"other","voice":"v","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        rounds(a, b)
        assertEquals(before, cloud.removals("tts:endpoint:"), "B's own row was not removed")
        assertTrue(own in cloud.values("tts:endpoint:").keys, "B kept its own row")
    }

    /** F2 for the speech server. */
    @Test
    fun `a speech server edited while detached and pushed takes a later row of its address with its newer model and voice`() = twoPhones { cloud, a, b ->
        val onA = a.koin.get<SpeechEndpointStore>()
        val onB = b.koin.get<SpeechEndpointStore>()
        val old = SpeechEndpointConfig("https://tts.example.org/v1", "kokoro", "af_bella", "key-on-a")
        onA.save(old)
        rounds(a, b)
        onB.save(old.copy(model = "mine", voice = "v", apiKey = "key-on-b"))
        rounds(a, b)
        onA.clear()
        rounds(a, b)
        onB.save(old.copy(model = "b-model", voice = "b-voice", apiKey = "key-on-b"))
        rounds(a, b)
        assertEquals(listOf(fp(old.baseUrl)), cloud.fps("tts:endpoint:"), "B pushed its row")
        cloud.inject("tts:endpoint:$LOW_ID", """{"model":"newer-model","voice":"newer-voice","kind":"OPENAI","fp":"${fp(old.baseUrl)}"}""")
        rounds(a, b)
        assertEquals(old.copy(model = "newer-model", voice = "newer-voice", apiKey = "key-on-b"), onB.current(), "B took the newer model and voice")
        assertEquals(listOf("tts:endpoint:$LOW_ID"), cloud.values("tts:endpoint:").keys.toList(), "one live row, the smaller id")
    }

    /**
     * Setups from before ids that share an address share a row name. Every new setup has its own id, so only a stored list from an older
     * app can be that way: the row is then none of theirs, whatever the other phone does with it, until one is left.
     */
    @Test
    fun `a row two stored setups of one address share is ignored by both and not sent back and the one left takes it`() = twoPhones { cloud, a, b ->
        val base = "https://opds.example.org/feed"
        val oldName = SourceDefinition.nameOf(ServerType.Opds, base, emptyList(), SALT)
        a.holdLegacyCatalogues("First library" to base)
        b.holdLegacyCatalogues("First library" to "$base?library_id=1", "Second library" to "$base?library_id=2")
        a.publish()
        assertEquals(listOf(oldName), cloud.values("src:").keys.toList())
        val syncedRow = cloud.values("src:").getValue(oldName)
        rounds(b)
        assertEquals(listOf("added"), cloud.writes("src:"), "B does not send a row it cannot tell the setup of")
        assertEquals(syncedRow, cloud.values("src:").getValue(oldName))
        val both = b.catalogues()

        a.registry.updateServer(a.catalogues().single().copy(name = "Renamed remotely"))
        rounds(a, b)
        assertEquals(both, b.catalogues(), "a remote edit is applied to neither setup")
        assertEquals(listOf("added", "added"), cloud.writes("src:"), "B does not send its own version of the edited row")

        a.registry.removeServer(a.catalogues().single().id)
        rounds(a, b)
        assertEquals(both, b.catalogues(), "a remote removal is applied to neither setup")
        assertEquals(listOf("added", "added", "removed"), cloud.writes("src:"), "B does not bring the removed row back")
        assertEquals(emptyMap(), cloud.values("src:"))

        b.registry.removeServer(both.last().id)
        rounds(b, a)
        assertEquals(both.take(1), b.catalogues())
        assertEquals(listOf("added", "added", "removed", "added"), cloud.writes("src:"), "the setup left is the row again")
        assertEquals(oldName, cloud.values("src:").keys.single())
    }

    /** One more setup from before ids, joining the ones the phone has: a stored list that now holds two of one address, read in by a reload. */
    private suspend fun Phone.addLegacySibling(name: String, url: String): ServerConfig {
        val sibling = ServerConfig("old-$name", name, ServerType.Opds, url, 1L)
        preferences.putObject(PreferencesKey.UserScoped(PROFILE, "CatalogueSources"), catalogues() + sibling)
        reloadRegistry()
        return catalogues().single { it.id == sibling.id }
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
        val base = "https://opds.example.org/shelf"
        val firstUrl = "$base?library_id=1"
        b.holdLegacyCatalogues("First library" to firstUrl)
        val first = b.catalogues().single()
        if (simultaneousRemoteEdit) a.holdLegacyCatalogues("Mine" to firstUrl)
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
            assertNotNull(a.pass(), "A takes the row for the setup it has")
            assertTrue(a.settle())
            val onA = a.catalogues().single()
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

        suspend fun addSibling() = b.addLegacySibling("Second library", "$base?library_id=2")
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
        assertEquals(2, b.catalogues().size, "both setups are still here")

        b.registry.removeServer(second.id)
        assertTrue(b.settle())
        val finalName = if (simultaneousRemoteEdit) {
            // The row the pull left waiting while two servers shared the address is taken by the one left: the newer account row wins.
            assertTrue(sourceMutations().isEmpty())
            "Latest from A"
        } else {
            assertEquals(latestRevision, sourceMutations().single().baseRevision, "the explicit choice is based on the newest remote write")
            "Changed offline"
        }
        repeat(2) { assertNotNull(b.pass()); assertTrue(b.settle()) }
        assertNotNull(a.pass())
        assertTrue(a.settle())
        assertEquals(if (simultaneousRemoteEdit) writesBeforeB else writesBeforeB + "added", cloud.writes("src:"))
        assertEquals(finalName, b.catalogues().single().name)
        if (!simultaneousRemoteEdit) a.holdLegacyCatalogues("Mine" to firstUrl) // A has the same address from before ids
        repeat(2) { assertTrue(a.settle()); assertNotNull(a.pass()) }
        assertTrue(a.settle())
        assertEquals(finalName, a.catalogues().single().name)
    }

    /** One account's rows as Parrot Cloud keeps them: a revision per write, the newest of each row in the change feed, a stale push refused. */
    private class Cloud {
        private class Write(val type: String, val id: String, val payload: String, val revision: Long)
        private val log = mutableListOf<Write>()

        /** Runs once, inside the next pull: the pass that asked holds its phone's database session then. */
        @Volatile var duringPull: (suspend () -> Unit)? = null

        /** Rows per page of a pull (the account's own page size is larger than any test's feed). */
        @Volatile var pageSize = Int.MAX_VALUE

        /** The pull after this many pulls fails, as a lost connection would end a pass between two pages; null: none fails. */
        @Volatile var failAfterPulls: Int? = null

        /** While true every push fails, as a lost connection would end it. */
        @Volatile var pushesFail = false

        /** While true an accepted push answers with no revision, as a server that only says "accepted" would. */
        @Volatile var acceptsWithoutRevision = false

        /** While true a pull brings nothing, so a phone does not see the row it just pushed come back. */
        @Volatile var pullsNothing = false
        private var pulls = 0

        /** Per write of a `pref_` row whose name starts with [prefix], in order: added (a value) or removed. */
        fun writes(prefix: String): List<String> = synchronized(log) {
            log.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.payload) }.filter { it.first.startsWith(prefix) }.map { if (it.second == null) "removed" else "added" }
        }

        /** The newest value of each `pref_` row whose name starts with [prefix]: name -> value (a removed row is left out). */
        fun values(prefix: String): Map<String, String> = synchronized(log) {
            log.groupBy { it.id }.values.mapNotNull { AppPreferenceSyncPolicy.decodeRow(it.last().payload) }
                .filter { it.first.startsWith(prefix) }.mapNotNull { (name, value) -> value?.let { name to it } }.toMap()
        }

        /** Puts a `pref_` row on the account as another app version would have pushed it (a null value is a removal). */
        fun inject(name: String, value: String?) = synchronized(log) {
            val id = AppPreferenceSyncPolicy.rowKey(name)
            log += Write(SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS, id, AppPreferenceSyncPolicy.encodeRow(name, value), log.size + 1L)
        }

        fun revisionOf(name: String): Long = synchronized(log) {
            log.last { AppPreferenceSyncPolicy.decodeRow(it.payload)?.first == name }.revision
        }

        val transport = object : LibraryMutationSyncTransport {
            override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?) = synchronized(log) {
                if (pushesFail) throw IllegalStateException("the push was lost")
                mutations.map { mutation ->
                    val newest = log.lastOrNull { it.type == mutation.entityType && it.id == mutation.entityId }
                    if (newest != null && newest.revision != mutation.baseRevision) {
                        SyncMutationResponse(mutation.mutationId, "conflict", newest.revision, newest.change(), "a newer row")
                    } else {
                        log += Write(mutation.entityType, mutation.entityId, mutation.payload, log.size + 1L)
                        SyncMutationResponse(mutation.mutationId, "accepted", log.size.toLong().takeUnless { acceptsWithoutRevision }, null, null)
                    }
                }
            }

            // Only the settings rows come back: the other kinds a pass sends (shelves) are accepted and are not this test's.
            override suspend fun pull(cursor: String?, limit: Int): SyncChangePage {
                duringPull?.also { duringPull = null }?.invoke()
                failAfterPulls?.let { if (pulls++ >= it) throw IllegalStateException("the connection was lost between two pages") }
                if (pullsNothing) return SyncChangePage(emptyList(), cursor ?: "0", hasMore = false)
                return page(cursor, minOf(limit, pageSize))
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
            // Every phone of the account holds the account's one salt (fix 6); a definition row is named with it.
            AddressSalt.store(preferences, ACCOUNT, SALT)
            preferences.putString(PreferencesKey.CloudSessionAccount(PROFILE), ACCOUNT)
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
        val SALT = ByteArray(16) { it.toByte() }
        const val X = "http://x.example.org:13378"
        const val Y = "http://y.example.org:13378"
        const val Z = "http://z.example.org:13378"
        const val W = "http://w.example.org:13378"
        val OTHER_SALT = ByteArray(16) { (it + 100).toByte() }
        const val ASK_OLD = "https://ask.example.org/v1"
        const val ASK_NEW = "https://new-ask.example.org/v1"
        const val BOOK = "6b1d4a3f-0c2e-5d7a-9b1c-2f3e4d5a6b7c"
        const val PASS_LIMIT_MS = 10_000L
    }
}

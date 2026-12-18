package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.books.toPositionRecord
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.books.BooksDatabaseImpl
import com.retro99.database.implementation.dao.books.BooksSqlDelightDao
import com.retro99.database.implementation.dao.books.SyncedReadingSqlDelightDao
import com.retro99.database.implementation.dao.links.LinkedCopyWritesDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncCheckpointDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxDatabaseImpl
import com.retro99.database.implementation.dao.sync.SyncOutboxSqlDelightDao
import com.retro99.epub.api.EpubPlace
import com.retro99.epub.api.EpubPointerToParrot
import com.retro99.epub.api.EpubXPointerConverter
import com.retro99.epub.api.ParrotToXPointer
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.api.parseKoXPointer
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.kosync.KosyncApi
import com.retro99.server.kosync.KosyncApiProvider
import com.retro99.server.kosync.KosyncBook
import com.retro99.server.kosync.KosyncBookLocator
import com.retro99.server.kosync.KosyncChapterShares
import com.retro99.server.kosync.KosyncFormat
import com.retro99.server.kosync.KosyncLocatedBook
import com.retro99.server.kosync.KosyncPositionOutboxMirror
import com.retro99.server.kosync.KosyncProgressSyncAdapter
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullEngine
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * KOReader sync (adapter, mirror, real engine) against this module's real position and outbox code on in-memory SQLite:
 * the unassigned rows, generations and baseline row behave as they do on a phone. Only the server, the EPUB converter and the
 * book's file are fakes.
 */
class RealDatabaseKosyncTest {
    private companion object {
        const val BOOK = "book-1"
        const val DOC = "bbe5d5aa8e3560233592c86300c87f3f"
        const val SERVER = "kosync-1"
        const val ME = "parrot-me"
        const val EARLIER = "2026-11-12T10:00:00Z"
        const val T_EARLIER = 1_794_477_600_000L
        const val LATER_SECONDS = 1_794_481_200L
    }

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var books: BooksDatabaseImpl
    private lateinit var outbox: SyncOutboxDatabaseImpl
    private val docs = mutableMapOf<String, kotlinx.serialization.json.JsonObject>()
    private val puts = mutableListOf<kotlinx.serialization.json.JsonObject>()
    private var clock = 1_794_480_000L
    private val converter = Converter()

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        databaseManager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        books = BooksDatabaseImpl(BooksSqlDelightDao(databaseManager))
        outbox = SyncOutboxDatabaseImpl(SyncOutboxSqlDelightDao(databaseManager))
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking { databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID, block) }

    private val server = ServerConfig(id = SERVER, name = "KOReader sync", type = ServerType.Kosync, baseUrl = "http://nas.home:17200", addedAt = 0L)
    /** Live: a test changes the saved login the way signing in again does. */
    private val credentials = mutableMapOf(SERVER to ServerCredentials(SERVER, "rok", "5f4dcc3b5aa765d61d8327deb882cf99"))
    private val registry = Registry(listOf(server), credentials)
    /** The key the server accepts; any other login gets 401. */
    /** Every request that reached the server, refused or not. */
    private var attempts = 0
    private var acceptedKey = "5f4dcc3b5aa765d61d8327deb882cf99"
    private val issues = com.retro99.server.kosync.KosyncIssues()
    private val mirror by lazy { KosyncPositionOutboxMirror(registry, books, outbox, issues) }
    private val adapter by lazy {
        KosyncProgressSyncAdapter(
            syncOutboxPreflight = SyncOutboxPreflight(outbox),
            progressSyncEngine = ProgressSyncEngine(outbox, books, LinkedCopyWritesDatabaseImpl(databaseManager), SyncedReadingSqlDelightDao(databaseManager)),
            syncBoundedPass = SyncBoundedPass(SyncPullEngine(SyncCheckpointDatabaseImpl(com.retro99.database.implementation.dao.sync.SyncCheckpointSqlDelightDao(databaseManager)))),
            syncOutboxDatabase = outbox,
            positionDatabase = books,
            serverRegistry = registry,
            profileDatabaseSession = databaseManager,
            userRegistry = NoProfiles,
            apis = KosyncApiProvider { KosyncApi(client(), it) },
            locator = KosyncBookLocator { KosyncLocatedBook(DOC, KosyncBook(BOOK, null, KosyncFormat.Epub, "/books/frankenstein.epub", null)) },
            converter = converter,
            chapterShares = KosyncChapterShares { _, href, progression -> (href.removePrefix("ch").removeSuffix(".xhtml").toInt() - 1 + progression) / 4 },
            installationDeviceIdentity = InstallationDeviceIdentity { SourceDeviceIdentity(ME, "Pixel test") },
            issues = issues,
        )
    }

    private fun client() = HttpClient(
        MockEngine { request ->
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            attempts++
            if (request.headers["x-auth-key"] != acceptedKey) return@MockEngine respond("""{"code":2001,"message":"Unauthorized"}""", HttpStatusCode.Unauthorized, json)
            if (request.method == HttpMethod.Put) {
                val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                puts += body
                docs[body.getValue("document").jsonPrimitive.content] = kotlinx.serialization.json.JsonObject(body + ("timestamp" to Json.parseToJsonElement("${clock++}")))
                respond("""{"document":"$DOC","timestamp":${clock - 1}}""", HttpStatusCode.OK, json)
            } else {
                respond(docs[request.url.encodedPath.substringAfterLast('/')]?.toString() ?: "{}", HttpStatusCode.OK, json)
            }
        },
    )

    /** What savePosition queues for a book in the local library: the place, and a row for Parrot Cloud with no account yet. */
    private fun readLikeSavePosition(href: String, progression: Double, generation: Long = 1L) = inProfile {
        val place = PositionRecord(
            bookUuid = BOOK, libraryBookId = BOOK, localGeneration = generation, remoteRevision = null, timestamp = T_EARLIER,
            createdAt = EARLIER, updatedAt = EARLIER, locatorHref = href, locatorType = "application/xhtml+xml", locatorTitle = null,
            locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = progression, totalChapters = null,
            totalDurationMs = null, totalProgression = (href.removePrefix("ch").removeSuffix(".xhtml").toInt() - 1 + progression) / 4,
            position = null, observedAt = EARLIER, sourceDeviceId = ME, deviceName = "Pixel test",
        )
        books.upsertPositionWithMutation(
            place,
            SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, SyncOutboxEntry.OPERATION_UPSERT, "{}", localGeneration = generation),
        )
        mirror.positionSaved(BOOK)
    }

    private fun sync(reason: SyncTriggerReason, urgency: SyncUrgency = SyncUrgency.ROUTINE) = runBlocking {
        adapter.execute(SyncRequest(reason, SyncScope.Books(setOf(BOOK)), urgency)) { _, _, _ -> }
    }

    private fun koreaderIsAt(href: String, progression: Double) {
        converter.answer = EpubPlace(href, progression, null)
        docs[DOC] = Json.parseToJsonElement(
            """{"document":"$DOC","progress":"/body/DocFragment[3]/body/p[4]/text().0","percentage":0.5,"device":"Kobo Clara","device_id":"kobo-1","timestamp":$LATER_SECONDS}""",
        ).jsonObject
    }

    @Test
    fun `a reader with only KOReader sync reads closes and is moved forward without being asked`() {
        readLikeSavePosition("ch2.xhtml", 0.5)
        assertIs<SyncResult.Completed>(sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT))
        assertEquals(1, puts.size)
        koreaderIsAt("ch3.xhtml", 0.5)

        assertIs<SyncResult.Completed>(sync(SyncTriggerReason.BOOK_OPEN))

        inProfile {
            val stored = books.getPositionByBookUuid(BOOK)!!
            assertEquals("ch3.xhtml", stored.locatorHref)
            assertEquals(0.625, stored.totalProgression)
            assertNull(books.getRemotePositionByBookUuid(BOOK), "a baseline is a question; nothing was to ask")
            // Parrot Cloud's row is still its own, waiting for an account.
            assertEquals(1, outbox.getPendingIncludingUnassigned("nobody").count { it.cloudUserId == null })
        }
    }

    @Test
    fun `the same user is asked when KOReader went back`() {
        readLikeSavePosition("ch3.xhtml", 0.5)
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)
        koreaderIsAt("ch1.xhtml", 0.2)

        sync(SyncTriggerReason.BOOK_OPEN)

        inProfile {
            assertEquals("ch3.xhtml", books.getPositionByBookUuid(BOOK)!!.locatorHref)
            assertEquals("ch1.xhtml", books.getRemotePositionByBookUuid(BOOK)!!.locatorHref)
        }
    }

    @Test
    fun `a Parrot Cloud baseline left in the same open is neither replaced nor deleted`() {
        readLikeSavePosition("ch2.xhtml", 0.5)
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)
        val cloudQuestion = inProfile {
            books.upsertRemotePosition(books.getPositionByBookUuid(BOOK)!!.let {
                it.toPositionRecord().copy(locatorHref = "ch4.xhtml", origin = "remote", sourceDeviceId = "cloud-device", remoteRevision = 9L)
            })
            books.getRemotePositionByBookUuid(BOOK)
        }

        for (place in listOf("ch3.xhtml" to 0.5, "ch1.xhtml" to 0.1, "ch2.xhtml" to 0.5)) {
            koreaderIsAt(place.first, place.second)
            sync(SyncTriggerReason.BOOK_OPEN)
        }
        readLikeSavePosition("ch2.xhtml", 0.6, generation = 2L)
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)

        inProfile {
            assertEquals(cloudQuestion, books.getRemotePositionByBookUuid(BOOK))
            assertEquals("ch2.xhtml", books.getPositionByBookUuid(BOOK)!!.locatorHref)
        }
    }

    @Test
    fun `a refused login keeps the place and it is sent once the password is fixed`() {
        acceptedKey = "right-key"
        credentials[SERVER] = ServerCredentials(SERVER, "rok", "wrong-key")
        readLikeSavePosition("ch2.xhtml", 0.5)

        val refused = sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)

        assertIs<SyncResult.Failed>(refused, "the refusal is reported")
        assertEquals(0, puts.size)
        inProfile { assertEquals(1, outbox.getPending(SERVER).size, "the place waits for the password") }

        // Closing again with the same login: nothing is sent, the place is still there.
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)
        inProfile { assertEquals(1, outbox.getPending(SERVER).size) }
        assertEquals(0, puts.size)

        credentials[SERVER] = ServerCredentials(SERVER, "rok", "right-key") // signing in again
        assertIs<SyncResult.Completed>(sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT))

        assertEquals(1, puts.size, "the kept place arrived")
        inProfile { assertEquals(0, outbox.getPending(SERVER).size) }
    }

    @Test
    fun `a held place replaced by a page turn keeps its hold and is not asked again with the same login`() {
        acceptedKey = "right-key"
        credentials[SERVER] = ServerCredentials(SERVER, "rok", "wrong-key")
        readLikeSavePosition("ch2.xhtml", 0.5)
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)
        assertEquals(1, attempts)

        readLikeSavePosition("ch2.xhtml", 0.6, generation = 2L) // a page turn replaces the held row
        sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT)

        assertEquals(1, attempts, "the refused login was asked again on the next close")
        inProfile { assertEquals(1, outbox.getPending(SERVER).size) }

        credentials[SERVER] = ServerCredentials(SERVER, "rok", "right-key")
        assertIs<SyncResult.Completed>(sync(SyncTriggerReason.READER_CHECKPOINT, SyncUrgency.URGENT))
        assertEquals(1, puts.size)
    }

    @Test
    fun `saving a place costs the mirror one lookup one pending read and one coalesce`() {
        // QA-BUG-0333: replaces two wall-clock bounds (5 ms) that were too loose to see extra work and too tight under load.
        // The work per save is counted instead: any added database call (or a loop over rows) changes these numbers on any machine.
        readLikeSavePosition("ch2.xhtml", 0.5)
        val calls = mutableListOf<String>()
        fun <T : Any> counting(type: Class<T>, real: T): T = type.cast(
            java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(type)) { _, method, args ->
                calls += method.name
                try { method.invoke(real, *(args ?: emptyArray())) } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
            },
        )!!
        val counted = KosyncPositionOutboxMirror(
            registry,
            counting(com.retro99.database.api.books.PositionDatabase::class.java, books),
            counting(com.retro99.database.api.sync.SyncOutboxDatabase::class.java, outbox),
            issues,
        )
        inProfile { counted.positionSaved(BOOK) }
        assertEquals(listOf("getPositionByBookUuid", "getPending", "coalesce"), calls, "database work per save with one account")
    }

    @Test
    fun `without a KOReader account the mirror touches no database at all on a save`() = runBlocking {
        // QA-BUG-0244: this pinned a 100 microsecond timing bound that failed under build load. What the bound meant is that
        // a save with no account does no database work, which is counted here instead, so load cannot move it.
        var calls = 0
        val untouched = { _: Any, _: java.lang.reflect.Method, _: Array<Any?>? -> calls++; throw UnsupportedOperationException() }
        val positions = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(com.retro99.database.api.books.PositionDatabase::class.java), untouched) as com.retro99.database.api.books.PositionDatabase
        val queue = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(com.retro99.database.api.sync.SyncOutboxDatabase::class.java), untouched) as com.retro99.database.api.sync.SyncOutboxDatabase
        KosyncPositionOutboxMirror(Registry(listOf(server), emptyMap()), positions, queue, issues).positionSaved(BOOK)
        assertEquals(0, calls, "a reader with no account reached the database $calls times")
    }

    private class Converter : EpubXPointerConverter {
        var answer: EpubPlace? = null
        override suspend fun toParrot(filePath: String, progress: String?, percentage: Double?): AppResult<EpubPointerToParrot> =
            Ok(EpubPointerToParrot(answer, XPointerRung.Full))
        override suspend fun fromParrot(filePath: String, href: String, progression: Double?, quote: TextQuote?): AppResult<ParrotToXPointer?> =
            Ok(ParrotToXPointer(requireNotNull(parseKoXPointer("/body/DocFragment[2]/body/p[3]/text().0")), com.retro99.epub.api.ParrotToXPointerRung.Progression))
    }

    private class Registry(private val servers: List<ServerConfig>, private val credentials: Map<String, ServerCredentials>) : ServerRegistry {
        override fun observeAllServers(): Flow<List<ServerConfig>> = emptyFlow()
        override suspend fun getAllServers() = servers
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
        override suspend fun updateServer(config: ServerConfig) = Unit
        override suspend fun removeServer(serverId: String) = Unit
        override suspend fun getServer(serverId: String) = servers.firstOrNull { it.id == serverId }
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = emptyFlow()
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = emptyFlow()
        override suspend fun isAuthenticated(serverId: String) = serverId in credentials
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = emptyFlow()
        override suspend fun getAuthenticatedServers() = servers.filter { it.id in credentials }
        override suspend fun saveCredentials(credentials: ServerCredentials) = Unit
        override suspend fun getCredentials(serverId: String) = credentials[serverId]
        override suspend fun clearCredentials(serverId: String) = Unit
        override suspend fun clearAllCredentials() = Unit
        override suspend fun deactivateServer(serverId: String) = Unit
    }

    private object NoProfiles : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = false
        override fun isProfileActive(): Boolean = false
    }
}

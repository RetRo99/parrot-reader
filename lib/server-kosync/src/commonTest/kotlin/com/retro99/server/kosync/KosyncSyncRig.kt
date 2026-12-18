package com.retro99.server.kosync

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullEngine
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Instant

internal const val BOOK_ID = "book-1"
internal const val BOOK_DOC = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
internal const val SERVER_ID = "kosync-1"
internal fun secondsAt(iso: String): Long = Instant.parse(iso).epochSeconds

/** A kosync server: one row per document, last writer wins, server clock as `timestamp`. */
internal class FakeKosyncServer {
    enum class Mode { Normal, Offline, HtmlWithOk, NotFoundJson, Unauthorized, Forbidden }

    var mode = Mode.Normal
    /** The server's clock for the next write. */
    var clock = secondsAt("2026-11-12T10:30:00Z")
    /** A slow server: every answer takes this long (real time). */
    var delayMillis = 0L
    val docs = mutableMapOf<String, JsonObject>()
    val puts = mutableListOf<JsonObject>()
    val gets = mutableListOf<String>()

    /** What KOReader's own PUT leaves on the server. */
    fun koreaderPut(document: String, progress: String, percentage: Double, deviceId: String, device: String, at: Long) {
        docs[document] = Json.parseToJsonElement(
            """{"document":"$document","progress":"$progress","percentage":$percentage,"device":"$device","device_id":"$deviceId","timestamp":$at}""",
        ).jsonObject
    }

    fun client() = HttpClient(
        MockEngine { request ->
            if (mode == Mode.Offline) throw RuntimeException("Unable to resolve host nas.home")
            if (delayMillis > 0) kotlinx.coroutines.delay(delayMillis)
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            if (mode == Mode.Unauthorized) return@MockEngine respond("""{"code":2001,"message":"Unauthorized"}""", HttpStatusCode.Unauthorized, json)
            if (mode == Mode.Forbidden) return@MockEngine respond("""{"code":2003,"message":"Invalid request"}""", HttpStatusCode.Forbidden, json)
            when {
                request.method == HttpMethod.Put && request.url.encodedPath == "/syncs/progress" -> {
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    puts += body
                    val timestamp = clock++
                    docs[body.getValue("document").jsonPrimitive.content] =
                        JsonObject(body + ("timestamp" to Json.parseToJsonElement(timestamp.toString())))
                    respond("""{"document":"x","timestamp":$timestamp}""", HttpStatusCode.OK, json)
                }
                request.method == HttpMethod.Get && request.url.encodedPath.startsWith("/syncs/progress/") -> {
                    gets += request.url.encodedPath.substringAfterLast('/')
                    when (mode) {
                        Mode.HtmlWithOk -> respond("<html>welcome to my router</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
                        Mode.NotFoundJson -> respond("""{"message":"no such thing"}""", HttpStatusCode.NotFound, json)
                        else -> respond(docs[request.url.encodedPath.substringAfterLast('/')]?.toString() ?: "{}", HttpStatusCode.OK, json)
                    }
                }
                else -> respond("{}", HttpStatusCode.NotFound, json)
            }
        },
    )
}

/** One installation of Parrot with a kosync account: its own database and device id, the shared [server]. */
internal class KosyncInstall(
    val server: FakeKosyncServer,
    val deviceId: String,
    located: Map<String, KosyncLocatedBook> = mapOf(BOOK_ID to EPUB_LOCATED),
    val converter: FakeConverter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body/p[3]/text().0")),
    val chapterShare: KosyncChapterShares = KosyncChapterShares { _, href, progression -> hrefTotal(href, progression) },
    withAccount: Boolean = true,
    /** A real local server instead of the fake: its address, the account's credentials and a real client. */
    val baseUrl: String = "http://nas.home:17200",
    val account: ServerCredentials = credentials(),
    clientFactory: () -> HttpClient = { server.client() },
    /** More KOReader sync accounts on the same install (ids kosync-2, kosync-3 ...), signed in like the first. */
    extraAccounts: Int = 0,
) {
    val outbox = InMemoryOutbox()
    val positions = InMemoryPositions(outbox)
    val config = ServerConfig(id = SERVER_ID, name = "KOReader sync", type = ServerType.Kosync, baseUrl = baseUrl, addedAt = 0L)
    private val configs = listOf(config) + (2..extraAccounts + 1).map { config.copy(id = "kosync-$it") }
    private val signedIn = if (withAccount) configs.associate { it.id to account.copy(serverId = it.id) } else emptyMap()
    val registry = FixedServerRegistry(configs, signedIn)
    val issues = KosyncIssues()
    val mirror = KosyncPositionOutboxMirror(
        serverRegistry = registry,
        positionDatabase = positions,
        syncOutboxDatabase = outbox,
        issues = issues,
    )
    val adapter = KosyncProgressSyncAdapter(
        syncOutboxPreflight = SyncOutboxPreflight(outbox),
        progressSyncEngine = ProgressSyncEngine(outbox, positions, NoLinkedCopyWrites, NoSyncedReading),
        syncBoundedPass = SyncBoundedPass(SyncPullEngine(NoCheckpoints)),
        syncOutboxDatabase = outbox,
        positionDatabase = positions,
        serverRegistry = registry,
        profileDatabaseSession = PassThroughProfile,
        userRegistry = NoUsers,
        apis = KosyncApiProvider { KosyncApi(clientFactory(), it) },
        locator = KosyncBookLocator { uuid -> located[uuid] },
        converter = converter,
        chapterShares = chapterShare,
        installationDeviceIdentity = InstallationDeviceIdentity { SourceDeviceIdentity(deviceId, "Pixel test") },
        issues = issues,
    )

    /** The person reads: the position is saved the way the reader saves it, then the mirror queues it. */
    suspend fun read(href: String, progression: Double, at: String, uuid: String = BOOK_ID, total: Double = hrefTotal(href, progression)) {
        val previous = positions.local[uuid]
        positions.local[uuid] = PositionRecord(
            bookUuid = uuid, libraryBookId = null, localGeneration = (previous?.localGeneration ?: 0L) + 1L, remoteRevision = previous?.remoteRevision,
            timestamp = Instant.parse(at).toEpochMilliseconds(), createdAt = at, updatedAt = at,
            locatorHref = href, locatorType = "application/xhtml+xml", locatorTitle = null, locatorTarget = null,
            audioTimestampMs = null, chapterIndex = null, progression = progression, totalChapters = null, totalDurationMs = null,
            totalProgression = total, position = null, origin = PositionEntity.ORIGIN_USER, observedAt = at,
            sourceDeviceId = deviceId, deviceName = "Pixel test",
        )
        mirror.positionSaved(uuid)
    }

    suspend fun open(uuid: String = BOOK_ID) = sync(SyncTriggerReason.BOOK_OPEN, SyncScope.Books(setOf(uuid)))
    suspend fun close(uuid: String = BOOK_ID) = sync(SyncTriggerReason.READER_CHECKPOINT, SyncScope.Books(setOf(uuid)), SyncUrgency.URGENT)

    suspend fun sync(reason: SyncTriggerReason, scope: SyncScope = SyncScope.All, urgency: SyncUrgency = SyncUrgency.ROUTINE): SyncResult? =
        adapter.execute(SyncRequest(reason = reason, scope = scope, urgency = urgency)) { _, _, _ -> }

    val rows get() = outbox.rows.filter { it.cloudUserId == SERVER_ID }

    companion object {
        fun credentials() = ServerCredentials(serverId = SERVER_ID, username = "rok", accessToken = "5f4dcc3b5aa765d61d8327deb882cf99")
    }
}

internal val EPUB_LOCATED = KosyncLocatedBook(BOOK_DOC, KosyncBook(BOOK_ID, null, KosyncFormat.Epub, "/books/a.epub", null))

/** Four chapters, each a quarter of the book. */
internal fun hrefTotal(href: String, progression: Double): Double = (href.removePrefix("ch").removeSuffix(".xhtml").toInt() - 1 + progression) / 4

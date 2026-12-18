package com.retro99.server.dropbox

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.result.AppResult
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.ServerBook
import io.ktor.client.engine.mock.MockRequestHandleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import io.ktor.http.HttpStatusCode
import okio.ByteString.Companion.encodeUtf8

const val SERVER = "srv"
const val ACCOUNT = "dbid:acct"

fun uuidOf(fileId: String): String = "$ACCOUNT:$fileId".encodeUtf8().sha256().hex().take(32)

fun fileJson(id: String, name: String, path: String, hash: String = "h-$id", size: Long = 100, rev: String = "r-$id") =
    """{".tag":"file","id":"$id","name":"$name","path_lower":"${path.lowercase()}","rev":"$rev","size":$size,"content_hash":"$hash"}"""

fun folderJson(id: String, name: String, path: String) =
    """{".tag":"folder","id":"$id","name":"$name","path_lower":"${path.lowercase()}"}"""

fun deletedJson(path: String) = """{".tag":"deleted","name":"gone","path_lower":"${path.lowercase()}"}"""

fun pageJson(cursor: String, hasMore: Boolean, vararg entries: String) =
    """{"entries":[${entries.joinToString(",")}],"cursor":"$cursor","has_more":$hasMore}"""

/** One scripted answer of the fake Dropbox: a status and a body. */
class Reply(val status: Int, val body: String)

fun ok(body: String) = Reply(200, body)
fun failure(status: Int, body: String = "{}") = Reply(status, body)

/** Answers the token route itself; every other call takes the next scripted [Reply]. */
class Dropbox {
    val script = ArrayDeque<Reply>()
    var tokenRevoked = false
    var networkDown = false
    val fake = FakeDropbox { req, n -> answer(req, n) }
    private fun MockRequestHandleScope.answer(req: io.ktor.client.request.HttpRequestData, n: Int) =
        if (networkDown) {
            // a real engine's message can hold the whole URL
            error("connect failed ${req.url}")
        } else if (req.route == "/oauth2/token" && tokenRevoked) {
            json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
        } else if (req.route == "/oauth2/token") {
            json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""")
        } else {
            val reply = script.removeFirstOrNull() ?: error("unscripted call ${req.route}")
            json(reply.body, HttpStatusCode.fromValue(reply.status))
        }

    fun reply(vararg replies: Reply) = replies.forEach { script += it }
    val calls get() = fake.requests.indices.filter { fake.requests[it].route != "/oauth2/token" }
    val routes get() = calls.map { fake.requests[it].route }
    fun body(call: Int) = fake.bodies[calls[call]]
}

class InMemoryFiles : DropboxFilesDatabase {
    val rows = mutableMapOf<String, DropboxFileEntity>()
    var applyCalls = 0
    var onGetAll: (suspend () -> Unit)? = null
    var failApply = false
    /** Runs when a row write starts: a way to act (cancel the caller) mid scan. */
    var onApply: (suspend () -> Unit)? = null
    override suspend fun getAll(serverId: String): List<DropboxFileEntity> {
        onGetAll?.invoke()
        return rows.values.filter { it.serverId == serverId }
    }
    override suspend fun apply(serverId: String, upserts: List<DropboxFileEntity>, goneBookUuids: List<String>) {
        onApply?.invoke()
        if (failApply) throw DropboxException.Storage()
        applyCalls++
        upserts.forEach { row ->
            rows.values.removeAll { it.serverId == serverId && it.fileId == row.fileId && it.bookUuid != row.bookUuid }
            rows[row.bookUuid] = row
        }
        goneBookUuids.forEach { id -> rows[id]?.let { rows[id] = it.copy(state = DropboxFileState.Gone) } }
    }
    override suspend fun clearAllData() = rows.clear()
    override suspend fun clearDataForServer(serverId: String) {
        rows.values.removeAll { it.serverId == serverId }
    }
}

class InMemoryCache : DropboxBookCache {
    private val written = kotlinx.coroutines.flow.MutableStateFlow(0)
    override val changes: kotlinx.coroutines.flow.StateFlow<Int> = written
    val books = linkedMapOf<String, ServerBook>()
    var failGet = false
    var failSave = false
    /** Runs on a read of the whole shelf: a way to act while a caller is inside its lock. */
    var onAll: (suspend () -> Unit)? = null
    var onSave: (suspend () -> Unit)? = null
    /** Fails every removal with a non-Dropbox error, as an unexpected database error would. */
    var failRemove = false
    var onRemove: (suspend () -> Unit)? = null
    override suspend fun all(serverId: String): List<ServerBook> {
        onAll?.invoke()
        return books.values.filter { it.serverId == serverId }
    }
    override suspend fun get(serverId: String, uuid: String): ServerBook? {
        if (failGet) throw DropboxException.Storage()
        return books[uuid]?.takeIf { it.serverId == serverId }
    }
    override suspend fun save(serverId: String, books: List<ServerBook>) {
        if (failSave) throw DropboxException.Storage()
        onSave?.invoke()
        books.forEach { this.books[it.uuid] = it }
        written.value++
    }
    override suspend fun remove(serverId: String, uuids: List<String>) {
        onRemove?.invoke()
        if (failRemove) throw IllegalStateException("remove failed")
        uuids.forEach { books.remove(it) }
        written.value++
    }
    override suspend fun clear(serverId: String) {
        books.values.removeAll { it.serverId == serverId }
        written.value++
    }
}

/** The reader's files, metadata and prepared audio, as the app side would answer. */
class FakeDevice : DropboxDevice {
    val copies = mutableMapOf<String, String>()
    var fetchResult: AppResult<String>? = null
    val fetched = mutableListOf<String>()
    val meta = mutableMapOf<String, DropboxFileMetadata>()
    var metadataReads = 0
    val forgotten = mutableListOf<String>()
    val discarded = mutableListOf<String>()
    val removed = mutableListOf<String>()
    override suspend fun removeCopy(bookUuid: String) {
        removed += bookUuid
        copies.remove(bookUuid)
        covers.remove(bookUuid)
    }
    val covers = mutableMapOf<String, ByteArray>()
    override suspend fun removeCover(bookUuid: String) {
        covers.remove(bookUuid)
    }
    override suspend fun saveCover(bookUuid: String, bytes: ByteArray): String? {
        covers[bookUuid] = bytes
        return "file:///covers/$bookUuid"
    }
    var onMetadata: (suspend () -> Unit)? = null
    override suspend fun discardCopyFile(path: String) {
        discarded += path
    }
    override fun copyPath(bookUuid: String) = copies[bookUuid]
    override suspend fun fetch(serverId: String, bookUuid: String, filePath: String): AppResult<String> {
        fetched += bookUuid
        val result = fetchResult ?: Ok("/files/$bookUuid.epub")
        result.get()?.let { copies[bookUuid] = it }
        return result
    }
    override suspend fun metadata(bookUuid: String, path: String): DropboxFileMetadata? {
        metadataReads++
        onMetadata?.invoke()
        return meta[bookUuid]
    }
    override suspend fun forgetPreparedAudio(bookUuid: String) {
        forgotten += bookUuid
    }
}

/** A library over a fake Dropbox, an in-memory table, cache and state. */
class Harness {
    val dropbox = Dropbox()
    val files = InMemoryFiles()
    val cache = InMemoryCache()
    val preferences = InMemoryPreferences()
    val states = DropboxStateStore(preferences) { "user" }
    var clock = 1_000_000_000L
    private val config = DropboxConfiguration(TEST_KEY)
    val api = DropboxApi(
        config,
        DropboxTokens(DropboxOAuth(config, dropbox.fake.client), "RT-1") { clock },
        dropbox.fake.client,
    ) { }
    val device = FakeDevice()
    val probe = ScriptedProbe()
    /** Off unless a test is about covers: the other tests must not see a cover pass. */
    var unmetered = false
    val library = DropboxLibrary(SERVER, ACCOUNT, api, files, cache, states, device, coverProbe = { path, size -> probe.read(path, size) }, network = { unmetered }) { clock }

    fun clearer(files: DropboxFilesDatabase = this.files) =
        DropboxDataClearer(files, cache, states, device, DropboxSync(CoroutineScope(SupervisorJob()), { library }, states, { 0 }))

    suspend fun state() = states.get(SERVER)
    fun titles() = cache.books.values.map { it.title }.sorted()
    fun present() = files.rows.values.filter { it.state == DropboxFileState.Present }
}

/** Stands in for the Range reads of one book: the tests say what each file id answers. */
class ScriptedProbe {
    val calls = mutableListOf<String>()
    var inFlight = 0
    var maxInFlight = 0
    var answer: suspend (String, Long) -> DropboxProbeResult = { path, _ ->
        DropboxProbeResult.Found("Real title of $path", "Author of $path", null, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3))
    }

    suspend fun read(path: String, size: Long): DropboxProbeResult {
        calls += path
        inFlight++
        maxInFlight = maxOf(maxInFlight, inFlight)
        try {
            return answer(path, size)
        } finally {
            inFlight--
        }
    }
}

package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.base.server.ServerType
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.epub.api.EpubSpineReader
import com.retro99.preferences.api.Preferences
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.ui.reader.DropboxAccess
import com.retro99.reader.ui.reader.DropboxAccessInfo
import com.retro99.reader.ui.navigator.EpubFileChapterText
import com.retro99.reader.ui.navigator.headlessChapterSentenceTexts
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.ServerRegistry
import com.retro99.server.dropbox.DropboxEntry
import com.retro99.server.dropbox.DropboxException
import com.retro99.server.dropbox.DropboxLibraries
import okio.FileSystem
import okio.HashingSource
import okio.Path.Companion.toPath
import okio.blackholeSink
import okio.buffer
import okio.use
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Everything Android adds to send prepared chapters to Dropbox: the real Dropbox calls (through
 * `DropboxLibraries`, so a missing scope is recorded as needs-write), the book facts, and the
 * two switches. Uses the first enabled Dropbox server whose token is usable, pinned for a send by its access check.
 */
@Single
class AndroidDropboxPreparedSend(
    @Provided private val libraries: DropboxLibraries,
    @Provided private val registry: ServerRegistry,
    @Provided preferences: Preferences,
    @Provided deviceFiles: DeviceFilesDatabase,
    @Provided ebookFiles: EbookFileDownloader,
    @Provided spine: EpubSpineReader,
) {
    /** The one Dropbox server both the sink and [wiring] use ([pickSendServer]). */
    private suspend fun activeServer() =
        pickSendServer(registry.getAllServers().filter { it.type == ServerType.Dropbox && it.enabled }) { libraries.writeState(it.id).needsReconnect }

    /** The server the last access check chose; every sink call of the send that follows uses it ([sinkServerId]). */
    @Volatile private var pinned: String? = null

    private suspend fun serverId(): String {
        val enabled = registry.getAllServers().filter { it.type == ServerType.Dropbox && it.enabled }.map { it.id }
        return sinkServerId(pinned, enabled) { activeServer()?.id } ?: throw DropboxException.ReconnectRequired()
    }

    private val sink = DropboxApiSink(
            listAll = { path ->
                libraries.reading(serverId()) { api ->
                    var page = api.listFolder(path, recursive = false)
                    val all = page.entries.toMutableList<DropboxEntry>()
                    while (page.hasMore) {
                        page = api.listFolderContinue(page.cursor)
                        all += page.entries
                    }
                    all
                }
            },
            readRange = { path, first, last -> libraries.reading(serverId()) { api -> api.readRange(path, first, last) } },
            upload = { path, bytes -> libraries.writing(serverId()) { api -> api.upload(path, bytes) } },
            remove = { path -> libraries.writing(serverId()) { api -> api.delete(path) } },
            download = { path, out, maxBytes -> libraries.reading(serverId()) { api -> api.downloadInto(path, out, maxBytes) } },
    )

    private val books = AndroidDropboxSendBooks(
        deviceFiles = deviceFiles,
        cachedPath = { bookId ->
            ebookFiles.getCachedEbookPath(bookId, BookType.EBOOK) ?: ebookFiles.getCachedEbookPath(bookId, BookType.READALOUD)
        },
        spine = spine,
    )

    internal val wiring = DropboxPreparedSendWiring(
        sink = sink,
        books = books,
        settings = PreferencesDropboxSendSettings(preferences),
        source = sink,
        receiveBooks = books,
        access = {
            val server = activeServer()
            pinned = server?.id
            val state = server?.let { libraries.writeState(it.id) }
            val account = server?.let { sendAccountOf(it.id, it.instanceIds) { message -> Logger.withTag("DropboxSend").w { message } } }
            when {
                server == null || state == null -> DropboxAccessInfo()
                // A token that must be signed in again is not connected for any listing or send.
                state.needsReconnect -> DropboxAccessInfo()
                state.needsWritePermission -> DropboxAccessInfo(DropboxAccess.NeedsWrite, server.id, account)
                else -> DropboxAccessInfo(DropboxAccess.CanWrite, server.id, account)
            }
        },
    )
}

/** The book's folder name is the first 32 hex of the epub file's SHA-256 (the plan's book key); chapters are read from the file itself. */
internal class AndroidDropboxSendBooks(
    private val deviceFiles: DeviceFilesDatabase,
    private val cachedPath: (bookId: String) -> String?,
    private val spine: EpubSpineReader,
) : DropboxSendBooks, DropboxReceiveBooks {
    private val hashes = mutableMapOf<Pair<String, Long>, String>()

    override suspend fun facts(id: PreparedChapterId): DropboxSendBookFacts? {
        val (sha, text) = resolve(id.bookId) ?: return null
        return DropboxSendBookFacts(
            bookKey = DropboxPreparedLayout.bookKey(sha),
            voiceName = { null },
            chapterTextHash = { href -> text.chapterSource(href)?.let { runCatching { dropboxChapterTextHash(it) }.getOrNull() } },
        )
    }

    /** Every chapter of the book file and the hash of the text playback speaks; a chapter that cannot be read is left out, so it is never matched. */
    override suspend fun receiveFacts(bookId: String): DropboxReceiveBookFacts? {
        val (sha, text) = resolve(bookId) ?: return null
        val chapters = text.load().mapNotNull { href ->
            text.chapterSource(href)?.let { xhtml -> runCatching { dropboxChapterTextHash(xhtml) }.getOrNull() }?.let { LocalChapterText(href, it) }
        }
        return DropboxReceiveBookFacts(
            bookKey = DropboxPreparedLayout.bookKey(sha),
            chapters = chapters,
            sentenceTexts = { href ->
                SpokenTexts.prepare(com.retro99.base.server.LOCAL_SERVER_ID, bookId)
                text.chapterSource(href)?.let { runCatching { headlessChapterSentenceTexts(it) }.getOrNull() }
                    ?.map { sentence -> SpokenTexts.spoken(bookId, sentence) }
            },
        )
    }

    override suspend fun bookKey(bookId: String): String? = resolve(bookId)?.let { DropboxPreparedLayout.bookKey(it.first) }

    private suspend fun resolve(bookId: String): Pair<String, EpubFileChapterText>? {
        val files = runCatching { deviceFiles.getDeviceFiles(bookId) }.getOrDefault(emptyList())
        val path = preparationBookFilePath(runCatching { cachedPath(bookId) }.getOrNull(), files) ?: return null
        val fileSystem = FileSystem.SYSTEM
        val size = fileSystem.metadataOrNull(path.toPath())?.size ?: return null
        val stored = files.firstOrNull { it.filePath == path && it.fileSize == size }
            ?.takeIf { it.contentHashAlgorithm == STORED_ALGORITHM }?.contentHash?.takeIf { HEX64.matches(it) }
        val sha = stored ?: hashes.getOrPut(path to size) {
            HashingSource.sha256(fileSystem.source(path.toPath())).use { source ->
                source.buffer().readAll(blackholeSink())
                source.hash.hex()
            }
        }
        return sha to EpubFileChapterText(path, spine)
    }

    private companion object {
        /** `CONTENT_HASH_ALGORITHM` of feature/books/data: SHA-256 over the file's bytes. */
        const val STORED_ALGORITHM = "sha-256-v1"
        val HEX64 = Regex("[0-9a-f]{64}")
    }
}

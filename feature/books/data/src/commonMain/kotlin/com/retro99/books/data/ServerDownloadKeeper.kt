package com.retro99.books.data

import co.touchlab.kermit.Logger
import com.github.michaelbull.result.get
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.data.model.LibraryBookJsonCodec
import com.retro99.books.data.source.BookIdOwner
import com.retro99.books.data.model.LibraryBookMetadataJson
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.ServerDownload
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.pairKey
import com.retro99.books.domain.ServerDownloadFiles
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.books.BookEntity
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.KeptServerBook
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.server.api.KeepServerDownloads
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClientProvider
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Removing a Storyteller or Audiobookshelf server: each book downloaded from it becomes a library
 * book (QA-BUG-0187). Per book: hash the files, write the rows in one transaction (they point
 * where the files go), then move the files out of the reader cache. What cannot be kept (an
 * unfinished or unreadable download, a full disk) is left where it was and named to the caller.
 * A crash after the rows leaves the files in the reader cache; [finishPendingMoves] moves them.
 * Nothing is uploaded or deleted.
 */
@Single(binds = [KeepServerDownloads::class])
internal class ServerDownloadKeeper(
    @Provided private val registry: ServerRegistry,
    @Provided private val books: BooksDatabase,
    @Provided private val downloads: ServerDownloadFiles,
    @Provided private val library: LibraryBooksDatabase,
    @Provided private val deviceFiles: DeviceFilesDatabase,
    @Provided private val audioTracks: LibraryAudioTracksDatabase,
    @Provided private val links: BookLinksDatabase,
    @Provided private val fileStore: BookFileTransferFileStore,
    @Provided private val metadata: EpubMetadataExtractor,
    @Provided private val networkClients: ServerNetworkClientProvider,
    @Provided private val preferences: Preferences,
    @Provided private val users: UserRegistry,
    @Provided private val bookIdOwner: BookIdOwner,
    @Provided private val copyFingerprints: CopyFingerprintDatabase,
) : KeepServerDownloads {

    private val logger = Logger.withTag("ServerDownloadKeeper")

    override suspend fun keep(serverId: String): List<String> = keep(serverId) { _, _ -> }

    override suspend fun keep(serverId: String, onProgress: (done: Int, total: Int) -> Unit): List<String> = withContext(Dispatchers.IO) {
        val server = registry.getServer(serverId) ?: return@withContext emptyList()
        val source = sourceOf(server) ?: return@withContext emptyList()
        quietly { finishPendingMoves(except = serverId) }
        val serverBooks = books.getBooksByServer(serverId)
        onProgress(0, serverBooks.size)
        val notKept = ArrayList<String>()
        serverBooks.forEachIndexed { index, book ->
            val whyNot = ArrayList<String>()
            val kept = try {
                keepBook(server, "$source:${book.uuid}", book, whyNot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!kept) notKept += if (whyNot.isEmpty()) book.title else "${book.title} (${whyNot.first()})"
            onProgress(index + 1, serverBooks.size)
        }
        notKept
    }

    override suspend fun deleteNotKept(serverId: String): Boolean = withContext(Dispatchers.IO) {
        val server = registry.getServer(serverId) ?: return@withContext true
        val source = sourceOf(server) ?: return@withContext true
        val others = registry.getAllServers().filter { other -> other.id != serverId }
        var allDeleted = true
        val pendingServerRows = deviceFiles.observeAllDeviceFiles().first()
            .filter { file -> file.origin == DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD && !isWhole(file) }
        books.getBooksByServer(serverId).forEach { book ->
            // The reader cache names a download by the uuid alone: another server listing the book shares it.
            if (others.any { other -> books.getBookByServerAndUuid(other.id, book.uuid) != null }) return@forEach
            // What is still in the reader cache was not kept (a kept file was moved out), or is a
            // second copy of a file the library already holds.
            val left = KEPT_TYPES.mapNotNull { type -> downloads.downloaded(book.uuid, type)?.let { type to it.path } }
            val copyKey = "$source:${book.uuid}"
            // Every source's id for this uuid: a non-canonical uuid gives each source its own, and another source's pending move needs the file too (QA-BUG-0248).
            // A source that kept the book next to a clash used "<source>:<uuid>@<server id>" instead, per registered server.
            // And, since fingerprint ids (stage S3), the id the copy's file names and every library book the copy is linked to.
            val fingerprintId = fingerprintLibraryId(bookIdOwner.namespace(), copyFingerprints.forCopy(server.id, book.uuid))
            val linkedIds = links.getLinks().filter { link -> copyKey in link.members }
                .flatMap { link -> link.members }.filter { member -> member.startsWith("library:") }.map { member -> member.removePrefix("library:") }
            val ids = listOfNotNull(fingerprintId) + linkedIds + listOf(libraryIdFor(book.uuid, copyKey), derivedLibraryId("$copyKey@${server.id}")) +
                ServerType.entries.mapNotNull(::sourceName).filter { other -> other != source }
                    .map { other -> libraryIdFor(book.uuid, "$other:${book.uuid}") } +
                others.mapNotNull { other -> sourceName(other.type)?.let { name -> derivedLibraryId("$name:${book.uuid}@${other.id}") } }
            // A file whose library rows wait for it (a move that failed) stays for finishPendingMoves.
            val waiting = ids.flatMap { id -> deviceFiles.getDeviceFiles(id) }
                .filterNot { file -> isWhole(file) }.mapTo(HashSet()) { file -> file.mediaType }
            // A clash row of a server already removed from the registry has an id built above for no one: match such rows by their bytes (QA-BUG-0342).
            // The file is hashed once per type, however many rows wait.
            val orphanWaiting = pendingServerRows.filter { file -> file.mediaType !in waiting }.groupBy { file -> file.mediaType }.filter { (mediaType, rows) ->
                val type = BookType.entries.firstOrNull { it.value == mediaType }
                val cached = type?.let { downloads.downloaded(book.uuid, it) }
                val hashes = if (type != null && cached != null) quietly { hashesOf(type, cached) } else null
                hashes != null && rows.any { row -> row.contentHash in hashes }
            }.keys.toHashSet()
            waiting += orphanWaiting
            // Every type, so unfinished leftovers (.part, .unpacking) of the book go too.
            KEPT_TYPES.filter { type -> type.value !in waiting }.forEach { type ->
                if (quietly { downloads.delete(book.uuid, type) } != true) {
                    allDeleted = false
                    val path = left.firstOrNull { (kept, _) -> kept == type }?.second ?: "its ${type.value} download"
                    logger.w { "Remove anyway: could not delete $path of ${book.uuid}" }
                }
            }
            // Prepared audio belongs to the book's text: it stays while a library book of it does.
            if (left.isNotEmpty() && orphanWaiting.isEmpty() && ids.none { id -> library.getLibraryBookById(id) != null }) {
                if (quietly { downloads.deletePreparedAudio(book.uuid) } == null) {
                    allDeleted = false
                    logger.w { "Remove anyway: could not delete the prepared audio of ${book.uuid}" }
                }
            }
        }
        allDeleted
    }

    override suspend fun finishPendingMoves() = finishPendingMoves(except = null)

    /** [except]: a server being removed now, which does not count as listing a download. */
    private suspend fun finishPendingMoves(except: String?) = withContext(Dispatchers.IO) {
        val missing = deviceFiles.observeAllDeviceFiles().first()
            .filter { file -> file.origin == DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD && !isWhole(file) }
        if (missing.isEmpty()) return@withContext
        val live = links.getLinks().filter { link -> link.deletedAt == null }
        missing.forEach { file ->
            val libraryKey = "library:${file.libraryBookId}"
            // The book's own id is the server uuid, or its link names the server copy.
            val uuids = listOf(file.libraryBookId) + live.filter { link -> libraryKey in link.members }
                .flatMap { link -> link.members }.filterNot { member -> member.startsWith("library:") }
                .map { member -> member.substringAfter(':') }
            val type = BookType.entries.firstOrNull { type -> type.value == file.mediaType } ?: return@forEach
            val source = uuids.distinct().firstNotNullOfOrNull { uuid ->
                downloads.downloaded(uuid, type)?.takeIf { download -> quietly { hashesOf(type, download) }?.contains(file.contentHash) == true }
            } ?: return@forEach
            // A cache file another registered server lists stays there: copy, as keepBook does (QA-BUG-0246).
            val listedElsewhere = registry.getAllServers().any { other ->
                other.id != except && uuids.any { uuid -> books.getBookByServerAndUuid(other.id, uuid) != null }
            }
            quietly { moveInto(source, file, copy = listedElsewhere) }
        }
    }

    /**
     * Moves a download onto its row's path; an empty or partial file or folder there is replaced. [copy]: the reader
     * cache names a download by uuid, so another registered server's copy is the same file and stays (QA-BUG-0246).
     */
    private suspend fun moveInto(download: ServerDownload, file: DeviceFileEntity, copy: Boolean = false) {
        // Both stores replace what is there (an empty or partial file) only once the new one is in place.
        if (copy) fileStore.copyToImportedStore(download.path, file.filePath) else fileStore.moveToImportedStore(download.path, file.filePath)
    }

    /** The row's file is there in full: the size it was kept with, or every track of an audiobook. */
    private suspend fun isWhole(file: DeviceFileEntity): Boolean {
        if (!fileStore.exists(file.filePath)) return false
        if (file.mediaType != BookType.AUDIOBOOK.value) return fileStore.size(file.filePath) == file.fileSize
        val tracks = audioTracks.getTracks(file.libraryBookId)
        return tracks.isNotEmpty() && tracks.all { track ->
            val path = "${file.filePath}/${track.fileName}"
            fileStore.exists(path) && fileStore.size(path) == track.sizeBytes
        }
    }

    // Dropbox's own Disconnect says it removes its books; OPDS downloads are library books already.
    private fun sourceOf(server: ServerConfig): String? = sourceName(server.type)

    private fun sourceName(type: ServerType): String? = when (type) {
        ServerType.Storyteller -> "storyteller"
        ServerType.Audiobookshelf -> "audiobookshelf"
        else -> null
    }

    /** True when every download of the book is in the library; false when one of them could not be kept. */
    private suspend fun keepBook(server: ServerConfig, copyKey: String, book: BookEntity, whyNot: MutableList<String>): Boolean {
        val found = KEPT_TYPES.mapNotNull { type ->
            downloads.downloaded(book.uuid, type, book.recordFor(type))?.let { type to it }
        }
        var complete = true
        val hashed = found.mapNotNull { (type, download) ->
            try {
                check(type != BookType.AUDIOBOOK || fileStore.keepsAudiobooks) { "No audiobook folders here" }
                hash(type, download, book)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                complete = false
                null
            }
        }
        // The id the copy's naming file gives it, the one an import of that file gets (stage S3, see [keptIdFor]): the ebook, else the
        // narrated EPUB, else the audiobook. A copy whose naming file could not be hashed is not kept by another file.
        val fingerprints = hashed.map { file ->
            CopyFingerprintEntity(
                server.id, book.uuid, file.type.value,
                if (file.type == BookType.AUDIOBOOK) AUDIOBOOK_CONTENT_HASH_ALGORITHM else CONTENT_HASH_ALGORITHM,
                file.hash, file.size, Clock.System.now().toString(),
            )
        }
        if (fingerprints.isEmpty()) {
            // Never downloaded, nothing keepable, or a retry whose files an earlier try already moved: that try may have
            // stopped before the place was carried, so carry it from the fingerprints on record (never over a place the book has).
            val recorded = copyFingerprints.forCopy(server.id, book.uuid)
            val keptId = keptIdFor(server, copyKey, recorded)
            if (keptId != null && library.getLibraryBookById(keptId) != null) carryReadAloudPlace(server.id, book.uuid, keptId, overwrite = false)
            return complete
        }
        // `found` is in naming order, so its first file is the one that names the copy.
        if (namingFingerprint(fingerprints)?.fileRole != found.first().first.value) return false
        fingerprints.forEach { fingerprint -> copyFingerprints.upsert(fingerprint) }
        val id = keptIdFor(server, copyKey, fingerprints) ?: return false
        val rows = deviceFiles.getDeviceFiles(id).associateBy { file -> file.mediaType }

        val now = Clock.System.now().toString()
        val added = hashed.filter { file -> file.type.value !in rows }.map { file -> file.rows(id, now) }
        val first = added.firstOrNull { it.file.mediaType != BookType.AUDIOBOOK.value } ?: added.firstOrNull()
        val isNew = library.getLibraryBookById(id) == null
        val entity = LibraryBookEntity(
            libraryBookId = id,
            title = book.title,
            author = book.authors.joinToString(", ") { person -> person.name }.ifBlank { null },
            description = book.description,
            coverPath = if (isNew) cover(server, id, book, found) else null,
            publicationDate = book.publicationDate,
            sourceContentHash = first?.file?.contentHash,
            sourceContentHashAlgorithm = first?.file?.contentHashAlgorithm,
            addedAt = now,
            metadataJson = LibraryBookMetadataJson.encode(isbn = book.isbn),
        )
        val ebookKind = added.firstOrNull { it.file.mediaType == BookType.EBOOK.value }?.file?.kind
        library.keepServerBook(
            KeptServerBook(
                serverBookUuid = book.uuid,
                serverCopyKey = copyKey,
                book = entity,
                files = added.map { it.file },
                tracks = added.flatMap { it.tracks },
                outboxEntry = SyncOutboxEntry.new(
                    entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                    entityId = id,
                    operation = SyncOutboxEntry.OPERATION_UPSERT,
                    payload = LibraryBookJsonCodec.encode(entity, format = ebookKind),
                ),
            ),
        )
        // After the rows: a crash here leaves rows whose files are still in the reader cache (finishPendingMoves).
        val listedElsewhere = registry.getAllServers().any { other ->
            other.id != server.id && books.getBookByServerAndUuid(other.id, book.uuid) != null
        }
        deviceFiles.getDeviceFiles(id).forEach { file ->
            val download = hashed.firstOrNull { it.type.value == file.mediaType }?.download ?: return@forEach
            if (isWhole(file)) return@forEach
            try {
                moveInto(download, file, copy = listedElsewhere)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnsupportedOperationException) {
                // The web moves files only: it cannot leave another server's copy where it is.
                complete = false
                whyNot += NO_COPY_REASON
            } catch (_: Exception) {
                complete = false
            }
        }
        carryReadAloudPlace(server.id, book.uuid, id)
        return complete
    }

    /**
     * The library id the kept copy gets: the one its naming file gives it ([fingerprintLibraryId]), so keep, import and the
     * link agree. The copy keeps its own book under `<copy key>@<server id>` instead, moving nothing into the other book, when
     * the person decided the pair is not one book ("Never", or a plain Unlink), or when the book of that id already holds a
     * file of the same kind with other bytes (two copies of one ebook with different audiobooks): neither file is dropped.
     */
    private suspend fun keptIdFor(server: ServerConfig, copyKey: String, fingerprints: List<CopyFingerprintEntity>): String? {
        val id = fingerprintLibraryId(bookIdOwner.namespace(), fingerprints) ?: return null
        val copy = CopyKey.parse(copyKey)
        val decided = copy != null && links.getDecision(pairKey(copy, CopyKey(CopySource.Library, id)))
            ?.let { decision -> LinkDecisionType.fromValue(decision.decision)?.blocksAutoLink } == true
        val clash = deviceFiles.getDeviceFiles(id).any { row ->
            fingerprints.any { fingerprint -> fingerprint.fileRole == row.mediaType && fingerprint.hash != row.contentHash }
        }
        return if (decided || clash) derivedLibraryId("$copyKey@${server.id}") else id
    }

    /** A download read and hashed, before it has a library id. */
    private inner class Hashed(
        val type: BookType,
        val download: ServerDownload,
        val hash: String,
        val size: Long,
        val kind: BookKind?,
        val tracks: List<LibraryAudioTrackEntity>,
    ) {
        fun rows(id: String, now: String) = Described(
            file = DeviceFileEntity(
                libraryBookId = id,
                mediaType = type.value,
                filePath = if (type == BookType.AUDIOBOOK) fileStore.libraryFolderPath(id, type.value) else fileStore.libraryFilePath(id, type.value, kind!!.value),
                fileSize = size,
                contentHash = hash,
                contentHashAlgorithm = if (type == BookType.AUDIOBOOK) AUDIOBOOK_CONTENT_HASH_ALGORITHM else CONTENT_HASH_ALGORITHM,
                origin = DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD,
                addedAt = now,
                kind = kind?.value,
            ),
            tracks = tracks.map { track -> track.copy(libraryBookId = id) },
        )
    }

    private class Described(val file: DeviceFileEntity, val tracks: List<LibraryAudioTrackEntity>)

    private suspend fun hash(type: BookType, download: ServerDownload, book: BookEntity): Hashed {
        if (type != BookType.AUDIOBOOK) {
            // The reader cache names a file by its kind (`.pdf`, `.cbz`), else `.epub`.
            val kind = BookKind.entries.firstOrNull { kind -> download.path.endsWith(".${kind.value}") } ?: BookKind.EPUB
            return Hashed(type, download, fileStore.contentHash(download.path), fileStore.size(download.path), kind, emptyList())
        }
        // Only a whole download: every track its record names, else every track the server lists.
        val expected = download.expectedTracks ?: book.audioTrackDurationsMs?.size
        check(download.trackNames.isNotEmpty() && (expected == null || download.trackNames.size >= expected)) {
            "An unfinished audiobook download: ${download.trackNames.size} of $expected tracks"
        }
        val tracks = download.trackNames.mapIndexed { index, name ->
            val path = "${download.path}/$name"
            LibraryAudioTrackEntity(
                libraryBookId = "",
                trackIndex = index,
                fileName = name,
                sizeBytes = fileStore.size(path),
                contentHash = fileStore.contentHash(path),
                durationMs = book.audioTrackDurationsMs?.getOrNull(index),
            )
        }
        return Hashed(type, download, trackRowsHash(tracks), tracks.sumOf { it.sizeBytes }, null, tracks)
    }

    /** What a download's bytes may have been recorded as: an audiobook's rows written before stage S3 hashed the saved names (`01`), not the import's (`0001.mp3`). */
    private suspend fun hashesOf(type: BookType, download: ServerDownload): Set<String> =
        if (type == BookType.AUDIOBOOK) {
            val tracks = download.trackNames.mapIndexed { index, name ->
                val path = "${download.path}/$name"
                LibraryAudioTrackEntity("", index, name, fileStore.size(path), fileStore.contentHash(path), null)
            }
            setOf(trackRowsHash(tracks), legacyTrackRowsHash(tracks))
        } else {
            setOf(fileStore.contentHash(download.path))
        }

    private fun BookEntity.recordFor(type: BookType): String? = when (type) {
        BookType.EBOOK -> ebook?.filepath
        BookType.AUDIOBOOK -> audiobook?.filepath
        BookType.READALOUD -> readaloud?.filepath
    }

    /** The book file's own cover, else the server's while it is still signed in. A book without one shows its initials. */
    private suspend fun cover(server: ServerConfig, id: String, book: BookEntity, found: List<Pair<BookType, ServerDownload>>): String? = quietly {
        val ebook = found.firstOrNull { (type, _) -> type != BookType.AUDIOBOOK }?.second
        val bytes = ebook?.let { download -> metadata.extractMetadata(download.path).get()?.coverBytes }
        if (bytes != null) return@quietly fileStore.writeCover(id, bytes)
        val address = book.coverUrl ?: return@quietly null
        if (!fileStore.keepsAudiobooks) return@quietly null // the web keeps covers only inside a book file
        val client = networkClients.createForServerId(server.id) ?: return@quietly null
        val path = fileStore.coverPath(id)
        client.downloadFileToPath(address.removePrefix(client.baseUrl.trimEnd('/')), path).get()?.let { path }
    }

    /** Read aloud's place in the book (RA-12), which removing the server deletes. */
    private fun carryReadAloudPlace(serverId: String, serverUuid: String, id: String, overwrite: Boolean = true) {
        val user = users.getActiveProfileId() ?: return
        val place = preferences.getStringOrNull(
            PreferencesKey.UserScoped(user, PreferencesKey.ReadAloudSentencePlace(serverId, serverUuid).name),
        ) ?: return
        val target = PreferencesKey.UserScoped(user, PreferencesKey.ReadAloudSentencePlace(LOCAL_SERVER_ID, id).name)
        if (overwrite || preferences.getStringOrNull(target) == null) preferences.putString(target, place)
    }

    private suspend fun <T> quietly(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        val KEPT_TYPES = listOf(BookType.EBOOK, BookType.READALOUD, BookType.AUDIOBOOK)
        const val NO_COPY_REASON = "another server also has this download and this browser cannot keep a second copy"
    }
}

/** The server uuid when it is a UUID, so the book keeps every uuid-keyed row; else one derived from the copy key, the same on every try. */
internal fun libraryIdFor(serverUuid: String, copyKey: String): String =
    serverUuid.takeIf { isCanonicalUuid(it) } ?: derivedLibraryId(copyKey)

@OptIn(ExperimentalUuidApi::class)
private fun isCanonicalUuid(value: String): Boolean = Uuid.parseOrNull(value)?.toString() == value

/** A name-based UUID (version 5 layout over SHA-256): the same [name] always gives the same id. */
@OptIn(ExperimentalUuidApi::class)
internal fun derivedLibraryId(name: String): String {
    val bytes = sha256(name.encodeToByteArray()).copyOf(16)
    bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x50).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
    return Uuid.fromByteArray(bytes).toString()
}

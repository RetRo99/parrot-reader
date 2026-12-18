package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.ui.reader.PREPARED_DOWNLOAD_HEADROOM
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path

/** More than a prepared chapter archive can be (checked against the sidecar's size before anything is fetched). */
internal const val MAX_ARCHIVE_BYTES = 1L shl 30

/** What fetching one file from Dropbox came to. */
internal sealed interface DropboxFetchResult {
    data class Ok(val bytes: Long) : DropboxFetchResult
    /** Verified gone (Dropbox's path/not_found). */
    data object Gone : DropboxFetchResult
    /** Offline, rate limited, or any error that says nothing about the file. */
    data object Unavailable : DropboxFetchResult
    data object NotConnected : DropboxFetchResult
    /** The response went past the size the sidecar states: stopped, nothing kept. */
    data object TooLarge : DropboxFetchResult
}

/** The Dropbox reads the receiver needs: the listing of discovery, and one whole file into a local path. */
internal interface DropboxPreparedSource : DropboxPreparedListing {
    /** Writes at most [maxBytes] and stops with [DropboxFetchResult.TooLarge] when the file is longer. */
    suspend fun fetch(path: String, destination: Path, maxBytes: Long): DropboxFetchResult
}

/** What the receiver must know about a book on this device: its folder name, its chapters' text hashes, and the text playback speaks. */
internal class DropboxReceiveBookFacts(
    val bookKey: String,
    val chapters: List<LocalChapterText>,
    /** The sentence texts of the chapter as this copy plays it (what [dropboxChapterTextHash] hashes); null when unreadable. */
    val sentenceTexts: suspend (chapterHref: String) -> List<String>?,
)

internal interface DropboxReceiveBooks {
    /** Null when the book has no epub file or SHA-256 on this device. */
    suspend fun receiveFacts(bookId: String): DropboxReceiveBookFacts?

    /** The book's folder key alone (no chapter parsing); null when the book has no file here. */
    suspend fun bookKey(bookId: String): String? = receiveFacts(bookId)?.bookKey
}

/** What discovery offers for one book; [fromCache] when Dropbox could not be asked and the last answer is shown. */
internal class DropboxBookOffer(val offer: DropboxPreparedOffer, val fromCache: Boolean = false)

/**
 * The receiving half of prepared audio through Dropbox: finds what the user's Dropbox holds for a book
 * this device has, fetches it on request, verifies it and installs it into the prepared store.
 *
 * Reuses [PreparedChapterDownloadState] for the chapter rows and the install of [PreparedChapterDownloadQueue]
 * (unpack, [TtsPreparedStore.installVerified], the write coordinator), but not its transfer engine: Dropbox has
 * none, a download is one call into a temp file in [inbox].
 *
 * Nothing is installed before, in this order: the size is above 0 and the sidecar's; the SHA-256 of the bytes is the
 * sidecar's; Dropbox's content hash of the bytes is the listing's; the archive unpacks in
 * [PreparedArchiveIdentity.BOOK_KEY_AND_HREF] mode; its manifest's settings are the sidecar's and its sentence keys are
 * the keys this device computes for this copy's text (so read-along highlights the right words). Any failure discards
 * the file and the chapter shows [PreparedChapterDownloadState.FailedArchiveRejected] until the next try.
 *
 * Kept in [stateDir] so a restart continues: the chapters still to fetch (`pending.json`), the chapters the user
 * deleted on this device and so are not fetched again unless asked (`held.json`), and the last offer per book
 * (`offer-<book>.json`) for when Dropbox cannot be reached.
 */
internal class PreparedChapterDropboxDownloadQueue(
    private val store: TtsPreparedStore,
    private val archive: TtsPreparedChapterArchive,
    private val source: DropboxPreparedSource,
    private val books: DropboxReceiveBooks,
    private val inbox: Path,
    private val stateDir: Path,
    private val freeBytes: () -> Long,
    /** The key playback gives a sentence text for these settings (TtsAudioGenerator.preparedKeyFor). */
    private val keyOf: (text: String, settings: PreparedVoiceSettings) -> String,
    private val writes: TtsPreparedChapterWriteCoordinator = TtsPreparedChapterWriteCoordinator(),
    private val currentlyPlaying: () -> PreparedChapterId? = { null },
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val onChanged: () -> Unit = {},
    /** Fixed-message log line per chapter outcome; carries no name or path. */
    private val onResult: (PreparedChapterDownloadState) -> Unit = {},
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val discovery = DropboxPreparedDiscovery(source, archive)
    private val running = Mutex()
    private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
    // Held by every read-modify-write of held.json and pending.json (reentrant, never held across a suspension).
    private val filesLock = kotlinx.atomicfu.locks.SynchronizedObject()
    private fun <T> files(block: () -> T): T = kotlinx.atomicfu.locks.synchronized(filesLock, block)
    private class KeyedOffer(val bookKey: String, val offer: DropboxBookOffer)
    private val offers = mutableMapOf<String, KeyedOffer>()
    /** The folder key of the book file as this device has it now, learned by [refresh] or at the start of a download pass. */
    private val bookKeys = mutableMapOf<String, String>()
    /** The book's facts, read once per pass (parsing and hashing every chapter is a full pass over the book). */
    private val passFacts = mutableMapOf<String, DropboxReceiveBookFacts?>()
    private val active = mutableMapOf<PreparedChapterId, PreparedChapterDownloadState>()
    private val failed = mutableMapOf<PreparedChapterId, PreparedChapterDownloadState>()

    private fun setActive(id: PreparedChapterId, state: PreparedChapterDownloadState?) = kotlinx.atomicfu.locks.synchronized(lock) {
        if (state == null) active.remove(id) else active[id] = state
        Unit
    }

    private fun setFailed(id: PreparedChapterId, state: PreparedChapterDownloadState?) = kotlinx.atomicfu.locks.synchronized(lock) {
        if (state == null) failed.remove(id) else failed[id] = state
        Unit
    }

    // ---- what Dropbox offers --------------------------------------------------------------------------

    /** Asks Dropbox (one listing, then the sidecars) and remembers the answer; offline it keeps the last one. */
    suspend fun refresh(bookId: String): DropboxBookOffer {
        endPass()
        val facts = books.receiveFacts(bookId)
        kotlinx.atomicfu.locks.synchronized(lock) { if (facts == null) bookKeys.remove(bookId) else bookKeys[bookId] = facts.bookKey }
        if (facts == null) return DropboxBookOffer(DropboxPreparedOffer.None).also { kotlinx.atomicfu.locks.synchronized(lock) { offers.remove(bookId) } }
        val fresh = discovery.discover(facts.bookKey, facts.chapters)
        val result = when (fresh) {
            is DropboxPreparedOffer.Found -> DropboxBookOffer(fresh).also { writeOffer(bookId, facts.bookKey, fresh) }
            DropboxPreparedOffer.None -> DropboxBookOffer(fresh).also { offerFile(bookId).deleteQuietly() }
            DropboxPreparedOffer.Unavailable -> cachedOffer(bookId) ?: DropboxBookOffer(fresh)
        }
        kotlinx.atomicfu.locks.synchronized(lock) { offers[bookId] = KeyedOffer(facts.bookKey, result) }
        onChanged()
        return result
    }

    /** The book's facts: read once and kept until the pass ends. */
    private suspend fun factsFor(bookId: String): DropboxReceiveBookFacts? {
        kotlinx.atomicfu.locks.synchronized(lock) { if (bookId in passFacts) return passFacts[bookId] }
        val facts = books.receiveFacts(bookId)
        kotlinx.atomicfu.locks.synchronized(lock) {
            passFacts[bookId] = facts
            if (facts == null) bookKeys.remove(bookId) else bookKeys[bookId] = facts.bookKey
        }
        return facts
    }

    private fun endPass() = kotlinx.atomicfu.locks.synchronized(lock) { passFacts.clear() }

    /** A pass over a book: its key is learned first, so the offer kept from before is checked against the book as it is now. */
    private suspend fun <T> pass(bookId: String, block: suspend () -> T): T {
        factsFor(bookId)
        return try { block() } finally { endPass() }
    }

    /**
     * The last answer, from memory or the file kept for offline use; null when none was ever stored, when it was
     * made for another edition of the book file, or when the book's key is not known yet (call [refresh] first).
     */
    fun cachedOffer(bookId: String): DropboxBookOffer? {
        val key = kotlinx.atomicfu.locks.synchronized(lock) { bookKeys[bookId] } ?: return null
        kotlinx.atomicfu.locks.synchronized(lock) { offers[bookId] }?.takeIf { it.bookKey == key && it.offer.offer is DropboxPreparedOffer.Found }?.let { return it.offer }
        return readOffer(bookId, key)?.let { DropboxBookOffer(it, fromCache = true) }
            ?.also { kotlinx.atomicfu.locks.synchronized(lock) { offers[bookId] = KeyedOffer(key, it) } }
    }

    /** [cachedOffer] for a book whose key is not known yet: reads the book file's key (no chapter parsing) and the kept answer; never asks Dropbox. */
    suspend fun cachedOfferForBook(bookId: String): DropboxBookOffer? {
        val key = books.bookKey(bookId) ?: return null
        kotlinx.atomicfu.locks.synchronized(lock) { bookKeys[bookId] = key }
        return cachedOffer(bookId)
    }

    /** Where one chapter stands, for its row. */
    fun stateOf(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterDownloadState {
        val local = store.state(id, settings)
        if (local is PreparedChapterState.Ready || local is PreparedChapterState.OtherSettings && local.complete) {
            return PreparedChapterDownloadState.Installed
        }
        kotlinx.atomicfu.locks.synchronized(lock) { active[id] ?: failed[id] }?.let { return it }
        return if (chapterAudio(id, settings) != null) PreparedChapterDownloadState.AvailableInCloud else PreparedChapterDownloadState.NotInCloud
    }

    // ---- hold marks -----------------------------------------------------------------------------------

    /** The user deleted this chapter's audio on this device: it is not fetched again unless the user asks for it. */
    fun hold(id: PreparedChapterId) = hold(listOf(id))

    private fun hold(ids: Collection<PreparedChapterId>): Unit = files {
        if (ids.isEmpty()) return@files
        write(heldFile, json.encodeToString((readHeld() + ids).toList()))
        dropPending { it in ids }
    }

    /**
     * Every chapter of this book that is on the device or waiting to be fetched is held, and its waiting fetches
     * are dropped. Call before the audio is deleted: the chapters on the device are read from the store.
     */
    fun holdBook(bookId: String): Unit = files {
        val waiting = readPending().filter { it.bookId == bookId }.flatMap { book -> book.hrefs.map { PreparedChapterId(book.bookId, book.serverId, it) } }
        hold(store.completeChapters().map { it.id }.filter { it.bookId == bookId } + waiting)
    }

    /** The same for every book (all prepared audio deleted): nothing waits any more. */
    fun holdAll(): Unit = files {
        val waiting = readPending().flatMap { book -> book.hrefs.map { PreparedChapterId(book.bookId, book.serverId, it) } }
        hold(store.completeChapters().map { it.id } + waiting)
        pendingFile.deleteQuietly()
    }

    fun isHeld(id: PreparedChapterId) = id in readHeld()

    private fun dropPending(drop: (PreparedChapterId) -> Boolean): Unit = files {
        val all = readPending()
        val kept = all.mapNotNull { book ->
            book.copy(hrefs = book.hrefs.filterNot { drop(PreparedChapterId(book.bookId, book.serverId, it)) }).takeIf { it.hrefs.isNotEmpty() }
        }
        if (kept == all) return@files
        if (kept.isEmpty()) pendingFile.deleteQuietly() else write(pendingFile, json.encodeToString(kept))
    }

    // ---- downloading ----------------------------------------------------------------------------------

    /** One chapter, asked for by the user: fetches, and clears its hold only once it is installed. */
    suspend fun download(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterDownloadState =
        pass(id.bookId) {
            fetchOne(id, settings).also(onResult).also { state ->
                if (state == PreparedChapterDownloadState.Installed) files { write(heldFile, json.encodeToString((readHeld() - id).toList())) }
            }
        }

    /**
     * Every chapter of the voice [settings] that Dropbox holds for the book, [currentHref] first, then book order;
     * chapters held or already on the device are left out. Stops at a full device or a lost connection and keeps the
     * rest for [resume].
     */
    suspend fun downloadBook(bookId: String, serverId: String?, settings: PreparedVoiceSettings, currentHref: String? = null, includeHeld: Boolean = false) = pass(bookId) {
        downloadBookPass(bookId, serverId, settings, currentHref, includeHeld)
    }

    private suspend fun downloadBookPass(bookId: String, serverId: String?, settings: PreparedVoiceSettings, currentHref: String?, includeHeld: Boolean) {
        val offer = (cachedOffer(bookId)?.offer as? DropboxPreparedOffer.Found) ?: return
        val voice = offer.voices.firstOrNull { it.settings == settings } ?: return
        val hrefs = voice.chapters.map { it.chapterHref }.let { all -> listOfNotNull(currentHref?.takeIf { it in all }) + all.filter { it != currentHref } }
            .filter { href -> PreparedChapterId(bookId, serverId, href).let { (includeHeld || !isHeld(it)) && store.state(it, settings) !is PreparedChapterState.Ready } }
        // The user asked for the whole book: a held chapter is fetched anyway, and its hold goes once it is installed.
        if (hrefs.isEmpty()) return
        val book = PendingBook(bookId, serverId, settings, hrefs, includeHeld)
        savePending(book)
        runPending(book)
    }

    /** At app start: continues what a restart interrupted. */
    suspend fun resume() {
        for (book in readPending()) pass(book.bookId) { runPending(book) }
    }

    /** The startup sweep of the inbox: a half-fetched file is never trusted, it is fetched again. */
    fun discardPartialFiles() {
        inbox.listFiles()?.forEach { it.deleteRecursively() }
    }

    private suspend fun runPending(book: PendingBook) {
        val remaining = book.hrefs.toMutableList()
        for (href in book.hrefs) {
            val id = PreparedChapterId(book.bookId, book.serverId, href)
            if (!book.includeHeld && isHeld(id)) { remaining -= href; continue }
            val state = fetchOne(id, book.settings).also(onResult)
            if (book.includeHeld && state == PreparedChapterDownloadState.Installed) files { write(heldFile, json.encodeToString((readHeld() - id).toList())) }
            when (state) {
                // The same answer would come for every other chapter: keep them for a later resume.
                PreparedChapterDownloadState.FailedDeviceFull, PreparedChapterDownloadState.FailedNoNetwork -> {
                    savePending(book.copy(hrefs = remaining.toList()))
                    return
                }
                // No offer known yet (a restart with Dropbox out of reach): only a successful listing may say it is gone.
                PreparedChapterDownloadState.NotInCloud -> {
                    if (cachedOffer(book.bookId) != null) remaining -= href
                    else { savePending(book.copy(hrefs = remaining.toList())); return }
                }
                else -> remaining -= href
            }
            savePending(book.copy(hrefs = remaining.toList()))
        }
    }

    private suspend fun fetchOne(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterDownloadState = running.withLock {
        if (store.state(id, settings) is PreparedChapterState.Ready) return@withLock PreparedChapterDownloadState.Installed
        val chapter = chapterAudio(id, settings) ?: return@withLock PreparedChapterDownloadState.NotInCloud
        // An absurd size is refused before any arithmetic or fetch (and the product below cannot overflow).
        if (chapter.sidecar.size !in 1..MAX_ARCHIVE_BYTES) {
            return@withLock PreparedChapterDownloadState.FailedArchiveRejected.also { setFailed(id, it); onChanged() }
        }
        if (differentKeys(id, settings, chapter)) {
            return@withLock PreparedChapterDownloadState.FailedDifferentVersion.also { setFailed(id, it); onChanged() }
        }
        if (freeBytes() < chapter.sidecar.size * PREPARED_DOWNLOAD_HEADROOM) {
            return@withLock PreparedChapterDownloadState.FailedDeviceFull.also { setFailed(id, it); onChanged() }
        }
        setFailed(id, null)
        setActive(id, PreparedChapterDownloadState.Downloading)
        onChanged()
        inbox.mkdirs()
        val part = inbox / "dropbox-${archive.chapterHash(id.chapterHref)}-${archive.settingsHash(settings)}.part"
        @OptIn(ExperimentalUuidApi::class)
        val staging = inbox / "dropbox-install-${Uuid.random()}"
        val result = try {
            part.deleteQuietly()
            fetchAndInstall(id, settings, chapter, part, staging)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PreparedChapterDownloadState.FailedArchiveRejected
        } finally {
            setActive(id, null)
            part.deleteQuietly()
            staging.deleteRecursively()
        }
        setFailed(id, result.takeIf { it != PreparedChapterDownloadState.Installed && it != PreparedChapterDownloadState.AvailableInCloud })
        onChanged()
        result
    }

    private suspend fun fetchAndInstall(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        chapter: DropboxChapterAudio,
        part: Path,
        staging: Path,
    ): PreparedChapterDownloadState {
        val sinceBook = writes.bookGeneration(id.bookId)
        when (source.fetch(chapter.archivePath, part, chapter.sidecar.size)) {
            is DropboxFetchResult.Ok -> Unit
            DropboxFetchResult.TooLarge -> return PreparedChapterDownloadState.FailedArchiveRejected
            DropboxFetchResult.Gone -> return PreparedChapterDownloadState.FailedGoneFromCloud
            DropboxFetchResult.Unavailable, DropboxFetchResult.NotConnected -> return PreparedChapterDownloadState.FailedNoNetwork
        }
        setActive(id, PreparedChapterDownloadState.Installing)
        onChanged()
        return install(id, settings, chapter, part, staging, sinceBook)
    }

    private suspend fun install(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        chapter: DropboxChapterAudio,
        part: Path,
        staging: Path,
        sinceBook: Long,
    ): PreparedChapterDownloadState {
        val rejected = PreparedChapterDownloadState.FailedArchiveRejected
        val sidecar = chapter.sidecar
        val size = systemFileSystem.metadataOrNull(part)?.takeIf { it.isRegularFile }?.size ?: 0L
        if (size <= 0L || size != sidecar.size) return rejected
        val (sha, contentHash) = hashesOfFile(part)
        if (sha != sidecar.sha256) return rejected
        val listed = chapter.archiveContentHash
        if (listed == null || contentHash != listed) return rejected
        val unpacked = archive.unpack(part, id, staging, PreparedArchiveIdentity.BOOK_KEY_AND_HREF) as? PreparedArchiveResult.Installed
            ?: return rejected
        val manifest = unpacked.manifest
        if (PreparedVoiceSettings(manifest.voiceId, manifest.modelVersion, manifest.rate, manifest.pitch, manifest.language) != sidecar.settings ||
            sidecar.settings != settings
        ) {
            return rejected
        }
        // The keys playback will look up for this copy's text, not the sender's claim.
        val texts = factsFor(id.bookId)?.sentenceTexts?.invoke(id.chapterHref) ?: return rejected
        val keys = texts.map { keyOf(it, settings) }
        if (keys.isEmpty() || manifest.sentences.map { it.key } != keys) return rejected
        // The Dropbox manifest has no book id, server id or times: this device's own go in.
        val own = manifest.copy(bookId = id.bookId, serverId = id.serverId, createdTimeMs = now(), lastUsedTimeMs = now())
        write(staging / "manifest.json", json.encodeToString(own))
        val written = writes.replace(id, sinceBook) {
            store.installVerified(id = id, settings = settings, keys = keys, manifest = own, stagedFolder = staging, fromDropbox = true, currentlyPlaying = currentlyPlaying())
            store.enforceLimit(id, currentlyPlaying = currentlyPlaying())
        }
        // The book's audio was deleted while this fetched: nothing was installed.
        return if (written) PreparedChapterDownloadState.Installed else PreparedChapterDownloadState.AvailableInCloud
    }

    /** The sender's key list is not the one this device would look the audio up by (another Parrot version or chunker). */
    private suspend fun differentKeys(id: PreparedChapterId, settings: PreparedVoiceSettings, chapter: DropboxChapterAudio): Boolean {
        val theirs = chapter.sidecar.sentenceKeysHash ?: return false
        val texts = factsFor(id.bookId)?.sentenceTexts?.invoke(id.chapterHref) ?: return false
        return sentenceKeysHash(texts.map { keyOf(it, settings) }) != theirs
    }

    private fun chapterAudio(id: PreparedChapterId, settings: PreparedVoiceSettings): DropboxChapterAudio? =
        (cachedOffer(id.bookId)?.offer as? DropboxPreparedOffer.Found)
            ?.voices?.firstOrNull { it.settings == settings }?.chapters?.firstOrNull { it.chapterHref == id.chapterHref }

    // ---- files kept across restarts -------------------------------------------------------------------

    private val heldFile get() = stateDir / "held.json"
    private val pendingFile get() = stateDir / "pending.json"
    private fun offerFile(bookId: String) = stateDir / "offer-${bookId.encodeForFile()}.json"

    private fun readHeld(): Set<PreparedChapterId> = runCatching {
        json.decodeFromString<List<PreparedChapterId>>(heldFile.readText()).toSet()
    }.getOrDefault(emptySet())

    private fun readPending(): List<PendingBook> = runCatching { json.decodeFromString<List<PendingBook>>(pendingFile.readText()) }.getOrDefault(emptyList())

    private fun savePending(book: PendingBook): Unit = files {
        val others = readPending().filterNot { it.bookId == book.bookId && it.settings == book.settings }
        val all = if (book.hrefs.isEmpty()) others else others + book
        if (all.isEmpty()) pendingFile.deleteQuietly() else write(pendingFile, json.encodeToString(all))
    }

    private fun writeOffer(bookId: String, bookKey: String, offer: DropboxPreparedOffer.Found) {
        val cached = CachedOffer(
            bookKey,
            offer.mismatched,
            offer.incomplete,
            offer.voices.map { voice ->
                CachedVoice(voice.settings, voice.voice, voice.chapters.map { CachedChapter(it.chapterHref, it.archivePath, it.sidecar, it.archiveContentHash) })
            },
        )
        write(offerFile(bookId), json.encodeToString(cached))
    }

    private fun readOffer(bookId: String, bookKey: String): DropboxPreparedOffer.Found? = runCatching {
        val cached = json.decodeFromString<CachedOffer>(offerFile(bookId).readText())
        check(cached.bookKey == bookKey)
        DropboxPreparedOffer.Found(
            cached.voices.map { voice -> DropboxVoiceAudio(voice.settings, voice.voice, voice.chapters.map { DropboxChapterAudio(it.href, it.archivePath, it.sidecar, it.contentHash) }) },
            cached.mismatched,
            cached.incomplete,
        )
    }.getOrNull()

    /** Atomic, so a kill in the middle leaves the old file. */
    private fun write(file: Path, text: String) {
        file.parent?.let { systemFileSystem.createDirectories(it) }
        val temp = file.parent!! / "${file.name}.tmp"
        temp.writeText(text)
        systemFileSystem.atomicMove(temp, file)
    }

    private fun String.encodeForFile() = encodeToByteArray().toByteString().sha256().hex().take(32)

    @Serializable
    private data class PendingBook(val bookId: String, val serverId: String?, val settings: PreparedVoiceSettings, val hrefs: List<String>, val includeHeld: Boolean = false)

    @Serializable
    private class CachedChapter(val href: String, val archivePath: String, val sidecar: DropboxPreparedSidecar, val contentHash: String?)

    @Serializable
    private class CachedVoice(val settings: PreparedVoiceSettings, val voice: String?, val chapters: List<CachedChapter>)

    @Serializable
    private class CachedOffer(val bookKey: String? = null, val mismatched: Int, val incomplete: Boolean, val voices: List<CachedVoice>)
}

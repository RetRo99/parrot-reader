package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.tts.PreparedAudioStorageBreakdown
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import co.touchlab.kermit.Logger
import okio.Path
import okio.use
import kotlinx.serialization.Serializable
import kotlinx.serialization.Required
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal sealed interface PreparedChapterState {
    data object NotPrepared : PreparedChapterState
    data class Partial(val done: Int, val total: Int) : PreparedChapterState {
        /** The sentences on the phone, what Delete frees (RA-24); outside equality, like [OtherSettings.bytes]. */
        var bytes: Long = 0
            private set

        internal constructor(done: Int, total: Int, bytes: Long) : this(done, total) {
            this.bytes = bytes
        }
    }
    data class Ready(val bytes: Long) : PreparedChapterState
    data class OtherSettings(
        val settings: PreparedVoiceSettings,
        val complete: Boolean,
        val done: Int,
        val total: Int,
    ) : PreparedChapterState {
        var bytes: Long = 0
            private set

        internal constructor(
            settings: PreparedVoiceSettings,
            complete: Boolean,
            done: Int,
            total: Int,
            bytes: Long,
        ) : this(settings, complete, done, total) {
            this.bytes = bytes
        }
    }
}

internal data class PreparedSentenceAudio(
    val file: Path,
    val durationMs: Long,
    val encoder: String? = null,
    val primingUs: Long? = null,
)

/**
 * One finished chapter as the backup sweep needs it. The folder names are
 * hashes and cannot be read backwards, but every manifest carries the book id,
 * server id, chapter href and settings it was made for, so the sweep recovers
 * the full identity from the store itself rather than from anything on screen.
 */
internal data class PreparedChapterSummary(
    val id: PreparedChapterId,
    val settings: PreparedVoiceSettings,
    val folder: Path,
    val totalBytes: Long,
    /** How many sentences the manifest holds; the divisor for a per-sentence average. */
    val sentences: Int = 0,
)

@Serializable
private data class AutomaticChapterMetadata(
    val path: String,
    val distance: Int = 0,
    val fullyHeard: Boolean = false,
    val whileCharging: Boolean = false,
    val completedAtMs: Long? = null,
    /** Auto-written sentences in a chapter which still contains user-prepared sentences. */
    val automaticKeys: List<String> = emptyList(),
    /** Manifest growth attributable to those automatic sentences. */
    val automaticManifestBytes: Long = 0,
)

@Serializable
private data class PreparedChapterNote(
    val path: String,
    val createdTimeMs: Long,
    val readLive: Boolean? = null,
    val fromCloud: Boolean = false,
    /** Audio another device saved in the user's own Dropbox; not Parrot Cloud (QA-BUG-0180). */
    val fromDropbox: Boolean = false,
)

/**
 * A rename of one book's prepared audio, written before its first step and removed after its last, so a process that
 * died in the middle finishes it on the next start (QA-BUG-0558). [moves] maps each chapter's old "book/chapter" folder
 * to its new one, or to null when the new id already has its own copy and the old one is dropped.
 */
@Serializable
private class PreparedRenameJournal(val fromId: String, val intoId: String, val moves: Map<String, String?>)

/** Flushes [file] to storage on [fileSystem]. */
internal fun syncFileOn(fileSystem: FileSystem, file: Path) {
    // BrowserFileSystem has no file handles and says so with this exception: there is nothing to flush there.
    try { fileSystem.openReadWrite(file).use { it.flush() } } catch (_: UnsupportedOperationException) { }
}

/** Context-free store. Planned keys retain sentence order and resumable total, never text. */
internal class TtsPreparedStore(
    private val root: Path,
    /** Free bytes on the volume that holds [root]; the platform's (Android: `root.usableSpace`). */
    private val usableBytes: () -> Long,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val publish: (Path, Path) -> Unit = { staging, destination -> systemFileSystem.atomicMove(staging, destination) },
    private val automaticBudgetBytes: Long = AUTOMATIC_BUDGET_BYTES,
    private val totalBudgetBytes: Long = TOTAL_BUDGET_BYTES,
    /** Called after each step of [renameBook] with its name, so a test can stop the rename there (a process that died). */
    private val renameFault: (String) -> Unit = {},
    /** Flushes a file to storage; [renameBook] calls it on the journal before any folder moves. */
    private val syncFile: (Path) -> Unit = { file -> syncFileOn(systemFileSystem, file) },
    /** Flushes a directory's entries (a created or moved file or folder) to storage; [renameBook] calls it after the journal and folder moves. */
    private val syncDirectory: (Path) -> Unit = { directory -> flushDirectory(directory) },
) : TtsPreparedAudioFiles {
    // Every public operation holds this, as @Synchronized did on the JVM.
    private val lock = SynchronizedObject()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val automaticProvenanceFile = root / AUTOMATIC_PROVENANCE_FILE
    private val automaticMetadataFile = root / AUTOMATIC_METADATA_FILE
    private val chapterNotesFile = root / CHAPTER_NOTES_FILE
    private val provenanceJson = Json

    /** Manifests parsed from disk, for the tests that pin per-sentence disk work (C1). */
    internal var manifestReads = 0
        private set

    // C1: what is prepared, in memory. Each entry is stamped with its manifest.json's size and
    // time, so one stat tells whether the disk still says the same; the store's own writes and
    // removals keep it current. Disk is the source of truth: the first global lookup scans it.
    private class CachedManifest(val stamp: Pair<Long?, Long?>, val manifest: PreparedChapterManifest)
    private val manifests = HashMap<Path, CachedManifest>()
    private val keyFolders = HashMap<String, MutableSet<Path>>()
    private var scanned = false

    private val renameJournalFile = root / RENAME_JOURNAL_FILE
    private var keepInvalidFolders = false

    // A rename the last process did not finish is finished before anything reads the store.
    init { runCatching { synchronized(lock) { setAsideUnreadableJournal(); resumeRename() } } }

    /**
     * A journal that cannot be read names folders nobody can repair, and while it stays, read() keeps every invalid folder.
     * So the first start that finds one keeps the folders (this process only) and sets the journal aside as
     * [RENAME_JOURNAL_BAD_FILE]; the next start finds no journal and cleans up as usual. The folders a crashed rename
     * moved are kept through that one start, and a broken folder leaks no longer than that.
     */
    private fun setAsideUnreadableJournal() {
        if (!renameJournalFile.exists() || readRenameJournal() != null) return
        systemFileSystem.atomicMove(renameJournalFile, root / RENAME_JOURNAL_BAD_FILE)
        keepInvalidFolders = true
    }

    fun chapterDirectory(id: PreparedChapterId): Path {
        val server = id.serverId.orEmpty()
        val book = root / hash("${id.serverId?.length ?: -1}:$server${id.bookId}")
        val chapter = book / hash(id.chapterHref)
        require(!book.isSymlink() && !chapter.isSymlink()) { "Unsafe prepared path" }
        require(chapter.canonicalOrMissing().toString().startsWith(root.canonicalOrMissing().toString() + Path.DIRECTORY_SEPARATOR)) {
            "Prepared path escaped root"
        }
        return chapter
    }

    fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>): PreparedChapterManifest = synchronized(lock) {
        return begin(id, settings, keys, automatic = false, distance = 0, whileCharging = false)
    }

    fun beginAutomatic(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        distanceFromCheckpoint: Int = 0,
        whileCharging: Boolean = false,
    ): PreparedChapterManifest = synchronized(lock) {
        require(distanceFromCheckpoint >= 0)
        return begin(id, settings, keys, automatic = true, distance = distanceFromCheckpoint, whileCharging = whileCharging)
    }

    private fun begin(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        automatic: Boolean,
        distance: Int,
        whileCharging: Boolean,
    ): PreparedChapterManifest {
        require(keys.isNotEmpty() && keys.all(::isPreparedSentenceKey)) { "Invalid sentence keys" }
        require(settings.rate.isFinite() && settings.pitch.isFinite() && settings.rate > 0 && settings.pitch > 0)
        val folder = chapterDirectory(id)
        val existing = read(folder)
        if (existing != null && sameSettings(existing.settings(), settings) && existing.sentences.map { it.key } == keys) {
            if (!automatic) clearAutomaticProvenance(id)
            else updateAutomaticMetadata(id, distance = distance, whileCharging = whileCharging)
            return existing
        }
        clearChapterNote(id)
        clearAutomaticProvenance(id)
        remove(folder)
        check(folder.mkdirs() || folder.isDirectory())
        return PreparedChapterManifest(
            bookId = id.bookId, serverId = id.serverId, chapterHref = id.chapterHref,
            voiceId = settings.voiceId, modelVersion = settings.modelVersion, rate = settings.rate, pitch = settings.pitch,
            language = settings.language,
            createdTimeMs = now(), sentences = keys.map(::PreparedSentenceEntry),
        ).also {
            write(folder, it)
            if (automatic) markPreparedAutomatically(id, distance, whileCharging, completedAtMs = null)
        }
    }

    fun state(id: PreparedChapterId, settings: PreparedVoiceSettings): PreparedChapterState = synchronized(lock) {
        val manifest = read(chapterDirectory(id)) ?: return PreparedChapterState.NotPrepared
        val done = manifest.sentences.count { it.durationMs != null }
        if (!sameSettings(manifest.settings(), settings)) {
            // RA-62: the same voice for another book language is audio made with the wrong tag and
            // text rules (a chapter prepared before the language reached Supertonic): made again.
            if (languageOnlyDiffers(manifest.settings(), settings)) return PreparedChapterState.NotPrepared
            return PreparedChapterState.OtherSettings(
                manifest.settings(), manifest.complete, done, manifest.sentences.size, manifest.totalBytes,
            )
        }
        return if (manifest.complete) PreparedChapterState.Ready(manifest.totalBytes)
        else PreparedChapterState.Partial(done, manifest.sentences.size, manifest.totalBytes)
    }

    override fun playableChapter(id: PreparedChapterId): PreparedChapterManifest? = synchronized(lock) {
        read(chapterDirectory(id))?.takeIf { manifest -> manifest.complete } }

    /**
     * Which of [hrefs] have complete prepared audio for [settings], for the Contents list
     * (design decision 6).
     *
     * It costs one `exists()` per entry and a manifest read only for the entries that have
     * a folder, because the folder name is the hash of the href and so can be computed
     * without reading anything. A book with nothing prepared therefore reads no files at
     * all; a fully prepared one reads one manifest per chapter. No chapter text is loaded
     * and no file is opened twice.
     *
     * Audio made for other settings is deliberately absent: it exists, but it will not
     * play, and the icon promises listening without pauses.
     */
    fun readyChapterHrefs(
        bookId: String,
        serverId: String?,
        hrefs: Collection<String>,
        settings: PreparedVoiceSettings,
    ): Set<String> = synchronized(lock) { hrefs.distinct().filterTo(mutableSetOf()) { href ->
        runCatching {
            // A contents entry may be "file#id"; audio is stored under the file's own href.
            val folder = chapterDirectory(PreparedChapterId(bookId, serverId, href.substringBefore('#')))
            folder.isDirectory() && read(folder)?.let { manifest ->
                manifest.complete && sameSettings(manifest.settings(), settings)
            } == true
        }.getOrDefault(false)
    } }

    /** Complete Contents entries and whether their saved voice differs from [settings]. */
    fun readyChapterVoiceDifferences(
        bookId: String,
        serverId: String?,
        hrefs: Collection<String>,
        settings: PreparedVoiceSettings,
    ): Map<String, Boolean> = synchronized(lock) { hrefs.map { href -> href.substringBefore('#') }.distinct().mapNotNull { href ->
        runCatching {
            val folder = chapterDirectory(PreparedChapterId(bookId, serverId, href))
            val manifest = if (folder.isDirectory()) read(folder) else null
            if (manifest?.complete == true && !languageOnlyDiffers(manifest.settings(), settings)) {
                href to (manifest.settings().voiceId != settings.voiceId)
            } else {
                null
            }
        }.getOrNull()
    }.toMap() }

    /**
     * How much of each partly prepared chapter of a book is ready, in whole percent, for
     * Contents' "Audio partly ready" line (the designer's answer 10). Keyed by the file's
     * href. Same cost as [readyChapterHrefs]: a manifest read only where a folder exists.
     * Complete chapters and chapters with nothing yet are left out; partial audio is useful
     * to report even when the reader will use the live voice.
     */
    fun partlyPreparedPercents(
        bookId: String,
        serverId: String?,
        hrefs: Collection<String>,
    ): Map<String, Int> = synchronized(lock) { hrefs.map { href -> href.substringBefore('#') }.distinct().mapNotNull { file ->
        runCatching {
            val folder = chapterDirectory(PreparedChapterId(bookId, serverId, file))
            val manifest = if (folder.isDirectory()) read(folder) else null
            val done = manifest?.sentences?.count { sentence -> sentence.durationMs != null } ?: 0
            if (manifest == null || manifest.complete || done == 0 || manifest.sentences.isEmpty()) {
                null
            } else {
                file to (done * 100 / manifest.sentences.size).coerceAtLeast(1) // "partly ready" is never 0%
            }
        }.getOrNull()
    }.toMap() }

    fun lookup(id: PreparedChapterId, key: String, markUsed: Boolean = false): PreparedSentenceAudio? = synchronized(lock) {
        if (!isPreparedSentenceKey(key)) return null
        return lookupIn(chapterDirectory(id), key, markUsed)
    }

    private fun lookupIn(folder: Path, key: String, markUsed: Boolean): PreparedSentenceAudio? {
        repeat(2) {
            val manifest = read(folder) ?: return null
            val sentence = manifest.sentences.firstOrNull { it.key == key && it.durationMs != null } ?: return null
            val file = folder / "$key.$PREPARED_AUDIO_EXTENSION"
            val audio = systemFileSystem.metadataOrNull(file)
            if (audio?.isRegularFile == true && audio.size == sentence.bytes) {
                if (markUsed && manifest.lastUsedTimeMs?.let { used -> now() - used < MARK_USED_INTERVAL_MS } != true) {
                    write(folder, manifest.copy(lastUsedTimeMs = now()))
                }
                return PreparedSentenceAudio(file, checkNotNull(sentence.durationMs), sentence.encoder, sentence.primingUs)
            }
            forget(folder) // changed behind the cache: the second pass reads and reconciles the disk
        }
        return null
    }

    /** Every key of the chapter that has audio, from one read of its manifest. */
    fun preparedKeys(id: PreparedChapterId): Set<String> = synchronized(lock) {
        read(chapterDirectory(id))?.sentences.orEmpty()
            .filter { sentence -> sentence.durationMs != null }
            .mapTo(hashSetOf()) { sentence -> sentence.key } }

    fun lookup(key: String, markUsed: Boolean = true): PreparedSentenceAudio? = synchronized(lock) {
        if (!isPreparedSentenceKey(key)) return null
        if (!scanned) chapters()
        for (folder in keyFolders[key]?.toList().orEmpty()) {
            lookupIn(folder, key, markUsed)?.let { audio -> return audio }
        }
        return null
    }

    override fun findAudio(id: PreparedChapterId, key: String, markUsed: Boolean): PreparedAudioFile? =
        lookup(id, key, markUsed)?.let { audio -> PreparedAudioFile(audio.file, audio.durationMs, audio.encoder, audio.primingUs) }

    override fun findAudio(key: String, markUsed: Boolean): PreparedAudioFile? =
        lookup(key, markUsed)?.let { audio -> PreparedAudioFile(audio.file, audio.durationMs, audio.encoder, audio.primingUs) }

    override fun add(
        id: PreparedChapterId,
        key: String,
        audio: Path,
        durationMs: Long,
        encoder: String?,
        primingUs: Long?,
    ): Unit = synchronized(lock) {
        require(isPreparedSentenceKey(key)) { "Invalid sentence key" }
        require(audio.isFile() && audio.length() > 0 && durationMs > 0)
        val folder = chapterDirectory(id)
        val manifest = checkNotNull(read(folder)) { "Chapter has not begun" }
        require(manifest.sentences.any { it.key == key }) { "Unplanned sentence key" }
        if (manifest.sentences.any { it.key == key && it.durationMs != null }) return@synchronized
        val size = audio.length()
        val entries = manifest.sentences.map { if (it.key == key) PreparedSentenceEntry(key, durationMs, size, encoder, primingUs) else it }
        val nextManifest = manifest.copy(sentences = entries, complete = false, totalBytes = payloadBytes(entries))
        val manifestDelta = (json.encodeToString(nextManifest).encodeToByteArray().size.toLong() -
            (folder / "manifest.json").length()).coerceAtLeast(0L)
        check(usableBytes() >= size + manifestDelta) { "Not enough usable disk space for prepared audio" }
        check(totalSize() + size + manifestDelta <= totalBudgetBytes) { "Prepared audio reached the 1 GiB limit" }
        val staging = createTempFile("audio-", ".part", folder)
        try {
            systemFileSystem.copy(audio, staging)
            check(staging.length() == size)
            publish(staging, folder / "$key.$PREPARED_AUDIO_EXTENSION")
            write(folder, nextManifest)
        } finally { staging.deleteQuietly() }
    }

    override fun addAutomatically(
        id: PreparedChapterId,
        key: String,
        audio: Path,
        durationMs: Long,
        currentlyPlaying: PreparedChapterId?,
        checkpointHref: String,
        encoder: String?,
        primingUs: Long?,
    ): Boolean = synchronized(lock) {
        require(isPreparedSentenceKey(key) && audio.isFile() && audio.length() > 0 && durationMs > 0)
        val folder = chapterDirectory(id)
        val manifest = checkNotNull(read(folder)) { "Chapter has not begun" }
        require(manifest.sentences.any { it.key == key }) { "Unplanned sentence key" }
        if (manifest.sentences.any { it.key == key && it.durationMs != null }) return true
        val size = audio.length()
        val entries = manifest.sentences.map { if (it.key == key) PreparedSentenceEntry(key, durationMs, size, encoder, primingUs) else it }
        val nextManifest = manifest.copy(sentences = entries, complete = false, totalBytes = payloadBytes(entries))
        val oldManifestSize = (folder / "manifest.json").length()
        val nextManifestSize = json.encodeToString(nextManifest).encodeToByteArray().size.toLong()
        val additionalBytes = size + (nextManifestSize - oldManifestSize).coerceAtLeast(0L)
        if (usableBytes() < additionalBytes) return false
        if (!admitAutomaticBytes(additionalBytes, id, currentlyPlaying, checkpointHref)) return false
        val staging = createTempFile("audio-", ".part", folder)
        try {
            systemFileSystem.copy(audio, staging)
            check(staging.length() == size)
            publish(staging, folder / "$key.$PREPARED_AUDIO_EXTENSION")
            write(folder, nextManifest)
            if (!isPreparedAutomatically(id)) recordAutomaticSentence(id, key, (nextManifestSize - oldManifestSize).coerceAtLeast(0L))
            return true
        } finally { staging.deleteQuietly() }
    }

    fun markComplete(id: PreparedChapterId): Unit = synchronized(lock) {
        val folder = chapterDirectory(id)
        val manifest = checkNotNull(read(folder))
        check(manifest.sentences.all { it.durationMs != null }) { "Chapter still has missing sentences" }
        write(folder, manifest.copy(complete = true))
    }

    fun installVerified(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        manifest: PreparedChapterManifest,
        stagedFolder: Path,
        automatic: Boolean = false,
        distanceFromCheckpoint: Int = 0,
        whileCharging: Boolean = false,
        currentlyPlaying: PreparedChapterId? = null,
        checkpointHref: String = id.chapterHref,
        fromDropbox: Boolean = false,
    ): Unit = synchronized(lock) {
        require(manifest.bookId == id.bookId && manifest.serverId.orEmpty() == id.serverId.orEmpty())
        require(manifest.chapterHref == id.chapterHref && sameSettings(manifest.settings(), settings))
        require(manifest.complete && manifest.sentences.map { it.key } == keys)
        require(!stagedFolder.isSymlink() && stagedFolder.isDirectory())
        if (automatic) {
            val incomingBytes = manifest.totalBytes + (stagedFolder / "manifest.json").length()
            check(admitAutomaticBytes(incomingBytes, id, currentlyPlaying, checkpointHref)) {
                "Automatic prepared audio reached its storage budget"
            }
        }
        val destination = chapterDirectory(id)
        val parent = checkNotNull(destination.parent)
        check(parent.mkdirs() || parent.isDirectory())
        @OptIn(ExperimentalUuidApi::class)
        val replaced = parent / "replaced-${Uuid.random()}"
        val hadPrevious = destination.exists()
        if (hadPrevious) systemFileSystem.atomicMove(destination, replaced)
        try {
            systemFileSystem.atomicMove(stagedFolder, destination)
            forget(destination)
            check(read(destination)?.complete == true) { "Installed chapter did not verify" }
        } catch (error: Throwable) {
            forget(destination)
            if (destination.exists()) remove(destination)
            if (hadPrevious && replaced.exists()) {
                systemFileSystem.atomicMove(replaced, destination)
            }
            throw error
        }
        if (replaced.exists()) runCatching { remove(replaced) }
        if (automatic) markPreparedAutomatically(id, distanceFromCheckpoint, whileCharging = whileCharging)
        else clearAutomaticProvenance(id)
        setChapterNote(id, PreparedChapterNote(provenanceKey(id), manifest.createdTimeMs, fromCloud = !fromDropbox, fromDropbox = fromDropbox))
    }

    fun markInstalledFromCloud(id: PreparedChapterId): Unit = synchronized(lock) {
        val manifest = checkNotNull(read(chapterDirectory(id))) { "Chapter is not installed" }
        check(manifest.complete) { "Installed chapter is incomplete" }
        setChapterNote(id, PreparedChapterNote(provenanceKey(id), manifest.createdTimeMs, fromCloud = true))
    }

    fun markPreparedAutomatically(
        id: PreparedChapterId,
        distance: Int = 0,
        whileCharging: Boolean = false,
        completedAtMs: Long? = now(),
    ): Unit = synchronized(lock) {
        check(read(chapterDirectory(id)) != null) { "Chapter has not begun" }
        val provenance = readAutomaticProvenance()
        val path = provenanceKey(id)
        val metadata = readAutomaticMetadata()
        val old = metadata[path]
        val mixedWithManualAudio = path !in provenance && old?.automaticKeys?.isNotEmpty() == true
        if (!mixedWithManualAudio && provenance.add(path)) writeAutomaticProvenance(provenance)
        metadata[path] = AutomaticChapterMetadata(
            path = path,
            distance = if (mixedWithManualAudio) old?.distance ?: distance else distance,
            fullyHeard = old?.fullyHeard == true,
            whileCharging = whileCharging || old?.whileCharging == true,
            completedAtMs = completedAtMs ?: old?.completedAtMs,
            automaticKeys = old?.automaticKeys.orEmpty(),
            automaticManifestBytes = old?.automaticManifestBytes ?: 0,
        )
        writeAutomaticMetadata(metadata)
    }

    fun markWhileChargingComplete(id: PreparedChapterId, distanceFromCheckpoint: Int): Unit = synchronized(lock) {
        check(read(chapterDirectory(id))?.complete == true) { "Chapter is not complete" }
        val path = provenanceKey(id)
        if (path in readAutomaticProvenance()) {
            markPreparedAutomatically(id, distanceFromCheckpoint, whileCharging = true)
            return
        }
        val metadata = readAutomaticMetadata()
        val old = metadata[path] ?: AutomaticChapterMetadata(path)
        metadata[path] = old.copy(
            distance = distanceFromCheckpoint,
            whileCharging = true,
            completedAtMs = now(),
        )
        writeAutomaticMetadata(metadata)
    }

    fun isPreparedWhileCharging(id: PreparedChapterId): Boolean = synchronized(lock) {
        (isPreparedAutomatically(id) || readAutomaticMetadata()[provenanceKey(id)]?.automaticKeys?.isNotEmpty() == true) &&
            readAutomaticMetadata()[provenanceKey(id)]?.whileCharging == true }

    fun automaticCompletionTimeMs(id: PreparedChapterId): Long? = synchronized(lock) {
        if (isPreparedWhileCharging(id)) readAutomaticMetadata()[provenanceKey(id)]?.completedAtMs else null }

    fun automaticDistance(id: PreparedChapterId): Int? = synchronized(lock) {
        readAutomaticMetadata()[provenanceKey(id)]?.distance }

    fun markFullyHeard(id: PreparedChapterId): Unit = synchronized(lock) {
        val metadata = readAutomaticMetadata()
        val path = provenanceKey(id)
        require(path in readAutomaticProvenance() || metadata[path]?.automaticKeys?.isNotEmpty() == true) {
            "Only automatic audio can be marked fully heard"
        }
        metadata[path] = (metadata[path] ?: AutomaticChapterMetadata(path)).copy(fullyHeard = true)
        writeAutomaticMetadata(metadata)
    }

    fun automaticSize(): Long = synchronized(lock) {
        val provenance = readAutomaticProvenance()
        val metadata = readAutomaticMetadata()
        return chapters().sumOf { (folder, manifest) -> automaticBytes(folder, manifest, provenance, metadata) }
    }

    fun storageBreakdown(): PreparedAudioStorageBreakdown = synchronized(lock) {
        val all = chapters()
        val automatic = readAutomaticProvenance()
        val metadata = readAutomaticMetadata()
        val automaticBytes = all.sumOf { (folder, manifest) -> automaticBytes(folder, manifest, automatic, metadata) }
        val total = all.sumOf { (folder, manifest) -> manifest.totalBytes + (folder / "manifest.json").length() }
        return PreparedAudioStorageBreakdown(total, total - automaticBytes, automaticBytes, automaticBytes > automaticBudgetBytes)
    }

    /** Removes only automatic victims, in policy order, until both budgets can admit [incomingBytes]. */
    fun admitAutomaticBytes(
        incomingBytes: Long,
        active: PreparedChapterId,
        currentlyPlaying: PreparedChapterId?,
        checkpointHref: String,
        automaticBudget: Long = automaticBudgetBytes,
        totalBudget: Long = totalBudgetBytes,
    ): Boolean = synchronized(lock) {
        require(incomingBytes >= 0 && automaticBudget >= 0 && totalBudget >= 0)
        val all = chapters()
        val automatic = readAutomaticProvenance()
        fun size(pair: Pair<Path, PreparedChapterManifest>) = pair.second.totalBytes + (pair.first / "manifest.json").length()
        var total = all.sumOf(::size)
        val metadata = readAutomaticMetadata()
        var auto = all.sumOf { (folder, manifest) -> automaticBytes(folder, manifest, automatic, metadata) }
        if (auto + incomingBytes <= automaticBudget && total + incomingBytes <= totalBudget) return true
        val protected = setOfNotNull(active, currentlyPlaying).map(::provenanceKey).toSet()
        val victims = all.filter { (_, m) ->
            val id = PreparedChapterId(m.bookId, m.serverId, m.chapterHref)
            provenanceKey(id) in automatic && provenanceKey(id) !in protected
        }.sortedWith(
            compareByDescending<Pair<Path, PreparedChapterManifest>> { pair -> metadata[provenanceKey(PreparedChapterId(pair.second.bookId, pair.second.serverId, pair.second.chapterHref))]?.fullyHeard == true }
                .thenByDescending { pair -> metadata[provenanceKey(PreparedChapterId(pair.second.bookId, pair.second.serverId, pair.second.chapterHref))]?.distance ?: 0 }
                .thenBy { it.second.createdTimeMs },
        )
        val retained = automatic.toMutableSet()
        for ((folder, manifest) in victims) {
            if (auto + incomingBytes <= automaticBudget && total + incomingBytes <= totalBudget) break
            val id = PreparedChapterId(manifest.bookId, manifest.serverId, manifest.chapterHref)
            val key = provenanceKey(id)
            val bytes = size(folder to manifest)
            clearChapterNote(id)
            remove(folder)
            retained.remove(key)
            metadata.remove(key)
            auto -= bytes
            total -= bytes
        }
        if (retained != automatic) writeAutomaticProvenance(retained)
        writeAutomaticMetadata(metadata)
        return auto + incomingBytes <= automaticBudget && total + incomingBytes <= totalBudget
    }

    fun isPreparedAutomatically(id: PreparedChapterId): Boolean = synchronized(lock) {
        provenanceKey(id) in readAutomaticProvenance() && read(chapterDirectory(id)) != null }

    fun clearAutomaticProvenance(id: PreparedChapterId): Unit = synchronized(lock) {
        val provenance = readAutomaticProvenance()
        val path = provenanceKey(id)
        if (provenance.remove(path)) writeAutomaticProvenance(provenance)
        val metadata = readAutomaticMetadata()
        if (metadata.remove(path) != null) writeAutomaticMetadata(metadata)
    }

    override fun readLive(id: PreparedChapterId): Boolean = synchronized(lock) {
        val manifest = read(chapterDirectory(id)) ?: return false
        chapterNote(id, manifest)?.readLive ?: manifest.complete
    }

    fun setReadLive(id: PreparedChapterId, value: Boolean): Unit = synchronized(lock) {
        val manifest = read(chapterDirectory(id)) ?: return
        val path = provenanceKey(id)
        val notes = readChapterNotes()
        val existing = notes[path]?.takeIf { note -> note.createdTimeMs == manifest.createdTimeMs }
        notes[path] = PreparedChapterNote(
            path = path,
            createdTimeMs = manifest.createdTimeMs,
            readLive = value,
            fromCloud = existing?.fromCloud == true,
            fromDropbox = existing?.fromDropbox == true,
        )
        writeChapterNotes(notes)
    }

    /** Audio that another device prepared, whichever way it arrived. */
    fun isFromAnotherDevice(id: PreparedChapterId): Boolean = synchronized(lock) { chapterNote(id)?.let { it.fromCloud || it.fromDropbox } == true }

    fun isFromCloud(id: PreparedChapterId): Boolean = synchronized(lock) { chapterNote(id)?.fromCloud == true }

    private fun chapterNote(
        id: PreparedChapterId,
        manifest: PreparedChapterManifest? = read(chapterDirectory(id)),
    ): PreparedChapterNote? {
        if (manifest == null) return null
        return readChapterNotes()[provenanceKey(id)]
            ?.takeIf { note -> note.createdTimeMs == manifest.createdTimeMs }
    }

    private fun setChapterNote(id: PreparedChapterId, note: PreparedChapterNote) {
        val notes = readChapterNotes()
        notes[provenanceKey(id)] = note
        writeChapterNotes(notes)
    }

    private fun clearChapterNote(id: PreparedChapterId) {
        val notes = readChapterNotes()
        if (notes.remove(provenanceKey(id)) != null) writeChapterNotes(notes)
    }

    fun delete(id: PreparedChapterId): Unit = synchronized(lock) {
        clearChapterNote(id)
        clearAutomaticProvenance(id)
        remove(chapterDirectory(id))
    }

    fun deleteAll(): Unit = synchronized(lock) { root.listFiles()?.forEach(::remove) }

    /** Every chapter prepared with [voiceId], in every book: deleting the own voice's sample takes its audio with it. */
    fun deleteVoice(voiceId: String): Unit = synchronized(lock) {
        val removed = mutableSetOf<String>()
        root.listFiles()?.filter { folder -> folder.isDirectory() }?.forEach { book ->
            book.listFiles()?.filter { chapter -> chapter.isDirectory() }?.forEach { chapter ->
                if (read(chapter)?.voiceId == voiceId) {
                    removed += "${book.name}/${chapter.name}"
                    remove(chapter)
                }
            }
        }
        if (removed.isEmpty()) return@synchronized
        val provenance = readAutomaticProvenance()
        if (provenance.removeAll { path -> path in removed }) writeAutomaticProvenance(provenance)
        val metadata = readAutomaticMetadata()
        if (metadata.keys.removeAll { path -> path in removed }) writeAutomaticMetadata(metadata)
        val notes = readChapterNotes()
        if (notes.keys.removeAll { path -> path in removed }) writeChapterNotes(notes)
    }

    /**
     * Everything prepared for one book, for design decision 8.
     *
     * It takes no server id, and deliberately so. The folder name hashes the server id
     * together with the book id, and a caller that guesses the wrong one deletes a folder
     * that does not exist and reports success: on the Samsung the book-detail screen
     * passed "parrot-cloud" while the manifest said "local", and the audio survived a
     * removal in silence. A book's prepared audio is identified by its book id, so that
     * is the only thing asked for, and every server's copy of that book goes.
     *
     * The cost is reading one manifest per book folder, which a deletion can afford;
     * nothing else in the store scans like this.
     */
    fun deleteBook(bookId: String): Unit = synchronized(lock) {
        val removedBookFolders = mutableSetOf<String>()
        root.listFiles()?.filter { folder -> folder.isDirectory() }?.forEach { book ->
            val belongs = book.listFiles()?.asSequence()
                ?.filter { chapter -> chapter.isDirectory() }
                ?.mapNotNull { chapter -> read(chapter) }
                ?.any { manifest -> manifest.bookId == bookId } == true
            if (belongs) {
                removedBookFolders += book.name
                remove(book)
            }
        }
        val provenance = readAutomaticProvenance()
        val retained = provenance.filterTo(mutableSetOf()) { path -> path.substringBefore('/') !in removedBookFolders }
        if (retained != provenance) writeAutomaticProvenance(retained)
        val metadata = readAutomaticMetadata()
        if (metadata.keys.removeAll { it.substringBefore('/') in removedBookFolders }) writeAutomaticMetadata(metadata)
        val notes = readChapterNotes()
        if (notes.keys.removeAll { it.substringBefore('/') in removedBookFolders }) writeChapterNotes(notes)
    }

    /**
     * QA-BUG-0558: a book renamed to its fingerprint id keeps the audio prepared under the old
     * one. Each chapter folder moves to the new book's folder and its manifest takes the new
     * book id; the provenance, metadata and notes entries follow. A chapter the new id already
     * has keeps its own copy and the old one is dropped. Like [deleteBook] it asks for no
     * server id: the manifest holds the one each chapter was made with.
     */
    fun renameBook(fromId: String, intoId: String): Unit = synchronized(lock) {
        if (fromId == intoId) return@synchronized
        resumeRename()
        val moves = mutableMapOf<String, String?>() // old "book/chapter" key -> new key, null when dropped
        for ((folder, manifest) in chapters().filter { (_, manifest) -> manifest.bookId == fromId }) {
            val target = chapterDirectory(PreparedChapterId(intoId, manifest.serverId, manifest.chapterHref))
            moves[folder.relativeTo(root).segments.joinToString("/")] =
                if (target.exists()) null else target.relativeTo(root).segments.joinToString("/")
        }
        if (moves.isEmpty()) return@synchronized
        val journal = PreparedRenameJournal(fromId, intoId, moves)
        val staging = createTempFile("rename-", ".part", root)
        try {
            staging.writeText(json.encodeToString(journal))
            syncFile(staging) // on disk before any folder moves: a power loss must not leave moved folders and no journal
            systemFileSystem.atomicMove(staging, renameJournalFile)
            renameFault("journaled")
            // The journal's entry in root must be on storage before a folder moves, or a power loss can leave moved folders and no journal.
            syncDirectoryBestEffort(root)
        } finally { staging.deleteQuietly() }
        applyRename(journal)
    }

    /** Finishes a rename a dead process left behind; a journal that cannot be read stays (read() keeps the folders it names) until the next rename replaces it. */
    private fun resumeRename() {
        val journal = readRenameJournal() ?: return
        applyRename(journal)
    }

    private fun readRenameJournal(): PreparedRenameJournal? = runCatching {
        require(!renameJournalFile.isSymlink() && renameJournalFile.isFile())
        json.decodeFromString<PreparedRenameJournal>(renameJournalFile.readText())
    }.getOrNull()

    /**
     * A directory that cannot be synced (a file system that refuses fsync on one) leaves the rename as durable as it was
     * before round 5, which is better than a rename that never completes: failures are not passed on.
     */
    private fun syncDirectoryBestEffort(directory: Path) {
        runCatching { syncDirectory(directory) }.onFailure { error ->
            // A refused sync must stay visible, or a broken platform sync goes unnoticed (it did once on Android).
            if (error !is UnsupportedOperationException) Logger.w(error) { "TtsPreparedStore: directory sync failed for $directory" }
        }
    }

    /** Every step can run again after a crash: it looks at what is on disk, not at what the last run did. */
    private fun applyRename(journal: PreparedRenameJournal) {
        val oldBooks = mutableSetOf<Path>()
        val touched = linkedSetOf<Path>()
        for ((oldKey, newKey) in journal.moves) {
            val folder = oldKey.split('/').fold(root) { path, part -> path / part }
            oldBooks += folder.parent!!
            if (newKey == null || folder.exists() && folder.isDirectory() && keyPath(newKey).exists()) {
                if (folder.exists()) remove(folder)
                continue
            }
            val target = keyPath(newKey)
            if (folder.exists()) {
                check(target.parent!!.mkdirs() || target.parent!!.isDirectory())
                systemFileSystem.atomicMove(folder, target)
                touched += target.parent!!
                touched += folder.parent!!
                renameFault("moved")
                forget(folder)
            }
            read(target) // rewrites the manifest's book id: the journal says whose folder this is now
            renameFault("manifest")
        }
        oldBooks.filter { book -> book.exists() && book.listFiles().isNullOrEmpty() }.forEach(::remove)
        // The moves are on storage before the journal that can repeat them goes (a resumed rename syncs the same way).
        (touched + root).filter { directory -> directory.exists() }.forEach(::syncDirectoryBestEffort)
        val moved = journal.moves
        val provenance = readAutomaticProvenance()
        if (provenance.removeAll { path -> path in moved }) {
            moved.values.filterNotNull().forEach { path -> provenance += path }
            writeAutomaticProvenance(provenance)
        }
        renameFault("provenance")
        val metadata = readAutomaticMetadata()
        val movedMetadata = metadata.keys.filter { path -> path in moved }
        if (movedMetadata.isNotEmpty()) {
            movedMetadata.forEach { path ->
                val entry = metadata.remove(path)!!
                moved[path]?.let { newPath -> metadata[newPath] = entry.copy(path = newPath) }
            }
            writeAutomaticMetadata(metadata)
        }
        renameFault("metadata")
        val notes = readChapterNotes()
        val movedNotes = notes.keys.filter { path -> path in moved }
        if (movedNotes.isNotEmpty()) {
            movedNotes.forEach { path ->
                val note = notes.remove(path)!!
                moved[path]?.let { newPath -> notes[newPath] = note.copy(path = newPath) }
            }
            writeChapterNotes(notes)
        }
        renameFault("notes")
        renameJournalFile.deleteQuietly()
    }

    private fun keyPath(key: String): Path = key.split('/').fold(root) { path, part -> path / part }

    /**
     * Every chapter that finished preparing, newest last. Only complete ones:
     * a partly prepared chapter is never packed or uploaded.
     */
    fun completeChapters(): List<PreparedChapterSummary> = synchronized(lock) { chapters()
        .filter { (_, manifest) -> manifest.complete }
        .sortedBy { (_, manifest) -> manifest.createdTimeMs }
        .map { (folder, manifest) ->
            PreparedChapterSummary(
                id = PreparedChapterId(manifest.bookId, manifest.serverId, manifest.chapterHref),
                settings = manifest.settings(),
                folder = folder,
                totalBytes = manifest.totalBytes,
                sentences = manifest.sentences.count { it.durationMs != null },
            )
        } }

    /** Includes manifests, not just the payload total in each manifest. */
    fun totalSize(): Long = synchronized(lock) {
        if (!scanned) chapters()
        manifests.values.sumOf { cached -> cached.manifest.totalBytes + (cached.stamp.first ?: 0L) }
    }

    fun enforceLimit(
        active: PreparedChapterId? = null,
        maxBytes: Long = totalBudgetBytes,
        currentlyPlaying: PreparedChapterId? = null,
    ): Unit = synchronized(lock) {
        require(maxBytes >= 0)
        val protectedWrite = active ?: PreparedChapterId("", null, "")
        admitAutomaticBytes(0, protectedWrite, currentlyPlaying, "", automaticBudget = Long.MAX_VALUE, totalBudget = maxBytes)
    }

    private fun chapters(): List<Pair<Path, PreparedChapterManifest>> = buildList<Pair<Path, PreparedChapterManifest>> {
        for (book in root.listFiles().orEmpty()) {
            if (book.canonicalOrMissing() == automaticProvenanceFile.canonicalOrMissing() ||
                book.canonicalOrMissing() == automaticMetadataFile.canonicalOrMissing() ||
                book.canonicalOrMissing() == chapterNotesFile.canonicalOrMissing() ||
                book.canonicalOrMissing() == renameJournalFile.canonicalOrMissing() ||
                book.name == RENAME_JOURNAL_BAD_FILE
            ) continue
            if (book.isSymlink()) { book.deleteQuietly(); continue }
            if (!book.isDirectory()) { book.deleteQuietly(); continue }
            for (folder in book.listFiles().orEmpty()) {
                if (folder.isSymlink()) { folder.deleteQuietly(); continue }
                if (!folder.isDirectory()) { folder.deleteQuietly(); continue }
                read(folder)?.let { add(folder to it) }
            }
        }
    }.also { found ->
        val present = found.mapTo(hashSetOf()) { (folder, _) -> folder }
        manifests.keys.filter { folder -> folder !in present }.forEach(::forget)
        scanned = true
    }

    private fun manifestStamp(folder: Path): Pair<Long?, Long?>? =
        systemFileSystem.metadataOrNull(folder / "manifest.json")?.let { metadata -> metadata.size to metadata.lastModifiedAtMillis }

    private fun remember(folder: Path, manifest: PreparedChapterManifest) {
        manifests[folder]?.let { old -> unindex(folder, old.manifest) }
        manifests[folder] = CachedManifest(manifestStamp(folder) ?: (null to null), manifest)
        manifest.sentences.forEach { sentence ->
            if (sentence.durationMs != null) keyFolders.getOrPut(sentence.key) { hashSetOf() }.add(folder)
        }
    }

    private fun unindex(folder: Path, manifest: PreparedChapterManifest) {
        manifest.sentences.forEach { sentence ->
            keyFolders[sentence.key]?.let { folders -> folders.remove(folder); if (folders.isEmpty()) keyFolders.remove(sentence.key) }
        }
    }

    /** Drops [path] and everything cached below it. */
    private fun forget(path: Path) {
        val prefix = path.toString() + Path.DIRECTORY_SEPARATOR
        manifests.keys.filter { folder -> folder == path || folder.toString().startsWith(prefix) }.forEach { folder ->
            manifests.remove(folder)?.let { old -> unindex(folder, old.manifest) }
        }
    }

    private fun read(folder: Path): PreparedChapterManifest? {
        val stamp = manifestStamp(folder)
        if (stamp == null) forget(folder)
        else manifests[folder]?.takeIf { cached -> cached.stamp == stamp }?.let { cached -> return cached.manifest }
        if (!folder.exists()) return null
        val file = (folder / "manifest.json")
        manifestReads++
        var repaired = false
        val decoded = try {
            require(!file.isSymlink() && file.isFile() && file.length() in 1..8_388_608)
            val text = file.readText()
            var parsed = json.decodeFromString<PreparedChapterManifest>(text)
            require(parsed.formatVersion == PREPARED_MANIFEST_VERSION && parsed.sentences.isNotEmpty())
            require(parsed.rate.isFinite() && parsed.pitch.isFinite() && parsed.rate > 0 && parsed.pitch > 0)
            require(parsed.totalBytes >= 0 && parsed.sentences.all {
                isPreparedSentenceKey(it.key) && (it.durationMs == null && it.bytes == 0L || it.durationMs != null && it.durationMs > 0 && it.bytes > 0)
            })
            if (chapterDirectory(PreparedChapterId(parsed.bookId, parsed.serverId, parsed.chapterHref)).canonicalOrMissing() != folder.canonicalOrMissing()) {
                // A rename died between moving this folder and rewriting its manifest: the manifest still names the old book.
                val pending = requireNotNull(readRenameJournal())
                require(parsed.bookId == pending.fromId)
                parsed = parsed.copy(bookId = pending.intoId)
                require(chapterDirectory(PreparedChapterId(parsed.bookId, parsed.serverId, parsed.chapterHref)).canonicalOrMissing() == folder.canonicalOrMissing())
                repaired = true
            }
            require(parsed.totalBytes == payloadBytes(parsed.sentences))
            require(parsed.sentences.groupBy { it.key }.values.all { entries -> entries.distinct().size == 1 })
            withPriming(folder, parsed, text)
        } catch (_: Exception) {
            // While a rename is unfinished, an unreadable folder may be one it is about to repair: keep it.
            if (!renameJournalFile.exists() && !keepInvalidFolders) runCatching { remove(folder) }
            return null
        }
        val legacyKeys = decoded.second || repaired
        val primed = decoded.first
        val entries = primed.sentences.map { entry ->
            val audio = entry.durationMs?.let {
                systemFileSystem.metadataOrNull(folder / "${entry.key}.$PREPARED_AUDIO_EXTENSION")
            }
            if (audio?.isRegularFile == true && audio.symlinkTarget == null && audio.size == entry.bytes) entry
            else PreparedSentenceEntry(entry.key)
        }
        val listed = entries.filter { it.durationMs != null }.map { "${it.key}.$PREPARED_AUDIO_EXTENSION" }.toSet() +
            "manifest.json" + PREPARED_PRIMING_FILE
        folder.listFiles()?.filter { it.name !in listed }?.forEach(::remove)
        val reconciled = primed.copy(
            sentences = entries, complete = primed.complete && entries.all { it.durationMs != null }, totalBytes = payloadBytes(entries),
        )
        // A manifest that still carries the priming keys is rewritten in main's shape at once (F5d).
        if (reconciled != primed || legacyKeys) write(folder, reconciled) else remember(folder, reconciled)
        return reconciled
    }

    /**
     * [parsed] with each sentence's encoder and priming from [PREPARED_PRIMING_FILE], or, when that is
     * missing or unreadable, from the keys a manifest written before F5d carries; second: whether it
     * carried them. Without either record a sentence plays whole.
     */
    private fun withPriming(folder: Path, parsed: PreparedChapterManifest, text: String): Pair<PreparedChapterManifest, Boolean> {
        val legacyKeys = runCatching {
            json.parseToJsonElement(text).jsonObject.getValue("sentences").jsonArray
                .any { entry -> entry.jsonObject.let { "primingUs" in it || "encoder" in it } }
        }.getOrDefault(false)
        val file = folder / PREPARED_PRIMING_FILE
        val records = runCatching {
            require(!file.isSymlink() && file.isFile() && file.length() in 1..1_048_576)
            json.decodeFromString<List<PreparedSentencePriming>>(file.readText())
        }.getOrNull() ?: if (legacyKeys) {
            runCatching { json.decodeFromString<LegacyPrimingManifest>(text).sentences }.getOrDefault(emptyList())
        } else emptyList()
        val byKey = records.associateBy { it.key }
        val sentences = parsed.sentences.map { entry ->
            val record = byKey[entry.key]
            // A record left beside a newer file by a failed or interrupted write is ignored (RA-60).
            if (entry.durationMs == null || record == null || record.bytes != null && record.bytes != entry.bytes) entry
            else entry.copy(encoder = record.encoder, primingUs = record.primingUs)
        }
        return parsed.copy(sentences = sentences) to legacyKeys
    }

    private fun write(folder: Path, manifest: PreparedChapterManifest) {
        writePriming(folder, manifest) // before the manifest, so a manifest never meets an older record (RA-60)
        val staging = createTempFile("manifest-", ".part", folder)
        try {
            staging.writeText(json.encodeToString(manifest))
            systemFileSystem.atomicMove(staging, folder / "manifest.json")
            remember(folder, manifest)
        } finally { staging.deleteQuietly() }
    }

    // shortcut: priming.json's few bytes are left out of the storage budgets; count them if it ever grows.
    private fun writePriming(folder: Path, manifest: PreparedChapterManifest) {
        val file = folder / PREPARED_PRIMING_FILE
        val records = manifest.sentences
            .filter { it.durationMs != null && (it.encoder != null || it.primingUs != null) }
            .distinctBy { it.key }
            .map { PreparedSentencePriming(it.key, it.encoder, it.primingUs, it.bytes) }
        // A lost record only means the sentence plays unclipped, as on main, so a failure here never fails the write.
        val written = records.isNotEmpty() && runCatching {
            val staging = createTempFile("priming-", ".part", folder)
            try {
                staging.writeText(json.encodeToString(records))
                systemFileSystem.atomicMove(staging, file)
            } finally { staging.deleteQuietly() }
        }.isSuccess
        if (!written) file.deleteQuietly()
    }

    private fun provenanceKey(id: PreparedChapterId): String =
        chapterDirectory(id).relativeTo(root).segments.joinToString("/")

    private fun readAutomaticProvenance(): MutableSet<String> = runCatching {
        require(!automaticProvenanceFile.isSymlink())
        if (!automaticProvenanceFile.isFile()) return mutableSetOf()
        require(automaticProvenanceFile.length() in 1..1_048_576)
        provenanceJson.decodeFromString<List<String>>(automaticProvenanceFile.readText())
            .filter { it.matches(Regex("[a-f0-9]{64}/[a-f0-9]{64}")) }
            .toMutableSet()
    }.getOrDefault(mutableSetOf())

    private fun writeAutomaticProvenance(provenance: Set<String>) {
        if (provenance.isEmpty()) {
            automaticProvenanceFile.deleteQuietly()
            return
        }
        check(root.mkdirs() || root.isDirectory())
        val staging = createTempFile("automatic-provenance-", ".part", root)
        try {
            staging.writeText(provenanceJson.encodeToString(provenance.sorted()))
            systemFileSystem.atomicMove(staging, automaticProvenanceFile)
        } finally {
            staging.deleteQuietly()
        }
    }

    private fun readAutomaticMetadata(): MutableMap<String, AutomaticChapterMetadata> = runCatching {
        if (!automaticMetadataFile.isFile() || automaticMetadataFile.isSymlink()) return mutableMapOf()
        require(automaticMetadataFile.length() in 1..1_048_576)
        provenanceJson.decodeFromString<List<AutomaticChapterMetadata>>(automaticMetadataFile.readText())
            .filter { it.path.matches(Regex("[a-f0-9]{64}/[a-f0-9]{64}")) }
            .associateByTo(mutableMapOf()) { it.path }
    }.getOrDefault(mutableMapOf())

    private fun writeAutomaticMetadata(metadata: Map<String, AutomaticChapterMetadata>) {
        if (metadata.isEmpty()) { automaticMetadataFile.deleteQuietly(); return }
        check(root.mkdirs() || root.isDirectory())
        val staging = createTempFile("automatic-metadata-", ".part", root)
        try {
            staging.writeText(provenanceJson.encodeToString(metadata.values.sortedBy { it.path }))
            systemFileSystem.atomicMove(staging, automaticMetadataFile)
        } finally { staging.deleteQuietly() }
    }

    private fun readChapterNotes(): MutableMap<String, PreparedChapterNote> = runCatching {
        require(!chapterNotesFile.isSymlink())
        if (!chapterNotesFile.isFile()) return mutableMapOf()
        require(chapterNotesFile.length() in 1..1_048_576)
        provenanceJson.decodeFromString<List<PreparedChapterNote>>(chapterNotesFile.readText())
            .filter { note -> note.path.matches(Regex("[a-f0-9]{64}/[a-f0-9]{64}")) && note.createdTimeMs >= 0 }
            .associateByTo(mutableMapOf()) { note -> note.path }
    }.getOrDefault(mutableMapOf())

    private fun writeChapterNotes(notes: Map<String, PreparedChapterNote>) {
        val current = notes.values.filter { note ->
            note.path.matches(Regex("[a-f0-9]{64}/[a-f0-9]{64}")) && note.createdTimeMs >= 0 && chapterNoteMatches(note)
        }
        if (current.isEmpty()) {
            chapterNotesFile.deleteQuietly()
            return
        }
        check(root.mkdirs() || root.isDirectory())
        val staging = createTempFile("chapter-notes-", ".part", root)
        try {
            staging.writeText(provenanceJson.encodeToString(current.sortedBy { note -> note.path }))
            systemFileSystem.atomicMove(staging, chapterNotesFile)
        } finally {
            staging.deleteQuietly()
        }
    }

    private fun chapterNoteMatches(note: PreparedChapterNote): Boolean = runCatching {
        val folder = root / note.path
        val manifestFile = (folder / "manifest.json")
        if (folder.isSymlink() || manifestFile.isSymlink() ||
            !manifestFile.isFile() || manifestFile.length() !in 1..8_388_608
        ) return false
        val manifest = json.decodeFromString<PreparedChapterManifest>(manifestFile.readText())
        manifest.formatVersion == PREPARED_MANIFEST_VERSION && manifest.createdTimeMs == note.createdTimeMs
    }.getOrDefault(false)

    private fun updateAutomaticMetadata(id: PreparedChapterId, distance: Int, whileCharging: Boolean) {
        val metadata = readAutomaticMetadata()
        val path = provenanceKey(id)
        metadata[path] = (metadata[path] ?: AutomaticChapterMetadata(path)).copy(
            distance = distance,
            whileCharging = whileCharging || metadata[path]?.whileCharging == true,
        )
        writeAutomaticMetadata(metadata)
    }

    private fun recordAutomaticSentence(id: PreparedChapterId, key: String, manifestDelta: Long) {
        val metadata = readAutomaticMetadata()
        val path = provenanceKey(id)
        val old = metadata[path] ?: AutomaticChapterMetadata(path)
        metadata[path] = old.copy(
            automaticKeys = (old.automaticKeys + key).distinct(),
            automaticManifestBytes = old.automaticManifestBytes + manifestDelta,
        )
        writeAutomaticMetadata(metadata)
    }

    private fun automaticBytes(
        folder: Path,
        manifest: PreparedChapterManifest,
        provenance: Set<String>,
        metadata: Map<String, AutomaticChapterMetadata>,
    ): Long {
        val id = PreparedChapterId(manifest.bookId, manifest.serverId, manifest.chapterHref)
        val path = provenanceKey(id)
        if (path in provenance) return manifest.totalBytes + (folder / "manifest.json").length()
        val automatic = metadata[path] ?: return 0L
        val keys = automatic.automaticKeys.toSet()
        if (keys.isEmpty()) return 0L
        return manifest.sentences.filter { sentence -> sentence.key in keys }.sumOf { sentence -> sentence.bytes } +
            automatic.automaticManifestBytes
    }

    private fun remove(file: Path) {
        forget(file)
        removeTree(file)
    }

    private fun removeTree(file: Path) {
        if (file.isSymlink()) {
            check(file.deleteQuietly()) { "Cannot remove prepared symlink" }
            return
        }
        if (file.isDirectory()) file.listFiles()?.forEach(::removeTree)
        check(!file.exists() || file.deleteQuietly()) { "Cannot remove prepared file" }
    }

    private fun PreparedChapterManifest.settings() = PreparedVoiceSettings(voiceId, modelVersion, rate, pitch, language)
    private fun hash(value: String) = value.encodeUtf8().sha256().hex()
    private fun sameSettings(first: PreparedVoiceSettings, second: PreparedVoiceSettings) =
        first.voiceId.orEmpty() == second.voiceId.orEmpty() && first.modelVersion.orEmpty() == second.modelVersion.orEmpty() &&
            (first.rate * 100).toInt() == (second.rate * 100).toInt() && (first.pitch * 100).toInt() == (second.pitch * 100).toInt() &&
            first.language == second.language
    private fun languageOnlyDiffers(first: PreparedVoiceSettings, second: PreparedVoiceSettings) =
        first.language != second.language && sameSettings(first.copy(language = second.language), second)
    private fun payloadBytes(entries: List<PreparedSentenceEntry>) = entries.distinctBy { it.key }.sumOf { it.bytes }

    private companion object {
        const val AUTOMATIC_PROVENANCE_FILE = "automatic-provenance.json"
        const val AUTOMATIC_METADATA_FILE = "automatic-metadata.json"
        const val CHAPTER_NOTES_FILE = "chapter-notes.json"
        const val RENAME_JOURNAL_FILE = "rename-pending.json"
        const val RENAME_JOURNAL_BAD_FILE = "rename-pending.bad"
        const val AUTOMATIC_BUDGET_BYTES = 256L * 1024 * 1024
        const val TOTAL_BUDGET_BYTES = 1024L * 1024 * 1024
        const val MARK_USED_INTERVAL_MS = 60L * 60 * 1000
    }
}

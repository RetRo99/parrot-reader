package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.ui.reader.DropboxSendLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path

/** What happened to one chapter's send. Values only, so a later run can turn them into row text. */
internal enum class DropboxSendState {
    Sent,
    /** Dropbox already held an equal archive with a readable sidecar. */
    AlreadyInDropbox,
    SwitchOff,
    NotComplete,
    NotApplicable,
    WaitingForWifi,
    PausedFull,
    PausedNeedsWrite,
    NotConnected,
    /** Offline, rate limited, or a listing that could not be trusted: try again at the next sweep. */
    Retry,
    Failed,
}

/** What one write to Dropbox came to. [Unavailable] covers offline, rate limits and every error that says nothing about the file. */
internal sealed interface DropboxPutResult {
    data object Ok : DropboxPutResult
    /** Dropbox `insufficient_space`. */
    data object Full : DropboxPutResult
    /** A 401 `missing_scope`: the token cannot write until the user allows it again. */
    data object NeedsWrite : DropboxPutResult
    data object NotConnected : DropboxPutResult
    data object Unavailable : DropboxPutResult
    data object TooLarge : DropboxPutResult
    /** The path is not a file path of the layout; nothing was sent. */
    data object Refused : DropboxPutResult
}

/**
 * The Dropbox calls the sender needs, implemented where lib/server-dropbox is visible (Android).
 * The only delete is for the sidecar of an archive about to be overwritten; a local delete never reaches Dropbox.
 */
internal interface DropboxPreparedSink : DropboxPreparedListing {
    /** Creates or overwrites one file under the layout root. */
    suspend fun put(path: String, bytes: ByteArray): DropboxPutResult

    /** Removes one file of the layout; a file already gone is Ok. */
    suspend fun delete(path: String): DropboxPutResult
}

/** What the sender must know about a book to name its folder and its chapters' text. */
internal class DropboxSendBookFacts(
    /** [DropboxPreparedLayout.bookKey] of the book file's SHA-256. */
    val bookKey: String,
    /** The voice's display name for the sidecar; null when unknown. */
    val voiceName: (PreparedVoiceSettings) -> String?,
    /** [dropboxChapterTextHash] of the chapter as this copy plays it; null when it cannot be read. */
    val chapterTextHash: suspend (chapterHref: String) -> String?,
)

internal interface DropboxSendBooks {
    /** Null when the book has no epub file or SHA-256 on this device, or is not one the sender handles. */
    suspend fun facts(id: PreparedChapterId): DropboxSendBookFacts?
}

/** The user's two switches. Both default to off. */
internal interface PreparedChapterDropboxSettings {
    val sendEnabled: Boolean
    val mobileDataAllowed: Boolean
}

/**
 * Sends finished prepared chapters to the user's own Dropbox, one at a time, once the user has turned
 * sharing on. Per chapter: archive first, then its sidecar (a half-sent chapter has no sidecar, so
 * discovery never offers it). It never deletes in Dropbox: the port has no delete.
 *
 * What it shares with [PreparedChapterBackupQueue]: [TtsPreparedChapterArchive.pack] and its bytes,
 * the outbox directory, [PreparedBackupNetwork] (the one unmetered gate) and the store. Its retry and
 * hold rules belong to the Parrot Cloud transfer engine and do not apply here: there is no transfer
 * row, the work is derived from the store (every complete chapter, minus what Dropbox already holds),
 * so a restart sweep resends whatever is pending.
 */
internal class PreparedChapterDropboxQueue(
    private val store: TtsPreparedStore,
    private val archive: TtsPreparedChapterArchive,
    private val outbox: Path,
    private val sink: DropboxPreparedSink,
    private val books: DropboxSendBooks,
    private val network: PreparedBackupNetwork,
    private val settings: PreparedChapterDropboxSettings,
    private val onChanged: () -> Unit = {},
    /** Each chapter's outcome, for a fixed-message log line; carries no name or path. */
    private val onResult: (DropboxSendState) -> Unit = {},
    /** An unexpected exception (its class only is worth logging: messages can name files). */
    private val onError: (String) -> Unit = {},
    /** Keeps which chapters were sent across restarts (QA-BUG-0232); null keeps them in memory only. */
    private val sentFile: Path? = null,
    /** The signed-in Dropbox account now (null when none). Asked when a send starts and again before it is recorded. */
    private val accountNow: suspend () -> String? = { null },
) {
    private val gate = Mutex()

    /** Set by a full Dropbox or a token that cannot write; sending stays stopped until [resume]. */
    private var paused: DropboxSendState? = null

    suspend fun send(id: PreparedChapterId, voice: PreparedVoiceSettings): DropboxSendState =
        gate.withLock { sendOne(id, voice, null) }

    /** At app start, and when the switch is turned on: every complete chapter, in the order it was prepared. */
    suspend fun sendEverythingPrepared() = gate.withLock {
        if (!settings.sendEnabled) return@withLock
        val listings = mutableMapOf<String, DropboxPreparedFolder>()
        for (chapter in store.completeChapters()) {
            val state = sendOne(chapter.id, chapter.settings, listings)
            // The same answer would come back for every other chapter.
            if (state == DropboxSendState.PausedFull || state == DropboxSendState.PausedNeedsWrite || state == DropboxSendState.NotConnected) break
        }
    }

    /** A chapter deleted on this device: what this queue left in the outbox goes, and it is no longer "sent". Dropbox is never touched. */
    fun forgetChapter(id: PreparedChapterId) {
        // Whatever voice it was sent with: the chapter's path prefix names every variant.
        val prefix = "dropbox_${id.bookId}_${archive.chapterPathPrefix(id.chapterHref)}".replace('/', '_')
        forgetMatching({ it == id }) { it.startsWith(prefix) }
        outbox.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.forEach { it.deleteQuietly() }
    }

    /** A whole book's prepared audio deleted. */
    fun forgetBook(bookId: String) = forgetMatching({ it.bookId == bookId }) { it.startsWith("dropbox_${bookId}_tts-prepared_") }

    /** All prepared audio deleted. */
    fun forgetAll() = forgetMatching({ true }) { true }

    /** What this chapter's row says about its send; null when sharing is off or nothing is known. */
    fun lineOf(id: PreparedChapterId, voice: PreparedVoiceSettings, account: String?): DropboxSendLine? =
        if (!settings.sendEnabled) null else kotlinx.atomicfu.locks.synchronized(linesLock) {
            lines[id to voice] ?: DropboxSendLine.Sent.takeIf { account?.let { who -> sentKeys().contains(entry(who, id, voice)) } == true }
        }

    // shortcut: one small text file of keys read whole; fine for hundreds of chapters, move to the database past thousands.
    private var sent: MutableSet<String>? = null
    private fun sentKey(id: PreparedChapterId, voice: PreparedVoiceSettings) = outboxFile(id, voice).name

    /** One line of the file: the Dropbox account, then the outbox name. An older line without an account never matches. */
    private fun entry(account: String, id: PreparedChapterId, voice: PreparedVoiceSettings) = "$account|${sentKey(id, voice)}"

    /** Call with [linesLock] held. */
    private fun sentKeys(): MutableSet<String> = sent ?: run {
        val file = sentFile
        val read = if (file == null) emptyList() else runCatching { systemFileSystem.read(file) { readUtf8() }.lines().filter { it.isNotEmpty() } }.getOrDefault(emptyList())
        read.toMutableSet().also { sent = it }
    }

    private suspend fun currentAccount(): String? = try {
        accountNow()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Records the send under the account it started with. Never under an account that took over meanwhile: where the files went is unknown, and the next sweep sends again. */
    private suspend fun markSent(id: PreparedChapterId, voice: PreparedVoiceSettings, startedWith: String?) {
        if (startedWith == null) { onError("sent without account"); return }
        if (currentAccount() != startedWith) { onError("account changed while sending"); return }
        change { it.add(entry(startedWith, id, voice)) }
    }

    private fun forgetMatching(chapter: (PreparedChapterId) -> Boolean, nameMatches: (String) -> Boolean) {
        kotlinx.atomicfu.locks.synchronized(linesLock) { lines.keys.removeAll { chapter(it.first) } }
        change { keys -> keys.removeAll { nameMatches(it.substringAfter('|')) } }
    }

    /** Applies [edit] to the remembered entries and writes the file whole (temp file, then rename); a failed write is logged and memory goes back, so it never disagrees with the disk. */
    private fun change(edit: (MutableSet<String>) -> Boolean) = kotlinx.atomicfu.locks.synchronized(linesLock) {
        val keys = sentKeys()
        val before = keys.toSet()
        if (!edit(keys)) return@synchronized
        val file = sentFile ?: return@synchronized
        val temp = file.parent!! / (file.name + ".tmp")
        try {
            systemFileSystem.write(temp) { writeUtf8(keys.joinToString("\n")) }
            systemFileSystem.atomicMove(temp, file)
        } catch (error: Exception) {
            runCatching { systemFileSystem.delete(temp) }
            keys.clear(); keys.addAll(before)
            onError("sent file ${error::class.simpleName}")
        }
        Unit
    }

    private val lines = mutableMapOf<Pair<PreparedChapterId, PreparedVoiceSettings>, DropboxSendLine>()
    private val linesLock = kotlinx.atomicfu.locks.SynchronizedObject()
    private fun setLine(id: PreparedChapterId, voice: PreparedVoiceSettings, line: DropboxSendLine?) = kotlinx.atomicfu.locks.synchronized(linesLock) {
        if (line == null) lines.remove(id to voice) else lines[id to voice] = line
        Unit
    }

    /** The user fixed the cause (made room, allowed writing again). */
    fun resume() {
        paused = null
    }

    private suspend fun sendOne(
        id: PreparedChapterId,
        voice: PreparedVoiceSettings,
        listings: MutableMap<String, DropboxPreparedFolder>?,
    ): DropboxSendState {
        setLine(id, voice, DropboxSendLine.Sending)
        val who = currentAccount()
        var state: DropboxSendState? = null
        try {
            state = attempt(id, voice, listings).also(onResult)
            if (state == DropboxSendState.Sent || state == DropboxSendState.AlreadyInDropbox) markSent(id, voice, who)
            return state
        } finally {
            setLine(
                id, voice,
                when (state) {
                    DropboxSendState.Sent, DropboxSendState.AlreadyInDropbox -> DropboxSendLine.Sent
                    DropboxSendState.WaitingForWifi -> DropboxSendLine.WaitsForWifi
                    DropboxSendState.PausedFull -> DropboxSendLine.Full
                    else -> null
                },
            )
            onChanged()
        }
    }

    private suspend fun attempt(
        id: PreparedChapterId,
        voice: PreparedVoiceSettings,
        listings: MutableMap<String, DropboxPreparedFolder>?,
    ): DropboxSendState {
        if (!settings.sendEnabled) return DropboxSendState.SwitchOff
        if (store.state(id, voice) !is PreparedChapterState.Ready) return DropboxSendState.NotComplete
        paused?.let { return it }
        if (!network.onUnmeteredNetwork() && !settings.mobileDataAllowed) return DropboxSendState.WaitingForWifi
        val destination = outboxFile(id, voice)
        try {
            val facts = books.facts(id) ?: return DropboxSendState.NotApplicable
            val textHash = facts.chapterTextHash(id.chapterHref) ?: return DropboxSendState.NotApplicable
            when (val packed = archive.pack(store.chapterDirectory(id), destination, forDropbox = true)) {
                is PreparedArchiveResult.Packed -> Unit
                is PreparedArchiveResult.Rejected -> {
                    if (packed.reason == PreparedArchiveRejection.CHAPTER_INCOMPLETE) return DropboxSendState.NotComplete
                    onError("pack ${packed.reason}")
                    return DropboxSendState.Failed
                }
                is PreparedArchiveResult.Installed -> return DropboxSendState.Failed
            }
            val keys = store.playableChapter(id)?.sentences?.map { it.key } ?: return DropboxSendState.NotComplete
            val bytes = systemFileSystem.read(destination) { readByteArray() }
            val sha = bytes.toByteString().sha256().hex()
            val chapterHash = archive.chapterHash(id.chapterHref)
            val settingsHash = archive.settingsHash(voice)
            val archivePath = DropboxPreparedLayout.archivePath(facts.bookKey, chapterHash, settingsHash)
            val sidecarPath = DropboxPreparedLayout.sidecarPath(facts.bookKey, chapterHash, settingsHash)
            val folder = DropboxPreparedLayout.bookFolder(facts.bookKey)

            val listed = listings?.get(folder) ?: sink.list(folder).also { listings?.put(folder, it) }
            val files = when (listed) {
                DropboxPreparedFolder.Absent -> emptyMap()
                // Not guessing "absent" from a failure: a listing that failed sends nothing.
                DropboxPreparedFolder.Unavailable -> { listings?.remove(folder); return DropboxSendState.Retry }
                DropboxPreparedFolder.NotConnected -> { listings?.remove(folder); return DropboxSendState.NotConnected }
                is DropboxPreparedFolder.Found -> listed.files.associateBy { it.path.lowercase() }
            }

            val sidecar = DropboxPreparedSidecar(
                formatVersion = DROPBOX_SIDECAR_VERSION,
                chapterTextHash = textHash,
                settings = voice,
                voice = facts.voiceName(voice),
                size = bytes.size.toLong(),
                sha256 = sha,
                archiveContentHash = dropboxContentHash(bytes),
                sentenceKeysHash = sentenceKeysHash(keys),
            )
            if (alreadyThere(files, archivePath, sidecarPath, sidecar, dropboxContentHash(bytes))) return DropboxSendState.AlreadyInDropbox

            // The folder is about to change, so a cached listing of it is stale.
            listings?.remove(folder)
            // An old sidecar must never sit beside a new archive: if the upload stops in between, the chapter is simply not offered.
            if (sidecarPath.lowercase() in files) failure(sink.delete(sidecarPath))?.let { return it }
            failure(sink.put(archivePath, bytes))?.let { return it }
            // Turned off meanwhile: stop here, so the archive alone stays (it is never offered without its sidecar).
            if (!settings.sendEnabled) return DropboxSendState.SwitchOff
            // The upload can take minutes: the network rule is asked again, as for the switch.
            if (!network.onUnmeteredNetwork() && !settings.mobileDataAllowed) return DropboxSendState.WaitingForWifi
            // Last: only now does a receiver's discovery see the chapter.
            failure(sink.put(sidecarPath, sidecar.encode()))?.let { return it }
            onChanged()
            return DropboxSendState.Sent
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onError(error::class.simpleName.orEmpty())
            return DropboxSendState.Failed
        } finally {
            destination.deleteQuietly()
        }
    }

    private suspend fun alreadyThere(
        files: Map<String, DropboxListedFile>,
        archivePath: String,
        sidecarPath: String,
        ours: DropboxPreparedSidecar,
        ourContentHash: String,
    ): Boolean {
        val theirArchive = files[archivePath.lowercase()] ?: return false
        val theirSidecar = files[sidecarPath.lowercase()] ?: return false
        val read = sink.readSidecar(theirSidecar.path) as? DropboxSidecarRead.Read ?: return false
        val theirs = DropboxPreparedSidecar.decode(read.bytes) ?: return false
        // Same text and settings, whoever made it: TTS bytes differ per device, and two devices must not overwrite each other forever.
        if (theirs.chapterTextHash != ours.chapterTextHash || theirs.settings != ours.settings) return false
        // Same text can still be keyed differently by another Parrot version: that is different audio for our version, so replace it.
        if (theirs.sentenceKeysHash == null || theirs.sentenceKeysHash != ours.sentenceKeysHash) return false
        if (theirArchive.size != theirs.size || theirArchive.contentHash == null) return false
        // Intact = the archive in Dropbox hashes to what its own uploader recorded. A version 1 sidecar recorded none: only our own bytes can vouch for it.
        val recorded = theirs.archiveContentHash ?: ourContentHash.takeIf { theirs.sha256 == ours.sha256 }
        return recorded != null && theirArchive.contentHash == recorded
    }

    /** Null when the write went through; otherwise the state to report, with sending paused where the same answer would repeat. */
    private fun failure(result: DropboxPutResult): DropboxSendState? = when (result) {
        DropboxPutResult.Ok -> null
        DropboxPutResult.Full -> DropboxSendState.PausedFull.also { paused = it; onChanged() }
        DropboxPutResult.NeedsWrite -> DropboxSendState.PausedNeedsWrite.also { paused = it; onChanged() }
        DropboxPutResult.NotConnected -> DropboxSendState.NotConnected
        DropboxPutResult.Unavailable -> DropboxSendState.Retry
        DropboxPutResult.TooLarge, DropboxPutResult.Refused -> DropboxSendState.Failed
    }

    /** `dropbox_` first, so it never collides with the Parrot Cloud queue's files in the same directory. */
    private fun outboxFile(id: PreparedChapterId, voice: PreparedVoiceSettings): Path =
        outbox / "dropbox_${id.bookId}_${archive.relativePath(id.chapterHref, voice)}".replace('/', '_')
}

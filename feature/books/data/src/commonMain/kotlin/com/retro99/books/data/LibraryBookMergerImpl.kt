package com.retro99.books.data

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.data.source.LibraryImportLock
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.sync.domain.LibraryBookMerger
import com.retro99.user.api.UserRegistry
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [LibraryBookMerger::class])
class LibraryBookMergerImpl(
    @Provided private val mergeDatabase: LibraryBookMergeDatabase,
    @Provided private val fileStore: BookFileTransferFileStore,
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    // No default value: Koin leaves a defaulted parameter out and uses the default (found on Parrot_A, fix-batch-a D1).
    @Provided private val preparedAudio: Lazy<PreparedAudioStorage>,
) : LibraryBookMerger {

    /** Takes the importer's lock like the rename does (QA-BUG-0556), so no import is between its lookup and its write meanwhile. */
    override suspend fun merge(fromId: String, intoId: String) {
        LibraryImportLock.mutex.withLock {
            resumeLocked()
            val move = PendingMove(fromId, intoId, userRegistry.getActiveProfileIdOrDefault())
            val redundantPaths = committing(move) { mergeDatabase.mergeLibraryBook(fromId = fromId, intoId = intoId) }
            moveAfterCommit(move)
            redundantPaths.forEach { path -> fileStore.delete(path) }
        }
    }

    /** The book gets a new id: its rows and settings follow it, and [firstUpsert] pushes it as a new book. The caller holds [LibraryImportLock]. */
    suspend fun rename(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry) {
        resumeLocked()
        val move = PendingMove(fromId, intoId, userRegistry.getActiveProfileIdOrDefault())
        val redundantPaths = committing(move) {
            mergeDatabase.renameLibraryBook(fromId = fromId, intoId = intoId, firstUpsert = firstUpsert)
        }
        moveAfterCommit(move)
        redundantPaths.forEach { path -> fileStore.delete(path) }
    }

    /**
     * Finishes the settings moves a process that died after a database commit left behind (QA-BUG-0874). Called once the
     * profile is open at app start, and before every merge or rename.
     */
    suspend fun resumePendingMoves() {
        LibraryImportLock.mutex.withLock { resumeLocked() }
    }

    /**
     * A move is written down before its commit. A record whose old book row is gone was committed: its settings move now
     * (they move again harmlessly if they already had). A record whose old row is still there was not: it is dropped.
     * Records of other profiles wait for them. The caller holds [LibraryImportLock].
     */
    private suspend fun resumeLocked() {
        val profileId = userRegistry.getActiveProfileIdOrDefault()
        pendingMoves().filter { move -> move.profileId == profileId }.forEach { move ->
            try {
                if (mergeDatabase.libraryBookExists(move.fromId)) forget(move) else moveAfterCommit(move)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.withTag("LibraryBookMerger").w(error) { "Pending move of ${move.fromId} to ${move.intoId} not finished" }
            }
        }
    }

    /** Records [move], runs [commit], and drops the record again when the commit failed and left the old book in place. */
    private suspend fun <T> committing(move: PendingMove, commit: suspend () -> T): T {
        remember(move)
        try {
            return commit()
        } catch (error: Throwable) {
            // A commit that failed (or was cancelled) may still have gone through: only a book whose old row is there is certain not to have.
            withContext(NonCancellable) {
                runCatching { if (mergeDatabase.libraryBookExists(move.fromId)) forget(move) }
            }
            throw error
        }
    }

    private fun pendingMoves(): List<PendingMove> =
        preferences.getStringOrNull(PreferencesKey.PendingBookSettingsMoves).orEmpty().lines().mapNotNull { line ->
            line.split('\t').takeIf { parts -> parts.size == 3 }?.let { parts -> PendingMove(parts[0], parts[1], parts[2]) }
        }

    private fun writePendingMoves(moves: List<PendingMove>, durably: Boolean = false) {
        if (moves.isEmpty()) {
            preferences.remove(PreferencesKey.PendingBookSettingsMoves)
        } else {
            val text = moves.joinToString("\n") { move -> "${move.fromId}\t${move.intoId}\t${move.profileId}" }
            if (durably) preferences.putStringDurably(PreferencesKey.PendingBookSettingsMoves, text)
            else preferences.putString(PreferencesKey.PendingBookSettingsMoves, text)
        }
    }

    // On storage before the commit: a power loss after the commit must still find the record (a late forget only repeats a harmless move).
    // Off the caller's thread: the commit does Keystore crypto and disk I/O, and merge and rename can be called from the main thread.
    private suspend fun remember(move: PendingMove) =
        withContext(Dispatchers.IO) { writePendingMoves((pendingMoves() + move).distinct(), durably = true) }

    private fun forget(move: PendingMove) = writePendingMoves(pendingMoves() - move)

    /**
     * Settings and prepared audio follow the book only once the database commit has succeeded: a commit that fails leaves
     * the book with its old id, and its settings and audio must still be there (and a merge must not drop the from-book's own values).
     * The commit is done by now, so a failed move is logged and never fails the rename; a failed settings move keeps its record
     * so the next start tries again. Cancellation is never swallowed.
     */
    private suspend fun moveAfterCommit(move: PendingMove) {
        val settingsMoved = try {
            moveBookSettings(move)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.withTag("LibraryBookMerger").w(error) { "Settings of ${move.fromId} were not moved to ${move.intoId}" }
            false
        }
        movePreparedAudio(fromId = move.fromId, intoId = move.intoId)
        if (settingsMoved) forget(move)
    }

    /** QA-BUG-0558: prepared read-aloud audio is a cache (and journals its own rename), so a failed move is logged and never blocks the rename. */
    private suspend fun movePreparedAudio(fromId: String, intoId: String) {
        try {
            preparedAudio.value.renameBook(fromId, intoId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.withTag("LibraryBookMerger").w(error) { "Prepared audio of $fromId was not moved to $intoId" }
        }
    }

    private fun moveBookSettings(move: PendingMove) {
        moveCurrentlyReading(fromId = move.fromId, intoId = move.intoId, profileId = move.profileId)
        moveLinkedResumeDismissals(fromId = move.fromId, intoId = move.intoId, profileId = move.profileId)
        BookPreferencesMover.move(preferences, move.fromId, move.intoId, move.profileId)
    }

    private data class PendingMove(val fromId: String, val intoId: String, val profileId: String)

    /**
     * "Stay here" answers to the linked resume prompt are stored by the reader as
     * `<targetKey>|<sourceKey>|<observedAt>` strings; entries naming the merged book move.
     */
    private fun moveLinkedResumeDismissals(fromId: String, intoId: String, profileId: String) {
        val key = PreferencesKey.UserScoped(
            userId = profileId,
            key = PreferencesKey.DismissedLinkedResume.name,
        )
        val stored = preferences.getObject<List<String>>(key) ?: return
        val moved = renameDismissedCopy(
            entries = stored,
            fromKey = "library:$fromId",
            intoKey = "library:$intoId",
        )
        if (moved != stored) preferences.putObject(key, moved)
    }

    /** "Continue reading" is stored as JSON owned by the reader; only its book id moves. */
    private fun moveCurrentlyReading(fromId: String, intoId: String, profileId: String) {
        val key = PreferencesKey.UserScoped(
            userId = profileId,
            key = PreferencesKey.CurrentlyReading.name,
        )
        val stored = preferences.getStringOrNull(key) ?: return
        val currentlyReading = runCatching { Json.parseToJsonElement(stored).jsonObject }
            .getOrNull()
            ?: return
        val serverId = currentlyReading["serverId"]?.jsonPrimitive?.contentOrNull
        val bookUuid = currentlyReading["bookUuid"]?.jsonPrimitive?.contentOrNull
        if (serverId != LOCAL_SERVER_ID || bookUuid != fromId) return
        val moved = JsonObject(currentlyReading + ("bookUuid" to JsonPrimitive(intoId)))
        preferences.putString(key, moved.toString())
    }
}

/** [entries] with the target or source copy [fromKey] renamed to [intoKey]. */
internal fun renameDismissedCopy(
    entries: List<String>,
    fromKey: String,
    intoKey: String,
): List<String> = entries.map { entry ->
    val parts = entry.split('|')
    if (parts.size < 3) return@map entry
    val target = if (parts[0] == fromKey) intoKey else parts[0]
    val source = if (parts[1] == fromKey) intoKey else parts[1]
    (listOf(target, source) + parts.drop(2)).joinToString("|")
}.distinct()

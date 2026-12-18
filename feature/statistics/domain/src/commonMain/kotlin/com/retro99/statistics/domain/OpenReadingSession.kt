package com.retro99.statistics.domain

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.usecase.SaveReadingSessionUseCase
import com.retro99.user.api.UserRegistry
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The readers' sessions while they are open. A reader saves its session when it closes; a page
 * reloaded or closed on the web and an app killed in the background never get there. So at each
 * checkpoint (page hidden, app in the background) each open reader's session so far is kept, under
 * its own id and the profile it was opened in, and a later start saves the ones that were left.
 * An entry is the whole session so far, replaced at each checkpoint, and removed only once its
 * row is saved: a session is saved once, and a failed write leaves it for the next try.
 * shortcut: the row and the entry's removal are two stores, so a kill between them saves it twice; a
 * row id carried in the entry would close that if double sessions are ever seen.
 *
 * Not a database row: a saved row is sent to Parrot Cloud once, under an id made from its end
 * and duration, so a row updated later would never reach the other devices.
 */
@Single
class OpenReadingSession(
    @Provided private val preferences: Preferences,
    private val saveReadingSession: SaveReadingSessionUseCase,
    @Provided private val users: UserRegistry,
) {
    private class Open(val profileId: String, val sessionSoFar: () -> ReadingSessionDomainModel?)

    /** The readers open in this process, by entry id: their entries are theirs, not left. */
    private val openReaders = mutableMapOf<String, Open>()

    // Each read-change-write of the kept list, from any thread; a closing page cannot wait on a coroutine.
    private val keptLock = SynchronizedObject()

    // One row write at a time: a left entry is never saved by two callers at once.
    private val saving = Mutex()

    /** Saves every session that an earlier page, process or closed reader left, in the active profile. */
    suspend fun saveLeft() = saving.withLock {
        val active = users.getActiveProfileIdOrDefault()
        // A malformed value is dropped here (edit reads it as no entries).
        val left = synchronized(keptLock) { edit { it }.filter { it.id !in openReaders && it.profileId == active } }
        for (entry in left) {
            val session = entry.session.toModel()
            // An entry that cannot be read back as a session can never be saved.
            if (session == null) forget(entry.id) else saveReadingSession(session).onSuccess { forget(entry.id) }
        }
    }

    /** An opening reader tells how to build its session so far, and gets the id of its entry. */
    @OptIn(ExperimentalUuidApi::class)
    fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String = synchronized(keptLock) {
        Uuid.random().toString().also { id -> openReaders[id] = Open(users.getActiveProfileIdOrDefault(), sessionSoFar) }
    }

    /** Keeps each open reader's session so far, at once: a closing page cannot wait. */
    fun checkpoint() = synchronized(keptLock) {
        // A store that refuses the write must not stop the page from leaving.
        runCatching {
            edit { kept ->
                openReaders.entries.fold(kept) { entries, (id, reader) ->
                    val session = reader.sessionSoFar() ?: return@fold entries
                    entries.with(KeptEntry(id, reader.profileId, KeptSession.of(session)))
                }
            }
        }
        Unit
    }

    /**
     * The reader closes: [session] is its final session, or null when there is none to save. It
     * is kept at once, then saved, and its entry goes only when the row is saved; on a failed
     * write it stays for the next saveLeft. Call it without a wait before its first suspension.
     */
    suspend fun close(id: String, session: ReadingSessionDomainModel?): CompletableResult {
        val profileId = synchronized(keptLock) {
            val profileId = openReaders.remove(id)?.profileId ?: users.getActiveProfileIdOrDefault()
            if (session == null) {
                runCatching { edit { it.without(id) } }
                return@synchronized null
            }
            // Still its own until the write is done, so saveLeft does not save it as well.
            openReaders[id] = Open(profileId) { session }
            runCatching { edit { it.with(KeptEntry(id, profileId, KeptSession.of(session))) } }
            profileId
        }
        if (profileId == null || session == null) return Ok(Unit)
        // The row would go into the active profile's database: one opened in another waits for saveLeft there.
        if (profileId != users.getActiveProfileIdOrDefault()) {
            synchronized(keptLock) { openReaders.remove(id) }
            return Ok(Unit)
        }
        return saving.withLock {
            try {
                saveReadingSession(session).onSuccess { forget(id) }
            } finally {
                synchronized(keptLock) { openReaders.remove(id) }
            }
        }
    }

    private fun forget(id: String) = synchronized(keptLock) { runCatching { edit { it.without(id) } } }

    /** Replaces the kept list with [change] of it; call inside [keptLock]. */
    private inline fun edit(change: (List<KeptEntry>) -> List<KeptEntry>): List<KeptEntry> {
        val kept = preferences.getObject<List<KeptEntry>>(PreferencesKey.OpenReadingSession).orEmpty()
        // shortcut: at most MAX_KEPT entries, the oldest dropped; raise it if sessions are ever lost to it.
        val next = change(kept).sortedBy { it.session.endTime }.takeLast(MAX_KEPT)
        if (next.isEmpty()) preferences.remove(PreferencesKey.OpenReadingSession)
        else preferences.putObject(PreferencesKey.OpenReadingSession, next)
        return next
    }

    private fun List<KeptEntry>.without(id: String) = filterNot { it.id == id }
    private fun List<KeptEntry>.with(entry: KeptEntry) = without(entry.id) + entry

    private companion object {
        const val MAX_KEPT = 20
    }
}

@Serializable
private data class KeptEntry(val id: String, val profileId: String, val session: KeptSession)

@Serializable
private data class KeptSession(
    val bookUuid: String,
    val bookTitle: String,
    val bookType: String,
    val startTime: Long,
    val endTime: Long,
    val durationMs: Long,
    val pagesRead: Int? = null,
    val endProgression: Double? = null,
    val readingSpeedWpm: Int? = null,
    val recapSessionId: String? = null,
) {
    fun toModel(): ReadingSessionDomainModel? = ReadingSessionDomainModel(
        id = 0,
        bookUuid = bookUuid,
        bookTitle = bookTitle,
        bookType = BookType.entries.firstOrNull { it.name == bookType } ?: return null,
        startTime = startTime,
        endTime = endTime,
        durationMs = durationMs,
        pagesRead = pagesRead,
        startProgression = null,
        endProgression = endProgression,
        readingSpeedWpm = readingSpeedWpm,
        recapSessionId = recapSessionId,
    )

    companion object {
        fun of(session: ReadingSessionDomainModel) = KeptSession(
            bookUuid = session.bookUuid,
            bookTitle = session.bookTitle,
            bookType = session.bookType.name,
            startTime = session.startTime,
            endTime = session.endTime,
            durationMs = session.durationMs,
            pagesRead = session.pagesRead,
            endProgression = session.endProgression,
            readingSpeedWpm = session.readingSpeedWpm,
            recapSessionId = session.recapSessionId,
        )
    }
}

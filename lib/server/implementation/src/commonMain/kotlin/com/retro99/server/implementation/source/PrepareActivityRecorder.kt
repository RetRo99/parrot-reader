package com.retro99.server.implementation.source

import co.touchlab.kermit.Logger
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.tts.ListeningActivityRecorder
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.PrepareActivityEntry
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.prepareDeviceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Keeps this device's activity row per book (docs/prepare-smart-plan.md, "Where activity comes
 * from"). Library books also go to the outbox, coalesced: a new write only when a chapter is
 * entered, listening first appears, or 15 minutes passed since the last one. The outbox entry
 * carries only the key; Parrot Cloud sync sends the row as it is at send time.
 */
@Single(binds = [PrepareActivityRecorder::class, ListeningActivityRecorder::class])
class PrepareActivityRecorder(
    @Provided private val activity: PrepareActivityDatabase,
    @Provided private val outbox: SyncOutboxDatabase,
    @Provided private val identity: InstallationDeviceIdentity,
) : ListeningActivityRecorder {
    private val mutex = Mutex()
    private val lastQueuedAt = mutableMapOf<Pair<String, String>, Long>()

    suspend fun recordReading(bookId: String, serverId: String, chapterHref: String, advance: ReadingAdvance, atMs: Long) =
        record(bookId, serverId, chapterHref, atMs, mayEnter = advance == ReadingAdvance.EnteredChapter, heard = null)

    override suspend fun recordListening(completion: TtsDeviceVoiceSentenceCompletion) = record(
        bookId = completion.bookId,
        serverId = completion.serverId.orEmpty(),
        chapterHref = completion.chapterHref,
        atMs = completion.completedAtMs,
        mayEnter = true,
        heard = completion,
    )

    private suspend fun record(
        bookId: String,
        serverId: String,
        chapterHref: String,
        atMs: Long,
        mayEnter: Boolean,
        heard: TtsDeviceVoiceSentenceCompletion?,
    ) {
        val href = chapterHref.normalizedHref()
        if (bookId.isBlank() || href.isBlank()) return
        try {
            val deviceKind = identity.prepareDeviceKind() ?: return
            val deviceId = identity.getOrCreate().id
            mutex.withLock {
                val old = activity.get(deviceId, bookId, serverId)
                // Reading says itself when it entered a file; listening needs a file heard before.
                val enters = mayEnter && (old != null || heard == null) && href != old?.chapterHref &&
                    old?.entered.orEmpty().none { it.chapterHref == href }
                val entered = (old?.entered.orEmpty() + listOfNotNull(PrepareActivityEntry(href, atMs).takeIf { enters }))
                    .filter { it.enteredAtMs >= atMs - ENTRY_WINDOW_MS }
                    .takeLast(MAX_ENTRIES)
                activity.upsert(
                    PrepareActivityEntity(
                        deviceId = deviceId,
                        bookId = bookId,
                        serverId = serverId,
                        chapterHref = href,
                        lastActiveAtMs = maxOf(atMs, old?.lastActiveAtMs ?: atMs),
                        lastListenedAtMs = heard?.completedAtMs ?: old?.lastListenedAtMs,
                        deviceKind = deviceKind,
                        voiceKind = heard?.voiceKind ?: old?.voiceKind,
                        voiceId = if (heard != null) heard.voiceId else old?.voiceId,
                        modelVersion = if (heard != null) heard.modelVersion else old?.modelVersion,
                        rateHundredths = heard?.rateHundredths ?: old?.rateHundredths,
                        pitchHundredths = heard?.pitchHundredths ?: old?.pitchHundredths,
                        entered = entered,
                        remoteRevision = old?.remoteRevision,
                    ),
                )
                if (enters) Logger.withTag("PrepareActivity").i { "entry $href listened=${heard != null}" }
                val key = bookId to serverId
                val firstListening = heard != null && old?.lastListenedAtMs == null
                val due = lastQueuedAt[key]?.let { atMs - it > COALESCE_MS } ?: true
                if (serverId == LOCAL_SERVER_ID && (old == null || enters || firstListening || due)) {
                    val entityId = "$deviceId:$bookId"
                    outbox.coalesce(
                        SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY,
                        entityId,
                        SyncOutboxEntry.new(
                            entityType = SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY,
                            entityId = entityId,
                            operation = SyncOutboxEntry.OPERATION_UPSERT,
                            payload = "{}",
                        ),
                    )
                    lastQueuedAt[key] = atMs
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Activity only steers preparing; a lost write must never cost a reading place or a sentence.
        }
    }

    private companion object {
        const val COALESCE_MS = 15 * 60_000L
        const val ENTRY_WINDOW_MS = 7 * 24 * 60 * 60_000L
        const val MAX_ENTRIES = 24
    }
}

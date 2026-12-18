package com.retro99.database.api.pen

/**
 * `remoteRevision` of a stroke Parrot Cloud refused only because the account is over its storage cap (QA-BUG-1063): like a refusal for
 * good it stays on this phone and is counted, but the first pen sync of the next app launch queues it once more ([PenStrokeSyncDatabase.requeueCapRefused]).
 */
const val PEN_STROKE_CAP_REFUSED = -2L

/**
 * The sync side of pen strokes (docs/sync-pen-strokes-plan.md). A stroke never changes and a delete beats
 * every upload of its id, so nothing here compares times. Only strokes of library books sync; their book
 * key is `library:<book id>` ([PenStrokeOutbox.bookKey]).
 */
interface PenStrokeSyncDatabase {
    /**
     * Ids of strokes Parrot Cloud has never had: `remoteRevision` null, the book a live library book,
     * nothing queued for the stroke. At most [limit].
     */
    suspend fun unsyncedIds(limit: Int): List<String>

    suspend fun get(id: String): PenStrokeEntity?

    /**
     * Called each pass with the account about to sync. The ink on a phone belongs to one account, the first that
     * synced it. For another account every stroke here (synced or not) becomes local-only
     * ([PenStrokeEntity.remoteRevision] -1) and the queued pen entries go, so one account's ink never uploads to another.
     */
    suspend fun adoptAccount(cloudUserId: String)

    /**
     * The synced account was deleted: the owner marker goes, every stroke becomes local-only ([PenStrokeEntity.remoteRevision] -1)
     * and the queued pen entries are dropped, so the deleted account's ink stays on the phone but never uploads to the next account.
     */
    suspend fun releaseInk()

    /**
     * Strokes of library books that stay only on this phone, and the user is told: refused for good (`remoteRevision` 0), left by
     * another account (-1) or refused at the storage cap ([PEN_STROKE_CAP_REFUSED]).
     */
    suspend fun refusedCount(): Int

    /** Strokes refused at the storage cap become unsynced again, to be queued once. Called once per app launch, by the first pen sync. */
    suspend fun requeueCapRefused()

    /** Parrot Cloud has the stroke at [revision] (0: it refused it for good, so passes stop sending it). */
    suspend fun markSynced(id: String, revision: Long)

    /**
     * A stroke pulled from Parrot Cloud. Kept out: a stroke this phone already has (only its revision is
     * recorded), one this phone erased and has a delete queued for, and one on a book Parrot Cloud
     * deleted account-wide.
     */
    suspend fun applyRemote(stroke: PenStrokeEntity, revision: Long)

    /** A delete pulled from Parrot Cloud (or its answer to an upload): the row goes, nothing is queued. */
    suspend fun applyRemoteDelete(id: String)
}

/** What a pen stroke's outbox entries say. Upserts carry only the id: the payload is built from the row when it is pushed. */
object PenStrokeOutbox {
    fun bookKey(bookUuid: String): String = "library:$bookUuid"

    fun upsertPayload(strokeId: String): String = """{"stroke_id":${jsonString(strokeId)}}"""

    fun deletePayload(strokeId: String, bookUuid: String): String =
        """{"stroke_id":${jsonString(strokeId)},"book_key":${jsonString(bookKey(bookUuid))}}"""

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                else -> if (c < ' ') append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c)
            }
        }
        append('"')
    }
}

package com.retro99.database.api.sync

import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class SyncOutboxEntry(
    val mutationId: String,
    val cloudUserId: String?,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payload: String,
    val baseRevision: Long?,
    val createdAt: String,
    val attemptCount: Int,
    val nextAttemptAt: String?,
    val lastError: String?,
    val localGeneration: Long = 0L,
    val state: String = STATE_PENDING,
) {
    /**
     * Whether this preserved row is still to be put back in the queue (SyncOutbox.sq `reopenPreservedNonProgressConflicts`): a kind
     * the server settles on a resend, with reopens left. It says nothing about timing: the reopen waits [REOPEN_SPACING] after the
     * last one ([reopenDueAt]). A book's upload that is preserved but will be reopened is still retrying, not refused for good.
     * The query reopens by kind and count whatever the `last_error` (a hash taken, a revival or repair that kept failing), except a parked row ([isParked]).
     * `local_generation` counts the reopens of these kinds (it means a reading place's version for no other kind): a row
     * reopened [REOPEN_LIMIT] times and refused again is final, and a new change to the entity is a new row that counts from 0.
     * ReadingProgressOutboxTest runs the query against these functions over every kind, count and spacing.
     */
    fun reopensOnNextPass(): Boolean =
        state == STATE_CONFLICT_PRESERVED && entityType in REOPENED_CONFLICT_ENTITY_TYPES && localGeneration < REOPEN_LIMIT && !isParked()

    /** Parked for a book that can never land (SyncBookDependency.kt): not waiting, and not reopened (QA-BUG-1175). */
    fun isParked(): Boolean = lastError == PARKED_BOOK_NEVER_LANDED || lastError == PARKED_BOOK_REFUSED_AFTER_RESEND

    /** A preserved row of a reopened kind that used up its reopens: it stays preserved for good. */
    fun isFinalRefusal(): Boolean =
        state == STATE_CONFLICT_PRESERVED && entityType in REOPENED_CONFLICT_ENTITY_TYPES && localGeneration >= REOPEN_LIMIT

    /**
     * Whether the reopen query puts this row back in the queue at [now]: it has reopens left and was not reopened in the last
     * [REOPEN_SPACING] (`next_attempt_at` is the time of the last reopen, which a refusal does not change). A time more than
     * the spacing ahead of [now] came from a clock since corrected and counts as due.
     */
    fun reopenDueAt(now: Instant): Boolean =
        reopensOnNextPass() && (nextAttemptAt == null || nextAttemptAt <= (now - REOPEN_SPACING).toString() || nextAttemptAt > (now + REOPEN_SPACING).toString())

    /** This row as the reopen query leaves it: pending under a new id, counted, with no attempts, stamped with the time of the reopen. */
    fun reopenedAt(now: Instant, newMutationId: String): SyncOutboxEntry =
        copy(mutationId = newMutationId, state = STATE_PENDING, nextAttemptAt = now.toString(), attemptCount = 0, localGeneration = localGeneration + 1)

    companion object {
        /** `last_error` markers of a change parked for a missing book; SyncOutbox.sq `reopenPreservedNonProgressConflicts` names the same two. */
        const val PARKED_BOOK_NEVER_LANDED = "library_book_never_landed"
        const val PARKED_BOOK_REFUSED_AFTER_RESEND = "library_book_never_landed_after_resend"

        const val ENTITY_TYPE_BOOK_LINK = "book_link"
        const val ENTITY_TYPE_BOOK_LINK_DECISION = "book_link_decision"
        const val ENTITY_TYPE_SAVED_ITEM = "saved_item"

        /** A pen stroke on a PDF page: Parrot Cloud only (push_pen_strokes). */
        const val ENTITY_TYPE_PEN_STROKE = "pen_stroke"
        const val ENTITY_TYPE_LIBRARY_BOOK = "library_book"
        const val ENTITY_TYPE_READER_SETTINGS = "reader_settings"
        const val ENTITY_TYPE_READING_POSITION = "reading_position"

        /**
         * Not a change to send: the memory that a reading place was dropped because its book had not landed
         * (always conflict_preserved). `entity_id` is the book. When the book lands the place on the device is queued once.
         */
        const val ENTITY_TYPE_PARKED_READING_POSITION = "reading_position_parked"
        const val ENTITY_TYPE_READING_SESSION = "reading_session"
        const val ENTITY_TYPE_PREPARE_ACTIVITY = "prepare_activity"
        const val ENTITY_TYPE_USER_SHELF = "user_shelf"
        const val ENTITY_TYPE_USER_SHELF_BOOK = "user_shelf_book"
        const val ENTITY_TYPE_USER_BOOK_TAG = "user_book_tag"
        const val ENTITY_TYPE_USER_SMART_SHELF = "user_smart_shelf"
        const val ENTITY_TYPE_USER_SAVED_ITEM_TAG = "user_saved_item_tag"

        /** Edited book details under a copy key (R6): Parrot Cloud only (push_book_overrides). */
        const val ENTITY_TYPE_BOOK_OVERRIDE = "book_override"

        /** Shelves and tags: Parrot Cloud only (push_shelves_tags). */
        val SHELF_ENTITY_TYPES = setOf(
            ENTITY_TYPE_USER_SHELF,
            ENTITY_TYPE_USER_SHELF_BOOK,
            ENTITY_TYPE_USER_BOOK_TAG,
            ENTITY_TYPE_USER_SMART_SHELF,
            ENTITY_TYPE_USER_SAVED_ITEM_TAG,
        )

        /** The kinds `reopenPreservedNonProgressConflicts` puts back in the queue: the server settles a resend of them. */
        val REOPENED_CONFLICT_ENTITY_TYPES = setOf(ENTITY_TYPE_LIBRARY_BOOK, ENTITY_TYPE_READING_SESSION, ENTITY_TYPE_BOOK_LINK_DECISION)

        /** How many times a preserved row of a reopened kind is put back in the queue before it is final. */
        const val REOPEN_LIMIT = 3

        /** The least time between one reopen of a row and the next. */
        val REOPEN_SPACING = 10.minutes

        const val OPERATION_UPSERT = "upsert"
        const val OPERATION_DELETE = "delete"

        const val STATE_PENDING = "pending"
        const val STATE_DISPATCHED = "dispatched"
        const val STATE_CONFLICT_PRESERVED = "conflict_preserved"

        @OptIn(ExperimentalUuidApi::class)
        fun new(
            entityType: String,
            entityId: String,
            operation: String,
            payload: String,
            baseRevision: Long? = null,
            cloudUserId: String? = null,
            localGeneration: Long = 0L,
        ): SyncOutboxEntry {
            return SyncOutboxEntry(
                mutationId = Uuid.random().toString(),
                cloudUserId = cloudUserId,
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payload = payload,
                baseRevision = baseRevision,
                createdAt = Clock.System.now().toString(),
                attemptCount = 0,
                nextAttemptAt = null,
                lastError = null,
                localGeneration = localGeneration,
            )
        }
    }
}

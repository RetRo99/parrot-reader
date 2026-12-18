package com.retro99.database.api.books

import kotlinx.coroutines.flow.Flow

/** A [progression] another device reached in a copy in local [year], at [reachedAtMillis]. */
data class SyncedReadingEntity(
    val bookUuid: String,
    val year: Int,
    val progression: Double,
    val reachedAtMillis: Long,
)

/**
 * Places other devices reached, as they synced here, for the books goal. Events, not positions:
 * per copy and local year, every reading no other row is both as far and as late as, so the latest
 * reading past any finish line is kept and moving back lowers nothing. Local only; not synced, not a
 * DataClearable.
 */
interface SyncedReadingDatabase {
    fun observeAll(): Flow<List<SyncedReadingEntity>>

    /**
     * Keeps [progression] at [atMillis] for the local year of [atMillis] unless a row that year is as
     * far and as late; the rows it is as far and as late as go.
     */
    suspend fun record(bookUuid: String, progression: Double, atMillis: Long)
}

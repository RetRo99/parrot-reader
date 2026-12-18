package com.retro99.database.api.overrides

import com.retro99.database.api.DataClearable
import kotlinx.coroutines.flow.Flow

/**
 * The details a reader edited for one book (WP6), under the book's edit key (`BookEditKey`: its
 * copy key, R6). Null keeps the book's own value; an empty string clears it. [seriesName] non-null
 * overrides the whole series (name and [seriesNumber]). [updatedAt] is epoch ms.
 */
data class BookOverrideEntity(
    val key: String,
    val title: String? = null,
    val authors: String? = null,
    val seriesName: String? = null,
    val seriesNumber: String? = null,
    val description: String? = null,
    val hasCover: Boolean = false,
    val updatedAt: Long = 0,
)

/** An image the reader picked as a book's cover. */
class OverrideCover(val bytes: ByteArray, val mediaType: String)

/** What a save does to the cover. */
sealed interface CoverChange {
    data object Keep : CoverChange
    data object Remove : CoverChange
    class Set(val cover: OverrideCover) : CoverChange
}

/** One edit as Parrot Cloud has it (R6): the fields, the cover itself, and the time it was made. */
data class BookOverrideSyncRow(
    val override: BookOverrideEntity,
    val cover: OverrideCover?,
) {
    val key: String get() = override.key
    val updatedAt: Long get() = override.updatedAt
}

/**
 * Edited book details, per profile (one database each). Edits under a copy key sync through
 * Parrot Cloud: a save marks the row unsent, a delete queues its own delete in the sync outbox.
 */
interface BookOverridesDatabase : DataClearable {
    fun observeOverrides(): Flow<List<BookOverrideEntity>>

    suspend fun getCover(key: String): OverrideCover?

    /** Writes the text fields of [override] and applies [cover]; a row that overrides nothing goes. */
    suspend fun saveOverride(override: BookOverrideEntity, cover: CoverChange)

    suspend fun deleteOverride(key: String)

    /** Rows Parrot Cloud does not have as they are now. */
    suspend fun getUnsynced(): List<BookOverrideSyncRow>

    /** The row under [key] as it is now, or null when there is none. */
    suspend fun getCurrent(key: String): BookOverrideSyncRow?

    /** Records Parrot Cloud's [revision] for [sent], unless the row changed after [sent] was read. */
    suspend fun markSynced(sent: BookOverrideSyncRow, revision: Long)

    /**
     * Stores (or, when [deleted], removes) a row from Parrot Cloud unless this device's row is newer
     * or already at [revision]. True when it was applied.
     */
    suspend fun applyRemote(row: BookOverrideSyncRow, deleted: Boolean, revision: Long): Boolean
}

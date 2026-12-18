package com.retro99.reader.domain.tts

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * Prepared chapter audio on this device, as the Settings screen sees it. The store itself is
 * Android-only; iPhone gets an implementation that has nothing and deletes nothing.
 */
interface PreparedAudioStorage {

    suspend fun totalBytes(): Long

    suspend fun breakdown(): PreparedAudioStorageBreakdown {
        val total = totalBytes()
        return PreparedAudioStorageBreakdown(total, total, 0)
    }

    fun observeBreakdown(): Flow<PreparedAudioStorageBreakdown> = flow { emit(breakdown()) }

    suspend fun deleteAll()

    /**
     * Deletes everything prepared for one book (design decision 8). Called when a book
     * leaves this device, which the investigation report found left its audio behind until
     * the 1 GiB cap evicted it or the user pressed Delete all.
     *
     * The book id alone, with no server id: see TtsPreparedStore.deleteBook for why
     * asking the caller for one is a trap.
     */
    suspend fun deleteBook(libraryBookId: String) = Unit

    /**
     * QA-BUG-0558: the book gets a new id (the account fingerprint id). Its prepared audio
     * moves to the new id instead of being orphaned and prepared again. Idempotent.
     */
    suspend fun renameBook(fromId: String, intoId: String) = Unit

    /**
     * RA-42: the book is about to leave the device: a preparation of it stops, as a cancel
     * rather than a failure, before its file goes. Its queue rows stay until [deleteBook]
     * takes them once the book has gone, or [resumePreparing] if the delete failed.
     */
    suspend fun stopPreparing(libraryBookId: String) = Unit

    /** RA-42: the delete after [stopPreparing] failed; the book's queued chapters carry on. */
    suspend fun resumePreparing(libraryBookId: String) = Unit

    /** Used where no platform implementation is wired in, such as an older unit test. */
    companion object None : PreparedAudioStorage {
        override suspend fun totalBytes(): Long = 0L
        override suspend fun deleteAll() = Unit
    }
}

data class PreparedAudioStorageBreakdown(
    val totalBytes: Long,
    val manualBytes: Long,
    val automaticBytes: Long,
    val overAutomaticBudget: Boolean = false,
)

/** The media type prepared chapter audio is stored and backed up under. */
const val PREPARED_AUDIO_MEDIA_TYPE = "tts_prepared_audio"

/**
 * Deleting a book from the device always takes its prepared audio with it. Kept as a named
 * function rather than an inline `true` so the rule has one place and one test, beside the
 * conditional rule below it.
 */
fun preparedAudioGoesWithDeletedBook(): Boolean = true

/**
 * Whether removing one of a book's downloads should also delete its prepared audio: only
 * when nothing readable is left on the device.
 *
 * A book kept in two formats stays readable when one goes, and its audio was made from its
 * text, so throwing the audio away would cost the user a long preparation for nothing.
 * Prepared audio's own media type does not count as something readable left behind.
 */
fun preparedAudioGoesWithRemovedDownload(remainingMediaTypes: List<String>): Boolean =
    remainingMediaTypes.none { mediaType ->
        mediaType.isNotBlank() && !mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true)
    }

/**
 * RA-42: every delete of a book from the device goes through here. The book's preparation
 * stops before [delete], and is always let go of afterwards: its audio and rows go when
 * [gone] says the book has left, and its queue carries on in every other case, also when
 * [delete] throws or the caller is cancelled (the user left the screen) mid-way.
 */
suspend fun <T> PreparedAudioStorage.deleteWithPreparationStopped(
    libraryBookId: String,
    gone: (T) -> Boolean,
    delete: suspend () -> T,
): T {
    var bookGone = false
    try {
        stopPreparing(libraryBookId)
        return delete().also { result -> bookGone = gone(result) }
    } finally {
        withContext(NonCancellable) {
            if (bookGone) deleteBook(libraryBookId) else resumePreparing(libraryBookId)
        }
    }
}

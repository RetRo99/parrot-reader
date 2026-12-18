package com.retro99.books.data

import com.retro99.base.book.BookFingerprintId
import com.retro99.books.data.model.LibraryBookJsonCodec
import com.retro99.books.data.source.BookIdOwner
import com.retro99.books.data.source.LibraryImportLock
import co.touchlab.kermit.Logger
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.BookIdReconciler
import com.retro99.sync.domain.BookIdentityRepair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Gives every book the id its file and its owner name (`docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md`, 3.4).
 *
 * A book imported while the profile was signed out has an id in the profile's namespace; once the profile
 * is linked to a Parrot Cloud account its books must carry account ids, so two phones with the same file
 * make one book. A sync pass runs this before it binds queued changes to the account, so nothing is
 * pushed under a profile id, and a rename is a no-op for a book that already has its id.
 *
 * Only a book the server has never seen is renamed: one that has a revision came from, or was pushed to,
 * Parrot Cloud under its own id, and the server decides that book's identity (stage S2 resets such rows).
 * A book with no fingerprint keeps its id.
 */
@Single(binds = [BookIdReconciler::class, BookIdentityRepair::class])
internal class LibraryIdentityReconciler(
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val deviceFilesDatabase: DeviceFilesDatabase,
    @Provided private val bookIdOwner: BookIdOwner,
    @Provided private val merger: LibraryBookMergerImpl,
    private val hashFile: (String) -> String = ::calculateFileContentHash,
) : BookIdReconciler, BookIdentityRepair {

    private val mutex = Mutex()
    private val logger = Logger.withTag("LibraryIdentityReconciler")

    override suspend fun reconcile() {
        mutex.withLock {
            // The import lock for the whole run: no import is between its lookup and its write while a book gets a new id.
            LibraryImportLock.mutex.withLock {
                val failed = mutableListOf<String>()
                var firstFailure: Exception? = null
                libraryBooksDatabase.observeLibraryBooks().first().forEach { book ->
                    try {
                        renameToFingerprintId(book)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        // One book that cannot be renamed must not hold back the rest; it is tried again next pass.
                        logger.w(exception) { "Could not give ${book.libraryBookId} the id its file names" }
                        failed += book.libraryBookId
                        if (firstFailure == null) firstFailure = exception
                    }
                }
                if (failed.isNotEmpty()) throw BookRenameFailedException(failed, firstFailure)
            }
        }
    }

    /**
     * Parrot Cloud rejected the upsert of [libraryBookId] (`BookIdentityRepair`): rename the book to the id its
     * fingerprint names, after taking the fingerprint from its file when the book has none. The rename keeps
     * everything the book has and queues its first upsert under the new id.
     */
    override suspend fun repair(libraryBookId: String, reason: String): Boolean =
        mutex.withLock { LibraryImportLock.mutex.withLock { repairLocked(libraryBookId, reason) } }

    private suspend fun repairLocked(libraryBookId: String, reason: String): Boolean {
        if (reason != BookIdentityRepair.REASON_ID_MISMATCH && reason != BookIdentityRepair.REASON_IDENTITY_REQUIRED) {
            return false
        }
        var book = libraryBooksDatabase.getLibraryBookById(libraryBookId) ?: return false
        if (book.sourceContentHash == null || book.sourceContentHashAlgorithm == null) {
            if (reason != BookIdentityRepair.REASON_IDENTITY_REQUIRED) return false
            // The book's own hash is the original file's (a converted MOBI is stored as another EPUB): keep it,
            // hash nothing. A missing algorithm is the audiobook's when the book has only audio files.
            val fingerprint = book.sourceContentHash?.let { (book.sourceContentHashAlgorithm ?: algorithmOfFiles(libraryBookId)) to it }
                ?: fingerprintOfFile(libraryBookId)
                ?: return false
            book = book.copy(sourceContentHashAlgorithm = fingerprint.first, sourceContentHash = fingerprint.second)
            libraryBooksDatabase.upsertLibraryBook(book)
        }
        return renameToFingerprintId(book)
    }

    private suspend fun algorithmOfFiles(libraryBookId: String): String {
        val files = deviceFilesDatabase.getDeviceFiles(libraryBookId)
        return if (files.none { it.mediaType == EBOOK } && files.isNotEmpty()) AUDIOBOOK_CONTENT_HASH_ALGORITHM else CONTENT_HASH_ALGORITHM
    }

    /** The fingerprint a file on this device already carries, else the hash of its ebook file. Null when there is none. */
    private suspend fun fingerprintOfFile(libraryBookId: String): Pair<String, String>? {
        val files = deviceFilesDatabase.getDeviceFiles(libraryBookId)
        files.firstOrNull { it.contentHash != null && it.contentHashAlgorithm in FINGERPRINT_ALGORITHMS }
            ?.let { return it.contentHashAlgorithm!! to it.contentHash!! }
        val ebook = files.firstOrNull { it.mediaType == EBOOK } ?: return null
        return CONTENT_HASH_ALGORITHM to hashFile(ebook.filePath)
    }

    /** True when the book was renamed (its first upsert is then queued under the new id). */
    private suspend fun renameToFingerprintId(listed: LibraryBookEntity): Boolean {
        // The list was read before the first rename; the book may have been edited, merged or deleted since (QA-BUG-0557).
        val book = libraryBooksDatabase.getLibraryBookById(listed.libraryBookId) ?: return false
        val namespace = bookIdOwner.namespace()
        val algorithm = book.sourceContentHashAlgorithm
        val hash = book.sourceContentHash
        if (hash == null || algorithm == null || algorithm !in FINGERPRINT_ALGORITHMS || book.remoteRevision != null) return false
        val target = BookFingerprintId.bookIdFor(namespace, algorithm, hash)
        if (target == book.libraryBookId) return false
        // The format the cloud row shows: the ebook's kind, none for an audiobook alone.
        val ebook = deviceFilesDatabase.getDeviceFiles(book.libraryBookId).firstOrNull { it.mediaType == EBOOK }
        merger.rename(
            fromId = book.libraryBookId,
            intoId = target,
            firstUpsert = SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                entityId = target,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = LibraryBookJsonCodec.encode(
                    book.copy(libraryBookId = target, remoteRevision = null),
                    format = ebook?.let { it.kind ?: DEFAULT_KIND },
                    revive = false,
                ),
                baseRevision = null,
            ),
        )
        return true
    }

    private companion object {
        val FINGERPRINT_ALGORITHMS = setOf(CONTENT_HASH_ALGORITHM, AUDIOBOOK_CONTENT_HASH_ALGORITHM)
        const val EBOOK = "ebook"
        const val DEFAULT_KIND = "epub"
    }
}

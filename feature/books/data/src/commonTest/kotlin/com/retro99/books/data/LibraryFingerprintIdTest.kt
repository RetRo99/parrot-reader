package com.retro99.books.data

import com.github.michaelbull.result.get
import com.retro99.base.book.BookFingerprintId
import com.retro99.books.data.source.ImportedFileCandidate
import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The id of a book with a file is its file's fingerprint for its owner (docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md,
 * stage S0): the same file is the same book, so a second import of it opens the book already on the shelf.
 */
class LibraryFingerprintIdTest {

    private class Library(owner: FixedBookIdOwner = TestBookIdOwner) {
        val deviceFiles = FakeDeviceFilesDatabase()
        val books = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
        val fileStore = InMemoryFileStore()
        val source = LibraryLocalDataSource(
            libraryBooksDatabase = books,
            deviceFilesDatabase = deviceFiles,
            cloudFilesDatabase = InMemoryCloudFilesDatabase(),
            databaseExecutor = DirectDatabaseExecutor,
            fileStore = fileStore,
            importJournal = FakeLibraryImportJournal(),
            audioTracksDatabase = InMemoryAudioTracks(),
            bookIdOwner = owner,
        )
        private var staged = 0

        /** [hash] is the stored file's; [source] the picked file's when a conversion came between. */
        fun candidate(hash: String, source: String = hash): ImportedFileCandidate {
            val path = "/staging/${staged++}.epub"
            fileStore.files[path] = hash.encodeToByteArray()
            return ImportedFileCandidate(
                stagedPath = path,
                mediaType = "ebook",
                fileSize = hash.length.toLong(),
                contentHash = hash,
                contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
                metadata = testEpubMetadata(title = "Book"),
                sourceContentHash = source,
            )
        }
    }

    @Test
    fun `a new file gets the id its fingerprint names for its owner`() = runTest {
        val library = Library()

        val added = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertTrue(added.isNewBook)
        assertEquals(
            BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), "sha-256-v1", "hash-a"),
            added.libraryBookId,
        )
    }

    @Test
    fun `the same file imported twice is one book that is reported as already there`() = runTest {
        val library = Library()
        val first = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        val second = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertFalse(second.isNewBook)
        assertEquals(first.libraryBookId, second.libraryBookId)
        assertEquals(1, library.books.books.value.size)
    }

    @Test
    fun `the same file in another library is another id`() = runTest {
        val mine = Library(FixedBookIdOwner(BookFingerprintId.accountNamespace("11111111-2222-4333-8444-555555555555")))
        val yours = Library(FixedBookIdOwner(BookFingerprintId.accountNamespace("99999999-2222-4333-8444-555555555555")))

        val mineId = assertNotNull(mine.source.addStagedFile(mine.candidate("hash-a")).get()).libraryBookId
        val yoursId = assertNotNull(yours.source.addStagedFile(yours.candidate("hash-a")).get()).libraryBookId

        assertNotEquals(mineId, yoursId)
    }

    @Test
    fun `the same file in two libraries of one owner is the same id`() = runTest {
        val phoneA = Library()
        val phoneB = Library()

        val a = assertNotNull(phoneA.source.addStagedFile(phoneA.candidate("hash-a")).get()).libraryBookId
        val b = assertNotNull(phoneB.source.addStagedFile(phoneB.candidate("hash-a")).get()).libraryBookId

        assertEquals(a, b)
    }

    @Test
    fun `a converted book is named by the file that was picked`() = runTest {
        val library = Library()

        val added = assertNotNull(library.source.addStagedFile(library.candidate(hash = "epub-hash", source = "picked-hash")).get())

        assertEquals(
            BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), "sha-256-v1", "picked-hash"),
            added.libraryBookId,
        )
        assertEquals("picked-hash", library.books.books.value.getValue(added.libraryBookId).sourceContentHash)
        assertEquals("epub-hash", library.deviceFiles.files.value.single().contentHash)
    }

    @Test
    fun `a picked file converted to other bytes by a newer converter is still the same book`() = runTest {
        val library = Library()
        val first = assertNotNull(library.source.addStagedFile(library.candidate(hash = "epub-v1", source = "picked-hash")).get())

        val second = assertNotNull(library.source.addStagedFile(library.candidate(hash = "epub-v2", source = "picked-hash")).get())

        assertFalse(second.isNewBook)
        assertEquals(first.libraryBookId, second.libraryBookId)
        assertEquals(1, library.books.books.value.size)
    }

    @Test
    fun `importing again a file whose book Parrot Cloud deleted while the file stayed on the phone brings the book back`() = runTest {
        val library = Library()
        val id = library.tombstone("hash-a", revision = 8)
        library.keepFile(id, "hash-a")

        val added = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertEquals(id, added.libraryBookId)
        assertTrue(added.isNewBook, "the person sees it come back")
        val book = library.books.books.value.getValue(id)
        assertNull(book.deletedAt)
        assertEquals(8L, book.remoteRevision)
        val upsert = library.books.outbox.single()
        assertTrue(accepts(upsert, serverRevision = 8), "based on the revision the deletion made, not an older one")
        assertEquals(1, library.deviceFiles.files.value.size)
    }

    @Test
    fun `importing a file whose book is alive adds no upsert`() = runTest {
        val library = Library()
        val first = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())
        library.books.outbox.clear()

        val second = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertEquals(first.libraryBookId, second.libraryBookId)
        assertFalse(second.isNewBook)
        assertTrue(library.books.outbox.isEmpty())
    }

    private fun Library.keepFile(id: String, hash: String) {
        val path = "/library/$id.epub"
        fileStore.files[path] = hash.encodeToByteArray()
        deviceFiles.files.value = deviceFiles.files.value + DeviceFileEntity(
            libraryBookId = id, mediaType = "ebook", filePath = path, fileSize = 1,
            contentHash = hash, contentHashAlgorithm = "sha-256-v1",
            origin = DeviceFileEntity.ORIGIN_IMPORT, addedAt = "2026-11-01T00:00:00Z", kind = "epub",
        )
    }

    private suspend fun Library.tombstone(hash: String, revision: Long?): String {
        val id = BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), "sha-256-v1", hash)
        books.books.value = books.books.value + (
            id to LibraryBookEntity(
                libraryBookId = id,
                title = "Book",
                sourceContentHash = hash,
                sourceContentHashAlgorithm = "sha-256-v1",
                addedAt = "2026-11-01T00:00:00Z",
                remoteRevision = revision,
                deletedAt = "2026-11-02T00:00:00Z",
            )
            )
        return id
    }

    /** Parrot Cloud's rule for an upsert of a book it holds: the base must be its current revision, else `conflict`. */
    private fun accepts(entry: SyncOutboxEntry, serverRevision: Long?): Boolean {
        return entry.baseRevision == serverRevision
    }

    @Test
    fun `importing a deleted and synced file again revives the same book on its current revision`() = runTest {
        val library = Library()
        val id = library.tombstone("hash-a", revision = 7)

        val added = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertEquals(id, added.libraryBookId)
        val book = library.books.books.value.getValue(id)
        assertNull(book.deletedAt)
        assertEquals(7L, book.remoteRevision)
        val upsert = library.books.outbox.single()
        assertEquals(id, upsert.entityId)
        assertTrue(accepts(upsert, serverRevision = 7), "the server takes an upsert based on its revision")
    }

    @Test
    fun `importing a deleted and never synced file again revives it as a new row for the server`() = runTest {
        val library = Library()
        val id = library.tombstone("hash-a", revision = null)

        val added = assertNotNull(library.source.addStagedFile(library.candidate("hash-a")).get())

        assertEquals(id, added.libraryBookId)
        val book = library.books.books.value.getValue(id)
        assertNull(book.deletedAt)
        assertNull(book.remoteRevision)
        assertTrue(accepts(library.books.outbox.single(), serverRevision = null))
    }

    @Test
    fun `choosing to import a book permits revival even before the local row learns of the deletion`() = runTest {
        val library = Library()
        library.tombstone("hash-a", revision = 7)
        library.source.addStagedFile(library.candidate("hash-a")).get()
        assertTrue("\"revive\":true" in library.books.outbox.single().payload, library.books.outbox.single().payload)

        val other = Library()
        other.source.addStagedFile(other.candidate("hash-b").copy(allowCloudRevival = true)).get()
        assertTrue("\"revive\":true" in other.books.outbox.single().payload, other.books.outbox.single().payload)
    }
}

package com.retro99.books.data

import com.retro99.base.book.BookFingerprintId
import com.retro99.books.data.source.BookIdOwner
import com.retro99.books.data.source.LibraryImportLock
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * When a profile gets a Parrot Cloud account its books change from profile ids to account ids
 * (docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md, stage S1).
 */
class LibraryIdentityReconcilerTest {

    private val profileNamespace = BookFingerprintId.profileNamespace("profile-1")
    private val accountNamespace = BookFingerprintId.accountNamespace("11111111-2222-4333-8444-555555555555")
    private var owner: String = profileNamespace

    private val deviceFiles = FakeDeviceFilesDatabase()
    private val books = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
    private val preferences = InMemoryPreferences()
    private val renames = mutableListOf<Triple<String, String, SyncOutboxEntry>>()
    private val failingRenames = mutableSetOf<String>()
    private val hashedPaths = mutableListOf<String>()
    private val importLock = LibraryImportLock
    private var duringRename: (String) -> Unit = {}

    private val classUnderTest = LibraryIdentityReconciler(
        libraryBooksDatabase = books,
        deviceFilesDatabase = deviceFiles,
        bookIdOwner = BookIdOwner { owner },
        merger = LibraryBookMergerImpl(
            mergeDatabase = object : LibraryBookMergeDatabase {
                override suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String> = emptyList()

                override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> {
                    if (fromId in failingRenames) error("disk full")
                    duringRename(fromId)
                    renames += Triple(fromId, intoId, firstUpsert)
                    val from = books.books.value.getValue(fromId)
                    val intoExists = intoId in books.books.value
                    books.books.value = books.books.value - fromId +
                        if (intoExists) emptyMap() else mapOf(intoId to from.copy(libraryBookId = intoId, remoteRevision = null))
                    return emptyList()
                }
            },
            fileStore = InMemoryFileStore(),
            preferences = preferences,
            userRegistry = FixedRegistry,
            preparedAudio = lazyOf(PreparedAudioStorage.None),
        ),
        hashFile = { path ->
            hashedPaths += path
            "hash-of-$path"
        },
    )

    @Test
    fun `a book made under the profile gets the id of its account`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        owner = accountNamespace

        classUnderTest.reconcile()

        val expected = idIn(accountNamespace, "hash-a")
        assertEquals(listOf(expected), books.books.value.keys.toList())
        assertEquals(listOf(old to expected), renames.map { it.first to it.second })
    }

    @Test
    fun `the first push of the renamed book is the new id with no base revision`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        deviceFiles.files.value = listOf(file(old, kind = "pdf"))
        owner = accountNamespace

        classUnderTest.reconcile()

        val upsert = renames.single().third
        val expected = idIn(accountNamespace, "hash-a")
        assertEquals(expected, upsert.entityId)
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, upsert.entityType)
        assertEquals(null, upsert.baseRevision)
        assertTrue("\"library_book_id\":\"$expected\"" in upsert.payload, upsert.payload)
        assertTrue("\"format\":\"pdf\"" in upsert.payload, upsert.payload)
        assertTrue("\"remote_revision\":null" in upsert.payload, upsert.payload)
    }

    @Test
    fun `a second run changes nothing`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        owner = accountNamespace
        classUnderTest.reconcile()
        renames.clear()

        classUnderTest.reconcile()

        assertTrue(renames.isEmpty())
    }

    @Test
    fun `a book that already has its id is left alone`() = runTest {
        val id = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(id to book(id, "hash-a"))

        classUnderTest.reconcile()

        assertTrue(renames.isEmpty())
    }

    @Test
    fun `a book the server already knows is left alone`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, "hash-a", remoteRevision = 4))
        owner = accountNamespace

        classUnderTest.reconcile()

        assertTrue(renames.isEmpty())
    }

    @Test
    fun `a book with no fingerprint is left alone`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, hash = null))
        owner = accountNamespace

        classUnderTest.reconcile()

        assertTrue(renames.isEmpty())
    }

    @Test
    fun `an audiobook fingerprint is renamed too`() = runTest {
        val old = BookFingerprintId.bookIdFor(profileNamespace, "tracks-sha-256-v1", "tracks-a")
        books.books.value = mapOf(old to book(old, "tracks-a", algorithm = "tracks-sha-256-v1"))
        owner = accountNamespace

        classUnderTest.reconcile()

        assertEquals(BookFingerprintId.bookIdFor(accountNamespace, "tracks-sha-256-v1", "tracks-a"), renames.single().second)
        assertTrue("\"format\":null" in renames.single().third.payload)
    }

    @Test
    fun `a book of an unknown fingerprint kind is left alone`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, "hash-a", algorithm = "md5-v9"))
        owner = accountNamespace

        classUnderTest.reconcile()

        assertTrue(renames.isEmpty())
    }

    @Test
    fun `the settings of a renamed book follow it`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        preferences.putString(PreferencesKey.BookLanguageMode(old), "sheet")
        owner = accountNamespace

        classUnderTest.reconcile()

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode(idIn(accountNamespace, "hash-a"))))
    }

    @Test
    fun `one rename that fails does not stop the others`() = runTest {
        val broken = idIn(profileNamespace, "hash-a")
        val fine = idIn(profileNamespace, "hash-b")
        books.books.value = mapOf(broken to book(broken, "hash-a"), fine to book(fine, "hash-b"))
        failingRenames += broken
        owner = accountNamespace

        assertFailsWith<BookRenameFailedException> { classUnderTest.reconcile() }

        assertEquals(listOf(fine to idIn(accountNamespace, "hash-b")), renames.map { it.first to it.second })
    }

    @Test
    fun `a failed rename is reported with the books that failed after the others were renamed`() = runTest {
        val broken = idIn(profileNamespace, "hash-a")
        val fine = idIn(profileNamespace, "hash-b")
        books.books.value = mapOf(broken to book(broken, "hash-a"), fine to book(fine, "hash-b"))
        failingRenames += broken
        owner = accountNamespace

        val failure = assertFailsWith<BookRenameFailedException> { classUnderTest.reconcile() }

        assertEquals(listOf(broken), failure.bookIds)
        assertTrue(idIn(accountNamespace, "hash-b") in books.books.value)
    }

    @Test
    fun `a rename waits while an import holds the lock`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        owner = accountNamespace
        val run = launch(start = CoroutineStart.LAZY) { classUnderTest.reconcile() }
        // withLock: a failing assert must not leave the process-global lock held for every later test.
        importLock.mutex.withLock {
            run.start()
            runCurrent()
            assertTrue(renames.isEmpty(), "renamed while an import held the lock")
        }
        run.join()

        assertEquals(listOf(old), renames.map { it.first })
    }

    @Test
    fun `a repair waits while an import holds the lock`() = runTest {
        val old = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(old to book(old, "hash-a"))
        owner = accountNamespace
        val run = launch(start = CoroutineStart.LAZY) { classUnderTest.repair(old, "library_book_id_mismatch") }
        importLock.mutex.withLock {
            run.start()
            runCurrent()
            assertTrue(renames.isEmpty(), "repaired while an import held the lock")
        }
        run.join()

        assertEquals(listOf(old), renames.map { it.first })
    }

    @Test
    fun `the first push carries the book as it is now and not as it was when the run began`() = runTest {
        val first = idIn(profileNamespace, "hash-a")
        val second = idIn(profileNamespace, "hash-b")
        books.books.value = mapOf(first to book(first, "hash-a"), second to book(second, "hash-b"))
        owner = accountNamespace
        duringRename = { id ->
            if (id == first) books.books.value = books.books.value + (second to books.books.value.getValue(second).copy(title = "Edited meanwhile"))
        }

        classUnderTest.reconcile()

        val payload = renames.single { it.first == second }.third.payload
        assertTrue("Edited meanwhile" in payload, payload)
    }

    @Test
    fun `a book that went away during the run is not renamed`() = runTest {
        val first = idIn(profileNamespace, "hash-a")
        val second = idIn(profileNamespace, "hash-b")
        books.books.value = mapOf(first to book(first, "hash-a"), second to book(second, "hash-b"))
        owner = accountNamespace
        duringRename = { id -> if (id == first) books.books.value = books.books.value - second }

        classUnderTest.reconcile()

        assertEquals(listOf(first), renames.map { it.first })
    }

    @Test
    fun `a book whose rename failed is tried again on the next run`() = runTest {
        val broken = idIn(profileNamespace, "hash-a")
        books.books.value = mapOf(broken to book(broken, "hash-a"))
        failingRenames += broken
        owner = accountNamespace
        assertFailsWith<BookRenameFailedException> { classUnderTest.reconcile() }

        failingRenames.clear()
        classUnderTest.reconcile()

        assertEquals(listOf(idIn(accountNamespace, "hash-a")), books.books.value.keys.toList())
    }

    @Test
    fun `a rejected id is put right by renaming the book to the id its fingerprint names`() = runTest {
        val wrong = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(wrong to book(wrong, "hash-a"))
        owner = accountNamespace

        val repaired = classUnderTest.repair(wrong, "library_book_id_mismatch")

        assertTrue(repaired)
        assertEquals(listOf(wrong to idIn(accountNamespace, "hash-a")), renames.map { it.first to it.second })
        assertEquals(null, renames.single().third.baseRevision)
    }

    @Test
    fun `a mismatch for a book that already has its id repairs nothing`() = runTest {
        val id = idIn(accountNamespace, "hash-a")
        books.books.value = mapOf(id to book(id, "hash-a"))
        owner = accountNamespace

        assertEquals(false, classUnderTest.repair(id, "library_book_id_mismatch"))
        assertTrue(renames.isEmpty())
    }

    @Test
    fun `a book the server knows is not renamed by a repair`() = runTest {
        val wrong = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(wrong to book(wrong, "hash-a", remoteRevision = 2))
        owner = accountNamespace

        assertEquals(false, classUnderTest.repair(wrong, "library_book_id_mismatch"))
        assertTrue(renames.isEmpty())
    }

    @Test
    fun `a book that is gone repairs nothing`() = runTest {
        assertEquals(false, classUnderTest.repair("33333333-3333-4333-8333-333333333333", "library_book_id_mismatch"))
    }

    @Test
    fun `a missing fingerprint is taken from the hash the file already has and the book renamed`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, hash = null))
        deviceFiles.files.value = listOf(file(old, kind = "epub").copy(contentHash = "hash-a"))
        owner = accountNamespace

        val repaired = classUnderTest.repair(old, "book_identity_required")

        assertTrue(repaired)
        assertTrue(hashedPaths.isEmpty(), "the stored hash is reused, the file is not read again")
        assertEquals(listOf(old to idIn(accountNamespace, "hash-a")), renames.map { it.first to it.second })
        assertTrue("\"source_content_hash\":\"hash-a\"" in renames.single().third.payload, renames.single().third.payload)
    }

    @Test
    fun `a file with no stored hash is hashed before the retry`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, hash = null))
        deviceFiles.files.value = listOf(file(old, kind = "epub").copy(contentHash = null, contentHashAlgorithm = null))
        owner = accountNamespace

        val repaired = classUnderTest.repair(old, "book_identity_required")

        assertTrue(repaired)
        assertEquals(listOf("/f/$old"), hashedPaths)
        assertEquals(idIn(accountNamespace, "hash-of-/f/$old"), renames.single().second)
    }

    @Test
    fun `a book with its original fingerprint but no algorithm keeps that fingerprint instead of hashing the stored file`() = runTest {
        // A converted MOBI: the book holds the hash of the original bytes, the stored EPUB hashes differently.
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, "hash-of-original").copy(sourceContentHashAlgorithm = null))
        deviceFiles.files.value = listOf(file(old, kind = "epub").copy(contentHash = "hash-of-stored-epub"))
        owner = accountNamespace

        val repaired = classUnderTest.repair(old, "book_identity_required")

        assertTrue(repaired)
        assertTrue(hashedPaths.isEmpty(), "the file is not read")
        assertEquals(idIn(accountNamespace, "hash-of-original"), renames.single().second)
        assertTrue("\"source_content_hash\":\"hash-of-original\"" in renames.single().third.payload, renames.single().third.payload)
    }

    @Test
    fun `an audiobook with its hash but no algorithm is repaired with the audiobook algorithm`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, "hash-of-tracks").copy(sourceContentHashAlgorithm = null))
        deviceFiles.files.value = listOf(file(old, kind = null).copy(mediaType = "audiobook"))
        owner = accountNamespace

        assertTrue(classUnderTest.repair(old, "book_identity_required"))
        assertEquals("tracks-sha-256-v1", books.books.value.values.single().sourceContentHashAlgorithm)
    }

    @Test
    fun `a book with no file cannot be fingerprinted and keeps everything it has`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, hash = null))
        owner = accountNamespace

        assertEquals(false, classUnderTest.repair(old, "book_identity_required"))
        assertEquals(listOf(old), books.books.value.keys.toList())
        assertEquals(null, books.books.value.getValue(old).sourceContentHash)
    }

    @Test
    fun `an unknown rejection reason repairs nothing`() = runTest {
        val old = "33333333-3333-4333-8333-333333333333"
        books.books.value = mapOf(old to book(old, "hash-a"))
        owner = accountNamespace

        assertEquals(false, classUnderTest.repair(old, "payload_too_large"))
        assertTrue(renames.isEmpty())
    }

    private fun idIn(namespace: String, hash: String) = BookFingerprintId.bookIdFor(namespace, "sha-256-v1", hash)

    private fun book(id: String, hash: String?, algorithm: String = "sha-256-v1", remoteRevision: Long? = null) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book",
        sourceContentHash = hash,
        sourceContentHashAlgorithm = if (hash == null) null else algorithm,
        addedAt = "2026-09-30T00:00:00Z",
        remoteRevision = remoteRevision,
    )

    private fun file(bookId: String, kind: String?) = DeviceFileEntity(
        libraryBookId = bookId,
        mediaType = "ebook",
        filePath = "/f/$bookId",
        fileSize = 1,
        contentHash = "h",
        contentHashAlgorithm = "sha-256-v1",
        origin = DeviceFileEntity.ORIGIN_IMPORT,
        addedAt = "2026-09-30T00:00:00Z",
        kind = kind,
    )

    private object FixedRegistry : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = error("Unused")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = "profile-1"
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }
}

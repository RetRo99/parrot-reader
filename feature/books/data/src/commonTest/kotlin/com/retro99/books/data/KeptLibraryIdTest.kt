package com.retro99.books.data

import com.retro99.base.book.BookFingerprintId
import com.retro99.database.api.library.CopyFingerprintEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** QA-BUG-0187: the library id a kept server book gets. */
@OptIn(ExperimentalUuidApi::class)
class KeptLibraryIdTest {

    @Test
    fun `a server uuid is kept as the library id`() {
        val uuid = "28e9a7b6-6b2f-4ca7-94d2-f58df28e4046"
        assertEquals(uuid, libraryIdFor(uuid, "storyteller:$uuid"))
    }

    @Test
    fun `an id that is no uuid gets the same new uuid on every try`() {
        val first = libraryIdFor("li_8x2kq", "audiobookshelf:li_8x2kq")
        assertEquals(first, libraryIdFor("li_8x2kq", "audiobookshelf:li_8x2kq"))
        assertEquals(first, Uuid.parse(first).toString())
        assertNotEquals(first, libraryIdFor("li_8x2kq", "storyteller:li_8x2kq"))
    }

    @Test
    fun `an uppercase uuid is not mistaken for the library form`() {
        val upper = "28E9A7B6-6B2F-4CA7-94D2-F58DF28E4046"
        assertNotEquals(upper, libraryIdFor(upper, "storyteller:$upper"))
    }

    // ---- stage S3: a kept book gets the id its file names (BookFingerprintId), the same id an import of that file gets

    private val owner = BookFingerprintId.profileNamespace("profile-1")

    private fun row(role: String, algorithm: String, hash: String) = CopyFingerprintEntity("s", "u", role, algorithm, hash, 1, "t")

    @Test
    fun `a kept ebook gets the id an import of the same file gets`() {
        val rows = listOf(row("ebook", "sha-256-v1", "abc"))
        assertEquals(BookFingerprintId.bookIdFor(owner, "sha-256-v1", "abc"), fingerprintLibraryId(owner, rows))
    }

    @Test
    fun `the ebook names a copy that also has a narrated epub and an audiobook`() {
        val rows = listOf(row("audiobook", "tracks-sha-256-v1", "t"), row("readaloud", "sha-256-v1", "r"), row("ebook", "sha-256-v1", "e"))
        assertEquals(BookFingerprintId.bookIdFor(owner, "sha-256-v1", "e"), fingerprintLibraryId(owner, rows))
        assertEquals(BookFingerprintId.bookIdFor(owner, "sha-256-v1", "r"), fingerprintLibraryId(owner, rows.filter { it.fileRole != "ebook" }))
        assertEquals(BookFingerprintId.bookIdFor(owner, "tracks-sha-256-v1", "t"), fingerprintLibraryId(owner, rows.filter { it.fileRole == "audiobook" }))
    }

    @Test
    fun `another owner gets another id and a copy with no fingerprint gets none`() {
        val rows = listOf(row("ebook", "sha-256-v1", "abc"))
        assertNotEquals(fingerprintLibraryId(owner, rows), fingerprintLibraryId(BookFingerprintId.profileNamespace("profile-2"), rows))
        assertNull(fingerprintLibraryId(owner, emptyList()))
    }
}

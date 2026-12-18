package com.retro99.books.data

import com.retro99.base.server.ServerType
import com.retro99.books.data.links.BookLinksDataRepository
import com.retro99.books.data.links.FakeBookLinksDatabase
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.model.links.pairKey
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.links.BookLinkEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A downloaded Storyteller / Audiobookshelf copy is linked to the library book that holds the same file
 * (docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md, stage S3), whichever of the two arrived first.
 */
class CopyFingerprintServiceTest {

    private class FakeFingerprints : CopyFingerprintDatabase {
        val rows = mutableMapOf<Triple<String, String, String>, CopyFingerprintEntity>()
        override suspend fun upsert(fingerprint: CopyFingerprintEntity) {
            rows[Triple(fingerprint.serverId, fingerprint.copyUuid, fingerprint.fileRole)] = fingerprint
        }
        override suspend fun forCopy(serverId: String, copyUuid: String) =
            rows.values.filter { it.serverId == serverId && it.copyUuid == copyUuid }.sortedBy { it.fileRole }
        override suspend fun all() = rows.values.toList()
        val gone = mutableSetOf<String>()
        override suspend fun copyExists(serverId: String, copyUuid: String) = copyUuid !in gone
        override suspend fun deleteForServer(serverId: String) {
            rows.keys.removeAll { it.first == serverId }
        }
    }

    private val fingerprints = FakeFingerprints()
    private val libraryBooks = FakeLibraryBooksDatabase()
    private val linkDatabase = FakeBookLinksDatabase()
    private val links = BookLinksDataRepository(linkDatabase, DirectDatabaseExecutor)
    private val registry = FakeServerRegistry("st" to ServerType.Storyteller, "abs" to ServerType.Audiobookshelf, "dbx" to ServerType.Dropbox)
    private val service = CopyFingerprintService(fingerprints, libraryBooks, links, registry)

    private fun libraryBook(id: String, hash: String, algorithm: String = "sha-256-v1") = LibraryBookEntity(
        libraryBookId = id,
        title = "Book $id",
        addedAt = "2026-11-14T00:00:00Z",
        sourceContentHash = hash,
        sourceContentHashAlgorithm = algorithm,
    )

    private suspend fun add(book: LibraryBookEntity) {
        libraryBooks.upsertLibraryBook(book)
        service.libraryBookAdded(book)
    }

    private fun liveMembers() = linkDatabase.liveLinks.map { it.members.toSet() }

    @Test
    fun `a download of a file the library already holds is linked to that library book`() = runTest {
        add(libraryBook("lib-1", "h-epub"))

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(listOf(setOf("library:lib-1", "storyteller:uuid-1")), liveMembers())
        assertEquals(1, linkDatabase.outbox.size)
    }

    @Test
    fun `a copy that was deleted is not linked by a later import`() = runTest {
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)
        fingerprints.gone += "uuid-1"

        add(libraryBook("lib-1", "h-epub"))

        assertEquals(emptyList(), liveMembers())
    }

    @Test
    fun `importing a file that was already downloaded links it instead of leaving two books`() = runTest {
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)
        assertEquals(emptyList(), liveMembers())

        add(libraryBook("lib-1", "h-epub"))

        assertEquals(listOf(setOf("library:lib-1", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `an Audiobookshelf copy links the same way`() = runTest {
        add(libraryBook("lib-1", "h-tracks", algorithm = "tracks-sha-256-v1"))

        service.record("abs", "li_abc", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)

        assertEquals(listOf(setOf("library:lib-1", "audiobookshelf:li_abc")), liveMembers())
    }

    @Test
    fun `another file or another algorithm is not the same book`() = runTest {
        add(libraryBook("lib-1", "h-epub"))

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "other", 100)
        service.record("st", "uuid-2", "ebook", "tracks-sha-256-v1", "h-epub", 100)

        assertEquals(emptyList(), liveMembers())
    }

    @Test
    fun `the fingerprint is kept once per role and a new download of a role replaces it`() = runTest {
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "old", 1)
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "tracks", 2)
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "new", 3)

        assertEquals(listOf("audiobook" to "tracks", "ebook" to "new"), fingerprints.forCopy("st", "uuid-1").map { it.fileRole to it.hash })
    }

    @Test
    fun `the ebook names a copy that holds an ebook and an audiobook`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)

        // The audiobook's own library book is a different book to the shelf; the ebook decided.
        assertEquals(listOf(setOf("library:lib-ebook", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `an audiobook names a copy that has no ebook`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))

        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)

        assertEquals(listOf(setOf("library:lib-audio", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a copy already linked to a library book keeps it`() = runTest {
        add(libraryBook("lib-first", "h-first"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-first", 1)
        add(libraryBook("lib-second", "h-second"))

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-second", 1)

        assertEquals(listOf(setOf("library:lib-first", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a library book that has a Storyteller copy already does not take a second one`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        service.record("st", "uuid-2", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(listOf(setOf("library:lib-1", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a Storyteller copy and an Audiobookshelf copy of one file share the library book`() = runTest {
        add(libraryBook("lib-1", "h-epub"))

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        service.record("abs", "li_1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(listOf(setOf("library:lib-1", "storyteller:uuid-1", "audiobookshelf:li_1")), liveMembers())
    }

    @Test
    fun `a pair the person said is not the same book is not linked`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        links.decide(CopyKey(CopySource.Storyteller, "uuid-1"), CopyKey(CopySource.Library, "lib-1"), LinkDecisionType.Never)

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(emptyList(), liveMembers())
        assertEquals(setOf(pairKey(CopyKey(CopySource.Storyteller, "uuid-1"), CopyKey(CopySource.Library, "lib-1"))), linkDatabase.decisions.value.keys)
    }

    @Test
    fun `recording the same fingerprint again changes nothing`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        val before = linkDatabase.liveLinks

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(before, linkDatabase.liveLinks)
        assertEquals(1, linkDatabase.outbox.size)
    }

    @Test
    fun `a Dropbox download is fingerprinted here but never linked`() = runTest {
        add(libraryBook("lib-1", "h-epub"))

        service.record("dbx", "dropbox-id", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(emptyList(), liveMembers())
        assertEquals(1, fingerprints.rows.size)
    }

    @Test
    fun `a download from a server that is gone is remembered without a link`() = runTest {
        add(libraryBook("lib-1", "h-epub"))

        service.record("removed", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(emptyList(), liveMembers())
        assertEquals(1, fingerprints.rows.size)
    }

    @Test
    fun `the library books named by a copy's other links are left alone`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        val existing = BookLinkEntity("link-x", listOf("audiobookshelf:li_1", "storyteller:uuid-9"), "2026-11-01T00:00:00Z", "2026-11-01T00:00:00Z")
        linkDatabase.links.value = mapOf(existing.linkId to existing)

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(setOf(setOf("audiobookshelf:li_1", "storyteller:uuid-9"), setOf("library:lib-1", "storyteller:uuid-1")), liveMembers().toSet())
    }

    // ---- a plain Unlink stays unlinked (QA-BUG-0595)

    private val storyteller = CopyKey(CopySource.Storyteller, "uuid-1")

    @Test
    fun `a pair the person unlinked is not linked again by the next download of the same file`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        links.unlink(storyteller, blockSuggestions = false)
        assertEquals(emptyList(), liveMembers())

        // a re-download, then the same fingerprints again
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(emptyList(), liveMembers())
    }

    @Test
    fun `a library book that appears again after an unlink does not take its copy back`() = runTest {
        val book = libraryBook("lib-1", "h-epub")
        add(book)
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        links.unlink(storyteller, blockSuggestions = false)

        // an import, a Parrot Cloud library pull or a profile switch shows the book as new again
        service.libraryBooksAdded(listOf(book))

        assertEquals(emptyList(), liveMembers())
    }

    @Test
    fun `an unlinked pair can be linked again by the person`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        links.unlink(storyteller, blockSuggestions = false)

        links.link(storyteller, CopyKey(CopySource.Library, "lib-1"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)

        assertEquals(listOf(setOf("library:lib-1", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `an unlink does not send a decision to Parrot Cloud`() = runTest {
        add(libraryBook("lib-1", "h-epub"))
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 1)
        linkDatabase.outbox.clear()

        links.unlink(storyteller, blockSuggestions = false)

        assertEquals(listOf("book_link"), linkDatabase.outbox.map { it.entityType })
    }

    // ---- the ebook names the copy, whichever file arrived first (QA-BUG-0594)

    private val library1 = CopyKey(CopySource.Library, "lib-ebook")

    @Test
    fun `an ebook that arrives after the audiobook moves the link the service made to the ebook's library book`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)
        assertEquals(listOf(setOf("library:lib-audio", "storyteller:uuid-1")), liveMembers())

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(listOf(setOf("library:lib-ebook", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a library ebook imported after the copy's audiobook linked also takes the link`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        add(libraryBook("lib-ebook", "h-epub"))

        assertEquals(listOf(setOf("library:lib-ebook", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a link the person made is never moved by a better file`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))
        links.link(storyteller, CopyKey(CopySource.Library, "lib-audio"))

        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)
        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(listOf(setOf("library:lib-audio", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a decision about the ebook's library book is respected when the link would move`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)
        links.decide(storyteller, library1, LinkDecisionType.Never)

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(listOf(setOf("library:lib-audio", "storyteller:uuid-1")), liveMembers())
    }

    @Test
    fun `a link that other copies were added to is not moved`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)
        links.link(CopyKey(CopySource.Audiobookshelf, "li_1"), storyteller)

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(listOf(setOf("library:lib-audio", "storyteller:uuid-1", "audiobookshelf:li_1")), liveMembers())
    }

    @Test
    fun `a move that cannot happen leaves the copy where it was`() = runTest {
        add(libraryBook("lib-audio", "h-tracks", algorithm = "tracks-sha-256-v1"))
        add(libraryBook("lib-ebook", "h-epub"))
        // the ebook's library book already has another Storyteller copy
        links.link(CopyKey(CopySource.Storyteller, "uuid-9"), library1)
        service.record("st", "uuid-1", "audiobook", "tracks-sha-256-v1", "h-tracks", 5)

        service.record("st", "uuid-1", "ebook", "sha-256-v1", "h-epub", 100)

        assertEquals(setOf(setOf("library:lib-ebook", "storyteller:uuid-9"), setOf("library:lib-audio", "storyteller:uuid-1")), liveMembers().toSet())
    }

    // ---- which file names a copy

    private fun row(role: String, hash: String) = CopyFingerprintEntity("st", "u", role, "alg", hash, 1, "t")

    @Test
    fun `an ebook beats a narrated epub and an audiobook in naming a copy`() {
        val all = listOf(row("audiobook", "a"), row("readaloud", "r"), row("ebook", "e"))
        assertEquals("e", namingFingerprint(all)?.hash)
        assertEquals("r", namingFingerprint(all.filter { it.fileRole != "ebook" })?.hash)
        assertEquals("a", namingFingerprint(all.filter { it.fileRole == "audiobook" })?.hash)
        assertNull(namingFingerprint(emptyList()))
    }
}

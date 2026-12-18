package com.retro99.catalogue.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.BookFileProvenance
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedAudiobookImportManager
import com.retro99.books.domain.StagedTrackFingerprint
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.books.domain.StagedBookImportOutcome
import com.retro99.books.domain.StagedBookImportResult
import com.retro99.books.domain.StagedBookNotReadable
import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.CatalogueBookAddResult
import com.retro99.catalogue.domain.StagedCatalogueBook
import com.retro99.catalogue.domain.StagedCatalogueTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LibraryCatalogueBookAdderTest {
    private val library = FakeImportManager()
    private var openProfile: String? = "p1"
    private val classUnderTest = LibraryCatalogueBookAdder(lazy { library }) { openProfile }

    @Test
    fun `the staged file goes to the library import as a catalogue download with its provenance`() = runTest {
        // When
        val result = classUnderTest.add("p1", staged())

        // Then
        assertEquals(CatalogueBookAddResult.Added("lib-1"), result)
        assertEquals(
            StagedBookFile(
                path = "/staging/p1/generated.epub",
                origin = BookFileOrigin.CatalogueDownload,
                provenance = BookFileProvenance("source-1", "urn:book:1", "application/epub+zip#1"),
                title = "Flatland",
            ),
            library.imported.single(),
        )
    }

    @Test
    fun `a staged audio file goes to the audiobook import with its extension and title`() = runTest {
        val audio = FakeAudiobooks()
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }

        val result = adder.add("p1", staged().copy(path = "/staging/p1/generated.m4b", representationKey = "audio/mp4#1", title = "Pocahontas"))

        assertEquals(CatalogueBookAddResult.Added("audio-1"), result)
        assertEquals(listOf(Triple("/staging/p1/generated.m4b", "m4b", "Pocahontas")), audio.imported)
        assertTrue(library.imported.isEmpty(), "an audio file is not an ebook import")
    }

    @Test
    fun `reusing an existing audiobook is not a new Library addition`() = runTest {
        val audio = FakeAudiobooks().apply { result = Ok(ImportedBookFile("already-there", "audiobook", alreadyOnShelf = true)) }
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }
        val result = adder.add("p1", staged().copy(path = "/staging/p1/book.m4b"))
        assertEquals(CatalogueBookAddResult.Added("already-there", newlyAdded = false), result)
    }

    @Test
    fun `staged tracks of one audiobook go to the audiobook import together in order`() = runTest {
        val audio = FakeAudiobooks()
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }

        val result = adder.add(
            "p1",
            staged().copy(
                path = "/staging/p1/a-t0001.mp3", moreTrackPaths = listOf("/staging/p1/a-t0002.mp3", "/staging/p1/a-t0003.m4a"),
                representationKey = "audio/mpeg#1", title = "Saga",
            ),
        )

        assertEquals(CatalogueBookAddResult.Added("audio-1"), result)
        assertEquals(
            listOf(listOf("/staging/p1/a-t0001.mp3", "/staging/p1/a-t0002.mp3", "/staging/p1/a-t0003.m4a") to "Saga"),
            audio.importedTracks,
        )
        assertTrue(audio.imported.isEmpty(), "the tracks are one book, not one import each")
    }

    @Test
    fun `the hash of an audiobook is the library's hash over the tracks' extensions sizes and hashes`() {
        val audio = FakeAudiobooks()
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }

        val hash = adder.audiobookHashOf(listOf(StagedCatalogueTrack("/s/a-t0001.mp3", "h1", 10), StagedCatalogueTrack("/s/a-t0002.m4a", "h2", 20)))

        assertEquals("book-hash", hash)
        assertEquals(listOf(listOf(StagedTrackFingerprint("mp3", 10, "h1"), StagedTrackFingerprint("m4a", 20, "h2"))), audio.fingerprinted)
        assertEquals(null, classUnderTest.audiobookHashOf(listOf(StagedCatalogueTrack("/s/a.mp3", "h1", 10))), "no audiobook library: no hash of its own")
    }

    @Test
    fun `a restarted request finds an audiobook by the hash the library keeps for it`() = runTest {
        val audio = FakeAudiobooks()
        audio.onDevice = "book-hash" to "audio-7"
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }
        library.onDevice["abc"] = "lib-9"

        assertEquals("audio-7", adder.findAddedBook("p1", "book-hash"))
        assertEquals("lib-9", adder.findAddedBook("p1", "abc"))
        assertEquals(null, adder.findAddedBook("p1", "other"))
    }

    @Test
    fun `a failed import of several tracks is storage`() = runTest {
        val audio = FakeAudiobooks()
        audio.result = Err(AppError.UnknownError(IllegalStateException("disk")))
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }

        val result = adder.add("p1", staged().copy(path = "/s/a.mp3", moreTrackPaths = listOf("/s/b.mp3"), representationKey = "audio/mpeg#1"))

        assertEquals(CatalogueBookAddResult.Failed(AcquisitionFailureReason.Storage), result)
    }

    @Test
    fun `an audio file with no title is named by its staged name and a failed audio import is storage`() = runTest {
        val audio = FakeAudiobooks()
        val adder = LibraryCatalogueBookAdder(lazy { library }, lazy { audio }) { openProfile }
        adder.add("p1", staged().copy(path = "/staging/p1/generated.mp3", title = null))
        assertEquals("generated", audio.imported.single().third)

        audio.result = Err(AppError.UnknownError(IllegalStateException("disk")))
        assertEquals(CatalogueBookAddResult.Failed(AcquisitionFailureReason.Storage), adder.add("p1", staged().copy(path = "/staging/p1/generated.mp3")))
    }

    @Test
    fun `an audio file where no audiobook import exists is invalid`() = runTest {
        assertEquals(CatalogueBookAddResult.Failed(AcquisitionFailureReason.Invalid), classUnderTest.add("p1", staged().copy(path = "/staging/p1/generated.mp3")))
    }

    @Test
    fun `bytes the library already holds are answered with that book`() = runTest {
        // Given
        library.result = Ok(StagedBookImportResult("existing", "ebook", StagedBookImportOutcome.ExistingBook))

        // When
        val result = classUnderTest.add("p1", staged())

        // Then
        assertEquals(CatalogueBookAddResult.Added("existing", newlyAdded = false), result)
    }

    @Test
    fun `a file the library cannot read is invalid and anything else is storage`() = runTest {
        // Given
        library.result = Err(AppError.UnknownError(StagedBookNotReadable("Failed to open EPUB")))

        // Then
        assertEquals(CatalogueBookAddResult.Failed(AcquisitionFailureReason.Invalid), classUnderTest.add("p1", staged()))

        listOf(
            AppError.UnknownError(Throwable("File is empty")),
            AppError.DatabaseError(Throwable("disk I/O error"), table = "library_books"),
            AppError.UnknownError(IllegalStateException("No space left on device")),
        ).forEach { deviceProblem ->
            // Given
            library.result = Err(deviceProblem)

            // Then
            assertEquals(CatalogueBookAddResult.Failed(AcquisitionFailureReason.Storage), classUnderTest.add("p1", staged()))
        }
    }

    @Test
    fun `nothing reaches the library for a profile that is not the open one`() = runTest {
        // Given
        openProfile = "p2"

        // Then
        assertFailsWith<CancellationException> { classUnderTest.add("p1", staged()) }
        assertFailsWith<CancellationException> { classUnderTest.settleInterruptedAdds("p1") }
        assertFailsWith<CancellationException> { classUnderTest.findAddedBook("p1", "abc") }
        assertTrue(library.imported.isEmpty())
        assertEquals(0, library.settled)
        assertTrue(library.lookedUp.isEmpty())
    }

    @Test
    fun `after a restart the library settles its imports and is asked by content hash`() = runTest {
        // Given
        library.onDevice["abc"] = "lib-9"

        // When
        classUnderTest.settleInterruptedAdds("p1")

        // Then
        assertEquals(1, library.settled)
        assertEquals("lib-9", classUnderTest.findAddedBook("p1", "abc"))
        assertEquals(null, classUnderTest.findAddedBook("p1", "other"))
    }

    private fun staged() = StagedCatalogueBook(
        requestId = "request-1",
        path = "/staging/p1/generated.epub",
        contentHash = "abc",
        sizeBytes = 3000,
        sourceId = "source-1",
        publicationKey = "urn:book:1",
        representationKey = "application/epub+zip#1",
        detailIdentity = "urn:entry:1",
        catalogueName = "Home shelf",
        title = "Flatland",
    )

    private class FakeAudiobooks : StagedAudiobookImportManager {
        val imported = mutableListOf<Triple<String, String, String>>()
        var result: AppResult<ImportedBookFile> = Ok(ImportedBookFile("audio-1", "audiobook"))
        override suspend fun importStagedAudiobook(path: String, extension: String, title: String): AppResult<ImportedBookFile> {
            imported += Triple(path, extension, title)
            return result
        }

        var onDevice: Pair<String, String>? = null
        val fingerprinted = mutableListOf<List<StagedTrackFingerprint>>()
        override fun contentHashOf(tracks: List<StagedTrackFingerprint>): String {
            fingerprinted += tracks
            return "book-hash"
        }

        override suspend fun findAudiobookOnDevice(contentHash: String): String? =
            onDevice?.takeIf { it.first == contentHash }?.second

        val importedTracks = mutableListOf<Pair<List<String>, String>>()
        override suspend fun importStagedAudiobookTracks(paths: List<String>, title: String): AppResult<ImportedBookFile> {
            importedTracks += paths to title
            return result
        }
    }

    private class FakeImportManager : StagedBookImportManager {
        val imported = mutableListOf<StagedBookFile>()
        val lookedUp = mutableListOf<String>()
        val onDevice = mutableMapOf<String, String>()
        var settled = 0
        var result: AppResult<StagedBookImportResult> =
            Ok(StagedBookImportResult("lib-1", "ebook", StagedBookImportOutcome.NewBook))

        override suspend fun importStagedEpub(file: StagedBookFile): AppResult<StagedBookImportResult> {
            imported += file
            return result
        }

        override suspend fun settleInterruptedImports() {
            settled++
        }

        override suspend fun findBookOnDevice(contentSha256: String): String? {
            lookedUp += contentSha256
            return onDevice[contentSha256]
        }
    }
}

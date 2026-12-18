package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.books.data.source.AddedLibraryFile
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.BookFileProvenance
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookNotReadable
import com.retro99.books.domain.StagedBookRefused
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.StagedBookImportOutcome
import com.retro99.books.domain.StagedBookImportResult
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StagedBookImporterTest {

    private val metadataExtractor = FakeEpubMetadataExtractor()
    private val librarySource = RecordingLibraryLocalSource()
    private val checker = FakeEpubFileChecker()
    private val classUnderTest = StagedBookImporter(metadataExtractor, librarySource, checker)
    private val stagedPaths = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        stagedPaths.forEach(TestFiles::delete)
    }

    @Test
    fun `a staged file is sized and hashed from disk and handed over with its metadata`() = runTest {
        // Given
        val bytes = ByteArray(3 * 8192 + 17) { index -> (index % 251).toByte() }
        val path = stage("large.epub", bytes)
        metadataExtractor.metadata = testEpubMetadata(title = "Dune")

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertEquals(
            StagedBookImportResult("book-id", "ebook", StagedBookImportOutcome.NewBook),
            result.get(),
        )
        val candidate = librarySource.candidates.single()
        assertEquals(path, candidate.stagedPath)
        assertEquals(bytes.size.toLong(), candidate.fileSize)
        assertEquals(sha256(bytes).toHexString(), candidate.contentHash)
        assertEquals(CONTENT_HASH_ALGORITHM, candidate.contentHashAlgorithm)
        assertEquals("Dune", candidate.metadata.title)
        assertEquals(listOf(path), metadataExtractor.requestedPaths)
    }

    @Test
    fun `a book that was converted is handed over named by the hash of the picked file`() = runTest {
        val bytes = "converted epub".encodeToByteArray()
        val path = stage("converted.epub", bytes)

        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import, originalContentHash = "picked-file-hash"))

        val candidate = librarySource.candidates.single()
        assertEquals("picked-file-hash", candidate.sourceContentHash)
        assertEquals(sha256(bytes).toHexString(), candidate.contentHash)
    }

    @Test
    fun `a book that was not converted is named by its own hash`() = runTest {
        val path = stage("plain.epub", "plain epub".encodeToByteArray())

        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        val candidate = librarySource.candidates.single()
        assertEquals(candidate.contentHash, candidate.sourceContentHash)
    }

    @Test
    fun `a protected EPUB is refused before metadata or library storage`() = runTest {
        val path = stage("protected.epub", "encrypted EPUB".encodeToByteArray())
        checker.result = EpubFileCheck.Protected

        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        assertNotNull(result.getError())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
        assertTrue(librarySource.candidates.isEmpty())
        assertTrue(TestFiles.exists(path))
    }

    @Test
    fun `NotAnEpub checker results remain accepted by the local metadata importer`() = runTest {
        val path = stage("accepted-by-reader.epub", "legacy EPUB".encodeToByteArray())
        checker.result = EpubFileCheck.NotAnEpub(com.retro99.epub.api.EpubFileProblem.NotAZip)

        assertEquals("book-id", classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).get()?.libraryBookId)
        assertEquals(1, librarySource.candidates.size)
    }

    @Test
    fun `an EPUB with no container or package document is refused as damaged and never reaches the library`() = runTest {
        for (problem in listOf(com.retro99.epub.api.EpubFileProblem.NoContainer, com.retro99.epub.api.EpubFileProblem.NoPackageDocument)) {
            val path = stage("nopackage-$problem.epub", "mimetype only".encodeToByteArray())
            checker.containerProblem = problem

            val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

            assertEquals(ImportRefusal.Damaged, assertIs<StagedBookRefused>((error as AppError.UnknownError).throwable, "$problem").reason)
        }
        assertTrue(librarySource.candidates.isEmpty())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
    }

    @Test
    fun `a PDF or a comic is refused with the can't import error and never reaches the library`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB)
        val path = stage("book.pdf", "%PDF-1.7".encodeToByteArray())
        for (head in listOf(
            com.retro99.epub.api.FileHead("%PDF-1.7".encodeToByteArray(), null),
            com.retro99.epub.api.FileHead(byteArrayOf(0x50, 0x4B, 0x03, 0x04), listOf("001.jpg", "002.jpg")),
        )) {
            checker.head = head

            val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

            assertIs<StagedBookNotReadable>((error as AppError.UnknownError).throwable)
        }
        assertTrue(librarySource.candidates.isEmpty())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
    }

    @Test
    fun `where PDFs are readable a PDF imports as an ebook of kind PDF`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB, BookKind.PDF)
        val path = stage("book.pdf", "%PDF-1.7".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead("%PDF-1.7".encodeToByteArray(), null)
        metadataExtractor.metadata = testEpubMetadata(title = "Parrot PDF")

        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        assertEquals("ebook", result.get()?.mediaType)
        val candidate = librarySource.candidates.single()
        assertEquals(BookKind.PDF, candidate.kind)
        assertEquals("Parrot PDF", candidate.metadata.title)
        assertTrue(checker.checkedPaths.isEmpty())
    }

    @Test
    fun `a PDF without its own title takes the catalogue entry's title and else the picked file's name`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB, BookKind.PDF)
        val path = stage("b7f3.tmp.pdf", "%PDF-1.7".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead("%PDF-1.7".encodeToByteArray(), null)
        // What the platform readers report for a PDF with no Title: the staged copy's name, or "Untitled".
        metadataExtractor.metadata = testEpubMetadata(title = "b7f3.tmp")

        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.CatalogueDownload, title = "Flatland"))
        metadataExtractor.metadata = testEpubMetadata(title = "Untitled")
        val picked = stage("c9e1.tmp.pdf", "%PDF-1.7 other".encodeToByteArray())
        classUnderTest.importStagedEpub(StagedBookFile(picked, BookFileOrigin.Import, fileName = "Field Notes.pdf"))

        assertEquals(listOf("Flatland", "Field Notes"), librarySource.candidates.map { it.metadata.title })
    }

    @Test
    fun `a picked file with no title is named by its file name with hyphens and underscores as spaces`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB, BookKind.PDF)
        metadataExtractor.metadata = testEpubMetadata(title = "Untitled")
        val picked = stage("d1f2.tmp.pdf", "%PDF-1.7 whale".encodeToByteArray())
        classUnderTest.importStagedEpub(StagedBookFile(picked, BookFileOrigin.Import, fileName = "white-whale.pdf"))

        assertEquals("white whale", librarySource.candidates.single().metadata.title)
    }

    @Test
    fun `a file's own title wins over the catalogue entry's`() = runTest {
        val path = stage("staged.epub", "epub".encodeToByteArray())
        metadataExtractor.metadata = testEpubMetadata(title = "Dune")

        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.CatalogueDownload, title = "Dune (catalogue)"))

        assertEquals("Dune", librarySource.candidates.single().metadata.title)
    }

    @Test
    fun `a password-protected PDF is refused as protected and never reaches the library`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB, BookKind.PDF)
        val path = stage("protected.pdf", "%PDF-1.4".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead("%PDF-1.4".encodeToByteArray(), null)
        metadataExtractor.failure = AppError.UnknownError(StagedBookProtected())

        val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

        assertIs<StagedBookProtected>((error as AppError.UnknownError).throwable)
        assertTrue(librarySource.candidates.isEmpty())
    }

    @Test
    fun `a comic imports as an ebook of kind comic with its ComicInfo title and first page as cover`() = runTest {
        val path = stage("staged.cbz", "comic".encodeToByteArray())
        checker.head = comicHead
        checker.comic = comic(title = "The Ferry", writer = "Ana Novak", cover = "page one".encodeToByteArray())

        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import, fileName = "ferry.cbz"))

        assertEquals("ebook", result.get()?.mediaType)
        val candidate = librarySource.candidates.single()
        assertEquals(BookKind.COMIC, candidate.kind)
        assertEquals("ebook", candidate.mediaType)
        assertEquals("The Ferry", candidate.metadata.title)
        assertEquals("Ana Novak", candidate.metadata.author)
        assertEquals("page one", candidate.metadata.coverBytes?.decodeToString())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
        assertTrue(checker.checkedPaths.isEmpty())
    }

    @Test
    fun `a comic without a ComicInfo title is named by its series and number and else by its file name`() = runTest {
        val path = stage("staged.cbz", "comic".encodeToByteArray())
        checker.head = comicHead
        checker.comic = comic(series = "Harbour Tales", number = "3")
        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import, fileName = "ferry.cbz"))
        checker.comic = comic()
        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import, fileName = "Harbour Tales 04.cbz"))

        assertEquals(listOf("Harbour Tales 3", "Harbour Tales 04"), librarySource.candidates.map { it.metadata.title })
        assertNull(librarySource.candidates.last().metadata.coverBytes)
    }

    @Test
    fun `a comic named by an underscored file name gets spaces and hyphens stay`() = runTest {
        val path = stage("staged.cbz", "comic".encodeToByteArray())
        checker.head = comicHead
        checker.comic = comic()
        listOf("Harbour_Tales_04.cbz", "parrot-test-comic.cbz", "Spider-Man.cbz", "2024-01-05.cbz", "Spider-Man_Vol_2.cbz").forEach { name ->
            classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import, fileName = name))
        }

        assertEquals(
            listOf("Harbour Tales 04", "parrot-test-comic", "Spider-Man", "2024-01-05", "Spider-Man Vol 2"),
            librarySource.candidates.map { it.metadata.title },
        )
    }

    @Test
    fun `a zip of pictures that is no readable comic is refused`() = runTest {
        val path = stage("staged.cbz", "comic".encodeToByteArray())
        checker.head = comicHead
        checker.comic = null

        val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

        assertIs<StagedBookNotReadable>((error as AppError.UnknownError).throwable)
        assertTrue(librarySource.candidates.isEmpty())
    }

    private val comicHead = com.retro99.epub.api.FileHead(byteArrayOf(0x50, 0x4B, 0x03, 0x04), listOf("001.jpg", "002.jpg"))

    private fun comic(
        title: String? = null,
        series: String? = null,
        number: String? = null,
        writer: String? = null,
        cover: ByteArray? = null,
    ) = com.retro99.epub.api.ComicBook(listOf("001.jpg", "002.jpg"), title, series, number, writer, rightToLeft = false, cover = cover)

    @Test
    fun `non EPUB files are not sent to the DRM checker`() = runTest {
        val path = stage("audio.mp3", "audio".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead("ID3".encodeToByteArray(), null)

        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        assertTrue(checker.checkedPaths.isEmpty())
    }

    @Test
    fun `a protected EPUB staged under another extension is still refused`() = runTest {
        // Given: an EPUB by its content, picked as .zip
        val path = stage("book.zip", "drm".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead(byteArrayOf(0x50, 0x4B, 0x03, 0x04), listOf("mimetype", "META-INF/container.xml"))
        checker.result = EpubFileCheck.Protected

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertTrue((result.getError() as? AppError.UnknownError)?.throwable is StagedBookProtected, "$result")
        assertEquals(listOf(path), checker.checkedPaths)
    }

    @Test
    fun `a protected file in a batch does not stop other staged imports`() = runTest {
        val protectedPath = stage("protected.epub", "protected".encodeToByteArray())
        val ordinaryPath = stage("ordinary.epub", "ordinary".encodeToByteArray())

        val results = listOf(protectedPath, ordinaryPath).map { path ->
            checker.result = if (path == protectedPath) EpubFileCheck.Protected else EpubFileCheck.Valid
            classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))
        }

        assertNotNull(results.first().getError())
        assertNotNull(results.last().get())
        assertEquals(listOf(ordinaryPath), librarySource.candidates.map { it.stagedPath })
    }

    @Test
    fun `the file picker origin is stored as import with no provenance`() = runTest {
        // Given
        val path = stage("picked.epub", "picked".encodeToByteArray())

        // When
        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        val candidate = librarySource.candidates.single()
        assertEquals("import", candidate.origin)
        assertNull(candidate.provenance)
    }

    @Test
    fun `the catalogue origin and its provenance are carried to the library`() = runTest {
        // Given
        val path = stage("catalogue.epub", "catalogue".encodeToByteArray())
        val provenance = BookFileProvenance(sourceId = "source-1", publicationKey = "urn:book:1")

        // When
        classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.CatalogueDownload, provenance))

        // Then
        val candidate = librarySource.candidates.single()
        assertEquals("catalogue_download", candidate.origin)
        assertEquals(provenance, candidate.provenance)
    }

    @Test
    fun `a file with media overlays is a read-aloud`() = runTest {
        // Given
        val path = stage("overlay.epub", "overlay".encodeToByteArray())
        metadataExtractor.metadata = testEpubMetadata(hasMediaOverlays = true)

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertEquals("readaloud", result.get()?.mediaType)
        assertEquals("readaloud", librarySource.candidates.single().mediaType)
    }

    @Test
    fun `an exact-byte match is reported as the existing book`() = runTest {
        // Given
        val path = stage("known.epub", "known".encodeToByteArray())
        librarySource.result = Ok(AddedLibraryFile("existing-id", isNewBook = false))

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.CatalogueDownload))

        // Then
        assertEquals(
            StagedBookImportResult("existing-id", "ebook", StagedBookImportOutcome.ExistingBook),
            result.get(),
        )
    }

    @Test
    fun `an empty file is rejected before its metadata is read and is left in place`() = runTest {
        // Given
        val path = stage("empty.epub", byteArrayOf())

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertNotNull(result.getError())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
        assertTrue(librarySource.candidates.isEmpty())
        assertTrue(TestFiles.exists(path))
    }

    @Test
    fun `an empty file and a file of no known kind are refused as damaged for the pickers`() = runTest {
        for ((name, bytes) in listOf("empty.epub" to byteArrayOf(), "notes.pdf" to "hello".encodeToByteArray())) {
            val path = stage(name, bytes)
            checker.head = com.retro99.epub.api.FileHead(bytes, null)

            val error = classUnderTest.importOrThrow(StagedBookFile(path, BookFileOrigin.Import)).getError()

            val cause = (error as AppError.UnknownError).throwable
            assertEquals(ImportRefusal.Damaged, (cause as? StagedBookRefused)?.reason, name)
        }
    }

    @Test
    fun `the shelf copy of a book already there is reported to the pickers`() {
        val existing = StagedBookImportResult("id", "ebook", StagedBookImportOutcome.ExistingBook).asImportedBookFile()
        val fresh = StagedBookImportResult("id", "ebook", StagedBookImportOutcome.NewBook).asImportedBookFile()

        assertTrue(existing.alreadyOnShelf)
        assertEquals(false, fresh.alreadyOnShelf)
    }

    @Test
    fun `only a locked PDF is password protected and a locked EPUB is DRM`() {
        assertEquals(true, lockedFileRefusal(isPdf = true).passwordProtected)
        assertEquals(false, lockedFileRefusal(isPdf = false).passwordProtected)
    }

    @Test
    fun `a protected EPUB is refused as DRM not as a password`() = runTest {
        val path = stage("drm.epub", "encrypted EPUB".encodeToByteArray())
        checker.result = EpubFileCheck.Protected

        val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

        assertEquals(false, ((error as AppError.UnknownError).throwable as StagedBookProtected).passwordProtected)
    }

    @Test
    fun `a PDF the extractor reports as password protected keeps that flag`() = runTest {
        classUnderTest.readableKinds = setOf(BookKind.EPUB, BookKind.PDF)
        val path = stage("locked.pdf", "%PDF-1.4".encodeToByteArray())
        checker.head = com.retro99.epub.api.FileHead("%PDF-1.4".encodeToByteArray(), null)
        metadataExtractor.failure = AppError.UnknownError(StagedBookProtected(passwordProtected = true))

        val error = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import)).getError()

        assertEquals(true, ((error as AppError.UnknownError).throwable as StagedBookProtected).passwordProtected)
    }

    @Test
    fun `a missing file is rejected`() = runTest {
        // When
        val result = classUnderTest.importStagedEpub(
            StagedBookFile("/no/such/dir/missing.epub", BookFileOrigin.Import),
        )

        // Then
        assertNotNull(result.getError())
        assertTrue(librarySource.candidates.isEmpty())
    }

    @Test
    fun `a file the metadata reader rejects never reaches the library and is left in place`() = runTest {
        // Given
        val path = stage("not-a-book.epub", "plain text".encodeToByteArray())
        val failure = AppError.UnknownError(Throwable("Failed to open EPUB"))
        metadataExtractor.failure = failure

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then: the same message, marked as "this file is not a book the library can read"
        val error = assertIs<AppError.UnknownError>(result.getError())
        assertIs<StagedBookNotReadable>(error.throwable)
        assertEquals("Failed to open EPUB", error.message)
        assertTrue(librarySource.candidates.isEmpty())
        assertTrue(TestFiles.exists(path))
    }

    @Test
    fun `the file pickers still get the metadata reader's own error`() = runTest {
        // Given
        val path = stage("picked.epub", "plain text".encodeToByteArray())
        val failure = AppError.UnknownError(Throwable("Failed to open EPUB"))
        metadataExtractor.failure = failure

        // When
        val result = classUnderTest.importOrThrow(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertEquals(failure, result.getError())
    }

    @Test
    fun `a library error is returned as it is`() = runTest {
        // Given
        val path = stage("db-error.epub", "bytes".encodeToByteArray())
        val failure = AppError.UnknownError(Throwable("database"))
        librarySource.result = Err(failure)

        // When
        val result = classUnderTest.importStagedEpub(StagedBookFile(path, BookFileOrigin.Import))

        // Then
        assertEquals(failure, result.getError())
    }

    private fun stage(name: String, bytes: ByteArray): String =
        TestFiles.write(name, bytes).also { path -> stagedPaths += path }
}

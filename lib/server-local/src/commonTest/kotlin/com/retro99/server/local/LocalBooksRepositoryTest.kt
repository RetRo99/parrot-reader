package com.retro99.server.local

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.data.source.AddedLibraryFile
import com.retro99.books.data.source.ImportedFileCandidate
import com.retro99.books.data.source.LibraryBookRecord
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.server.api.ParrotCloudLibraryState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.server.api.RemoteFileAvailability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalBooksRepositoryTest {

    private data class Case(
        val name: String,
        val record: LibraryBookRecord,
        val parrotActive: Boolean,
        val expectedVisible: Boolean,
        val expectedAvailability: RemoteFileAvailability? = null,
        val expectedLocalPath: String? = null,
    )

    @Test
    fun `a library book carries the isbn of its record`() {
        // Given
        val record = record(device = deviceFile()).copy(isbn = "9780261102217")

        // When
        val book = record.toLibraryServerBook(serverId = "local", parrotActive = false)

        // Then
        assertEquals("9780261102217", book?.isbn)
    }

    @Test
    fun `a book only in Parrot Cloud takes its kind from the cloud file's name`() {
        // Given
        val pdf = record(parrot = parrotFile("available").copy(fileName = "id_ebook.pdf"))

        // When
        val book = pdf.toLibraryServerBook(serverId = "local", parrotActive = true)

        // Then
        assertEquals("pdf", book?.mediaResources?.single()?.kind)
    }

    @Test
    fun `library books are listed by where their copies are`() {
        // Given
        val cases = listOf(
            Case(
                name = "device only",
                record = record(device = deviceFile()),
                parrotActive = true,
                expectedVisible = true,
                expectedAvailability = RemoteFileAvailability.None,
                expectedLocalPath = DEVICE_PATH,
            ),
            Case(
                name = "Parrot Available only, active",
                record = record(parrot = parrotFile("available")),
                parrotActive = true,
                expectedVisible = true,
                expectedAvailability = RemoteFileAvailability.Available,
            ),
            Case(
                name = "Parrot Available only, inactive",
                record = record(parrot = parrotFile("available")),
                parrotActive = false,
                expectedVisible = false,
            ),
            Case(
                name = "device plus Parrot",
                record = record(device = deviceFile(), parrot = parrotFile("available")),
                parrotActive = true,
                expectedVisible = true,
                expectedAvailability = RemoteFileAvailability.Available,
                expectedLocalPath = DEVICE_PATH,
            ),
            Case(
                name = "device plus Parrot, inactive",
                record = record(device = deviceFile(), parrot = parrotFile("available")),
                parrotActive = false,
                expectedVisible = true,
                expectedAvailability = RemoteFileAvailability.None,
                expectedLocalPath = DEVICE_PATH,
            ),
            Case(
                name = "Parrot progress only, no files",
                record = record(),
                parrotActive = true,
                expectedVisible = false,
            ),
            Case(
                name = "Parrot UploadFailed, no device copy",
                record = record(parrot = parrotFile("upload_failed")),
                parrotActive = true,
                expectedVisible = false,
            ),
        )

        cases.forEach { case ->
            // When
            val book = case.record.toLibraryServerBook(serverId = "local", parrotActive = case.parrotActive)

            // Then
            if (!case.expectedVisible) {
                assertNull(book, case.name)
                return@forEach
            }
            val listed = requireNotNull(book) { case.name }
            assertEquals(BOOK_ID, listed.uuid, case.name)
            assertEquals(BOOK_ID, listed.libraryBookId, case.name)
            val resource = listed.mediaResources.single()
            assertEquals(case.expectedAvailability, resource.remoteAvailability, case.name)
            assertEquals(case.expectedLocalPath, resource.localPath, case.name)
        }
    }

    @Test
    fun `a book whose Parrot Cloud download was removed stays listed while its notice waits`() {
        // Given: the cloud copy was taken down, its device download deleted, the Parrot file is going
        val cases = listOf(
            "Parrot file deleting" to record(parrot = parrotFile("deleting")),
            "Parrot file gone" to record(),
        )

        cases.forEach { (name, base) ->
            // When
            val withNotice = base.copy(hasContentNotice = true)
                .toLibraryServerBook(serverId = "local", parrotActive = true)
            val dismissed = base.copy(hasContentNotice = false)
                .toLibraryServerBook(serverId = "local", parrotActive = true)

            // Then
            val listed = requireNotNull(withNotice) { name }
            assertEquals(BOOK_ID, listed.uuid, name)
            assertTrue(listed.mediaResources.none { resource -> resource.localPath != null }, name)
            assertNull(listed.ebookFilepath, name)
            assertNull(dismissed, name)
        }
    }

    @Test
    fun `an imported original with a notice is listed as before`() {
        // Given
        val record = record(device = deviceFile(), parrot = parrotFile("deleting"))

        // When
        val withNotice = record.copy(hasContentNotice = true).toLibraryServerBook(serverId = "local", parrotActive = true)
        val without = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        // Then
        assertEquals(without, withNotice)
        assertEquals(DEVICE_PATH, withNotice?.ebookFilepath)
    }

    @Test
    fun `a library audiobook lists its folder and its measured track lengths`() {
        // Given
        val audiobook = deviceFile().copy(mediaType = "audiobook", filePath = "/library/book_audiobook", fileSize = 30, kind = null)
        val record = record(device = audiobook).copy(audioTrackDurationsMs = listOf(61_000L, 5_000L))

        // When
        val book = record.toLibraryServerBook(serverId = "local", parrotActive = false)

        // Then
        assertEquals(true, book?.hasAudiobook)
        assertEquals("/library/book_audiobook", book?.audiobookFilepath)
        assertEquals(listOf(61_000L, 5_000L), book?.audioTrackDurationsMs)
    }

    @Test
    fun `an audiobook whose every track is in Parrot Cloud is available there`() {
        // Given
        val record = audiobookRecord(trackCount = 2, track(1, "available"), track(2, "available"))

        // When
        val resource = record.toLibraryServerBook(serverId = "local", parrotActive = true)?.audiobookResource()

        // Then
        assertEquals(RemoteFileAvailability.Available, resource?.remoteAvailability)
        assertEquals("file-audio/0001.mp3", resource?.cloudBookFileId)
        assertEquals(AUDIOBOOK_FOLDER, resource?.localPath)
    }

    @Test
    fun `an audiobook with only some tracks in Parrot Cloud and none in flight is a failed upload`() {
        val record = audiobookRecord(trackCount = 3, track(1, "available"), track(2, "available"))

        val resource = record.toLibraryServerBook(serverId = "local", parrotActive = true)?.audiobookResource()

        assertEquals(RemoteFileAvailability.UploadFailed, resource?.remoteAvailability)
    }

    @Test
    fun `an audiobook with a track going up is uploading`() {
        val record = audiobookRecord(trackCount = 2, track(1, "available"), track(2, "upload_pending"))

        val resource = record.toLibraryServerBook(serverId = "local", parrotActive = true)?.audiobookResource()

        assertEquals(RemoteFileAvailability.UploadPending, resource?.remoteAvailability)
    }

    @Test
    fun `an audiobook only in Parrot Cloud is listed with the size of all its tracks`() {
        val record = record().copy(parrotFiles = listOf(track(1, "available", size = 7, of = 2), track(2, "available", size = 5, of = 2)))

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(true, book?.hasAudiobook)
        assertNull(book?.audiobookFilepath)
        assertEquals(12L, book?.audiobookFileSize)
        assertEquals(RemoteFileAvailability.Available, book?.audiobookResource()?.remoteAvailability)
    }

    @Test
    fun `a book stopped at track 3 of 5 lists as partly there on a second device`() {
        val record = record().copy(parrotFiles = listOf(track(1, "available", of = 5), track(2, "available", of = 5)))

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(RemoteFileAvailability.UploadFailed, book?.audiobookResource()?.remoteAvailability)
    }

    @Test
    fun `a book with track 3 missing and 4 present is not whole on a second device`() {
        val record = record().copy(
            parrotFiles = listOf(1, 2, 4, 5).map { number -> track(number, "available", of = 5) },
        )

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(RemoteFileAvailability.UploadFailed, book?.audiobookResource()?.remoteAvailability)
    }

    @Test
    fun `a book with no stored count is never whole on a second device`() {
        val record = record().copy(parrotFiles = listOf(track(1, "available"), track(2, "available")))

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(RemoteFileAvailability.UploadFailed, book?.audiobookResource()?.remoteAvailability)
    }

    @Test
    fun `a whole book of 5 is in Parrot Cloud on a second device`() {
        val record = record().copy(parrotFiles = (1..5).map { number -> track(number, "available", of = 5) })

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(RemoteFileAvailability.Available, book?.audiobookResource()?.remoteAvailability)
    }

    @Test
    fun `after a 12 to 10 replacement the old rows still deleting leave the book whole at 10 on a second device`() {
        fun pad(number: Int) = number.toString().padStart(4, '0')
        fun row(number: Int, of: Int, status: String) = track(1, status).copy(
            cloudBookFileId = "file-${pad(number)}-of-${pad(of)}",
            relativePath = "audio/${pad(number)}.mp3",
            fileName = "${pad(number)}-of-${pad(of)}.mp3",
            contentHash = "track-$number",
        )
        val record = record().copy(
            parrotFiles = (1..10).map { row(it, of = 10, "available") } + (11..12).map { row(it, of = 12, "deleting") },
        )

        val book = record.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(RemoteFileAvailability.Available, book?.audiobookResource()?.remoteAvailability)
        assertEquals(100L, book?.audiobookFileSize)
    }

    @Test
    fun `an epub beside audiobook tracks is listed exactly as before`() {
        val epubOnly = record(device = deviceFile(), parrot = parrotFile("available"))
        val withTracks = epubOnly.copy(parrotFiles = epubOnly.parrotFiles + track(1, "available"))

        val before = epubOnly.toLibraryServerBook(serverId = "local", parrotActive = true)
        val after = withTracks.toLibraryServerBook(serverId = "local", parrotActive = true)

        assertEquals(
            before?.mediaResources?.single { it.mediaType == "ebook" },
            after?.mediaResources?.single { it.mediaType == "ebook" },
        )
    }

    @Test
    fun `a book with no measured track lengths has none`() {
        val book = record(device = deviceFile()).toLibraryServerBook(serverId = "local", parrotActive = false)

        assertNull(book?.audioTrackDurationsMs)
    }

    @Test
    fun `a book whose file is missing stays listed without a device copy`() {
        // Given: a restore brought back the row but not the file, and the cloud is signed out
        val record = record(parrot = parrotFile("available")).copy(missingDeviceFiles = listOf(deviceFile()))

        // When
        val book = record.toLibraryServerBook(serverId = "local", parrotActive = false)

        // Then
        val resource = book?.mediaResources?.single()
        assertNull(resource?.localPath)
        assertEquals(true, resource?.localFileMissing)
        assertNull(book?.ebookFilepath)
        assertEquals(true, book?.hasEbook)
    }

    @Test
    fun `a Parrot Cloud book not on this device is found once the cloud session is restored`() = runTest {
        // Found on Parrot_A: the first answer was NotFound, sent while the cloud session restored.
        val cloud = MutableStateFlow<Boolean?>(null)
        val repository = repository(record(parrot = parrotFile("available")), cloud)
        launch { delay(500); cloud.value = true }

        val first = repository.getBook(BOOK_ID).first()

        assertTrue(first.isOk)
    }

    @Test
    fun `a book that is not there is NotFound once the cloud session is restored`() = runTest {
        val cloud = MutableStateFlow<Boolean?>(null)
        val repository = repository(record(parrot = parrotFile("available")), cloud)
        launch { delay(500); cloud.value = false }

        val first = repository.getBook(BOOK_ID).first()

        assertFalse(first.isOk)
        assertTrue(first.getError() is AppError.NotFoundError)
    }

    @Test
    fun `a downloaded book is found while the cloud session restores`() = runTest {
        val repository = repository(record(device = deviceFile()), MutableStateFlow(null))

        assertTrue(repository.getBook(BOOK_ID).first().isOk)
        assertEquals(1, repository.getBooks().first().get()?.size)
    }

    private fun repository(record: LibraryBookRecord, cloud: Flow<Boolean?>) = LocalBooksRepository(
        localSource = object : LibraryLocalSource {
            override fun observeLibrary() = flowOf(listOf(record))
            override suspend fun addStagedFile(file: ImportedFileCandidate): AppResult<AddedLibraryFile> = error("unused")
            override suspend fun reconcileInterruptedImports() = Unit
            override suspend fun findBookWithDeviceFile(algorithm: String, hash: String): String? = null
            override suspend fun getLibraryBook(libraryBookId: String): LibraryBookRecord? = null
            override suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult = error("unused")
        },
        parrotCloudLibraryState = object : ParrotCloudLibraryState {
            override fun observeIsActive(): Flow<Boolean?> = cloud
        },
        serverId = "local",
    )

    private fun record(
        device: DeviceFileEntity? = null,
        parrot: CloudBookFileEntity? = null,
    ) = LibraryBookRecord(
        libraryBookId = BOOK_ID,
        title = "Book",
        author = null,
        description = null,
        coverPath = null,
        publicationDate = null,
        addedAt = "2026-10-01T00:00:00Z",
        lastOpenedAt = null,
        deviceFiles = listOfNotNull(device),
        parrotFiles = listOfNotNull(parrot),
    )

    private fun deviceFile() = DeviceFileEntity(
        libraryBookId = BOOK_ID,
        mediaType = "ebook",
        filePath = DEVICE_PATH,
        fileSize = 10,
        contentHash = "hash",
        contentHashAlgorithm = "sha-256-v1",
        origin = DeviceFileEntity.ORIGIN_IMPORT,
        addedAt = "2026-10-01T00:00:00Z",
    )

    private fun parrotFile(status: String) = CloudBookFileEntity(
        libraryBookId = BOOK_ID,
        cloudBookFileId = "parrot-file",
        mediaType = "ebook",
        relativePath = "",
        fileName = "book.epub",
        status = status,
        sizeBytes = 10,
        contentHash = "hash",
        contentHashAlgorithm = "sha-256-v1",
        remoteRevision = 1,
        updatedAt = "now",
    )

    private fun audiobookRecord(trackCount: Int, vararg tracks: CloudBookFileEntity) = record(
        device = deviceFile().copy(mediaType = "audiobook", filePath = AUDIOBOOK_FOLDER, fileSize = 30, kind = null),
    ).copy(parrotFiles = tracks.toList(), audioTrackCount = trackCount)

    /** Track [number] in Parrot Cloud; [of] is the book's track count its file name carries, null for none. */
    private fun track(number: Int, status: String, size: Long = 10, of: Int? = null) = parrotFile(status).copy(
        cloudBookFileId = "file-audio/000$number.mp3",
        mediaType = "audiobook",
        relativePath = "audio/000$number.mp3",
        fileName = if (of == null) "000$number.mp3" else "000$number-of-000$of.mp3",
        sizeBytes = size,
        contentHash = "track-$number",
    )

    private fun com.retro99.server.api.ServerBook.audiobookResource() =
        mediaResources.singleOrNull { it.mediaType == "audiobook" }

    private companion object {
        const val BOOK_ID = "55555555-5555-4555-8555-555555555555"
        const val DEVICE_PATH = "/library/book_ebook.epub"
        const val AUDIOBOOK_FOLDER = "/library/book_audiobook"
    }
}

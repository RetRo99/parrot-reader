package com.retro99.books.data.audio

import com.retro99.books.data.DirectDatabaseExecutor
import com.retro99.books.data.FakeDeviceFilesDatabase
import com.retro99.books.data.FakeLibraryBooksDatabase
import com.retro99.books.data.FakeLibraryImportJournal
import com.retro99.books.data.InMemoryAudioTracks
import com.retro99.books.data.InMemoryCloudFilesDatabase
import com.retro99.books.data.InMemoryFileStore
import com.retro99.books.data.LibraryAudiobookDurations
import com.retro99.books.data.StagedAudiobookImporter
import com.retro99.books.data.StagedAudiobookImporterTest
import com.retro99.books.data.TestBookIdOwner
import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.books.domain.AudiobookImportOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudiobookImportManagerTest {
    private val deviceFiles = FakeDeviceFilesDatabase()
    private val books = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
    private val tracksStore = InMemoryAudioTracks(books, deviceFiles)
    private val disk = InMemoryFileStore()
    private val measurer = StagedAudiobookImporterTest.FakeMeasurer()
    private val library = LibraryLocalDataSource(
        libraryBooksDatabase = books,
        deviceFilesDatabase = deviceFiles,
        cloudFilesDatabase = InMemoryCloudFilesDatabase(),
        databaseExecutor = DirectDatabaseExecutor,
        fileStore = disk,
        importJournal = FakeLibraryImportJournal(),
        audioTracksDatabase = tracksStore,
        bookIdOwner = TestBookIdOwner,
    )
    private fun LibraryLocalDataSource.copyWithStore(store: com.retro99.books.data.transfer.BookFileTransferFileStore) = LibraryLocalDataSource(
        libraryBooksDatabase = books,
        deviceFilesDatabase = deviceFiles,
        cloudFilesDatabase = InMemoryCloudFilesDatabase(),
        databaseExecutor = DirectDatabaseExecutor,
        fileStore = store,
        importJournal = FakeLibraryImportJournal(),
        audioTracksDatabase = tracksStore,
        bookIdOwner = TestBookIdOwner,
    )

    private val manager = AudiobookImportManagerImpl(
        fileStore = disk,
        importer = StagedAudiobookImporter(library, disk, LibraryAudiobookDurations(tracksStore, deviceFiles, measurer), StagedAudiobookImporterTest.ReplacedRecorder()),
    )

    private fun input(name: String, bytes: ByteArray) = AudioInput(name, name, bytes.size.toLong()) { Buffer().apply { write(bytes) } }

    private suspend fun import(
        vararg inputs: AudioInput,
        folderName: String? = null,
        folderCover: ByteArray? = null,
        onBytes: (Long) -> Unit = {},
    ) = manager.importBook("fallback title", folderName, inputs.toList(), { folderCover }, onBytes)

    private fun trackFile(bookId: String, number: Int, extension: String = "mp3") =
        disk.files["/library/${bookId}_audiobook/${number.toString().padStart(4, '0')}.$extension"]

    @Test
    fun `tracks picked in any order play by their disc and track tags with the book details from the tags`() = runTest {
        // Given
        val art = byteArrayOf(5, 6, 7, 8, 9)
        val two = id3("TALB" to "Album Title", "TPE2" to "Author", "TRCK" to "2/3", "TIT2" to "two", raw = listOf(txxx("NARRATOR", "Reader"), txxx("SERIES", "Saga"), txxx("SERIES-PART", "2")))
        val one = id3("TRCK" to "Track 1 of 3", "TIT2" to "one", raw = listOf(apic(art)))
        val three = id3("TRCK" to "3/3", "TIT2" to "three")

        // When
        val outcome = import(input("zz.mp3", two), input("aa.mp3", three), input("mm.mp3", one))

        // Then
        val added = assertIs<AudiobookImportOutcome.Added>(outcome)
        assertEquals("Album Title", added.title)
        assertContentEquals(one, trackFile(added.libraryBookId, 1))
        assertContentEquals(two, trackFile(added.libraryBookId, 2))
        assertContentEquals(three, trackFile(added.libraryBookId, 3))
        val book = books.books.value.getValue(added.libraryBookId)
        assertEquals("Author", book.author)
        assertTrue(book.metadataJson!!.contains("Reader") && book.metadataJson!!.contains("Saga"), book.metadataJson)
        assertContentEquals(art, disk.files[book.coverPath])
        assertTrue(disk.files.keys.none { it.startsWith("/staging") }, "no staged copy is left")
    }

    @Test
    fun `tracks with no tags play in natural file name order and the book takes the folder name`() = runTest {
        val outcome = import(input("10.mp3", byteArrayOf(10)), input("2.mp3", byteArrayOf(2)), input("1.mp3", byteArrayOf(1)), folderName = "Folder Name")

        val added = assertIs<AudiobookImportOutcome.Added>(outcome)
        assertEquals("Folder Name", added.title)
        assertEquals(listOf(1, 2, 10), listOf(1, 2, 3).map { trackFile(added.libraryBookId, it)!!.single().toInt() })
    }

    @Test
    fun `one m4b becomes one audiobook titled by its tag and keeps its bytes`() = runTest {
        val m4b = mp4(mp4Text("©nam", "The Book"), mp4Text("©ART", "Writer"), mp4Text("©nrt", "Voice"), mdat = 10_000)

        val added = assertIs<AudiobookImportOutcome.Added>(import(input("Some File.m4b", m4b)))

        assertEquals("The Book", added.title)
        assertContentEquals(m4b, trackFile(added.libraryBookId, 1, "m4b"))
        assertEquals(1, tracksStore.getTracks(added.libraryBookId).size)
        assertEquals("Writer", books.books.value.getValue(added.libraryBookId).author)
    }

    @Test
    fun `a file with no tags is titled by its file name`() = runTest {
        val added = assertIs<AudiobookImportOutcome.Added>(import(input("My_Own_Recording.m4a", ByteArray(64) { 3 })))
        assertEquals("My Own Recording", added.title)
    }

    @Test
    fun `the image beside the tracks is the cover when no track has art`() = runTest {
        val image = byteArrayOf(4, 4, 4)
        val added = assertIs<AudiobookImportOutcome.Added>(import(input("a.mp3", byteArrayOf(1)), folderCover = image))
        assertContentEquals(image, disk.files[books.books.value.getValue(added.libraryBookId).coverPath])
        val noCover = assertIs<AudiobookImportOutcome.Added>(import(input("b.mp3", byteArrayOf(2))))
        assertNull(books.books.value.getValue(noCover.libraryBookId).coverPath)
    }

    @Test
    fun `the same tracks imported again are recognised and no second book is made`() = runTest {
        val first = assertIs<AudiobookImportOutcome.Added>(import(input("a.mp3", byteArrayOf(1, 2)), input("b.mp3", byteArrayOf(3))))

        val again = import(input("a.mp3", byteArrayOf(1, 2)), input("b.mp3", byteArrayOf(3)))

        assertEquals(AudiobookImportOutcome.AlreadyOnShelf(first.title, first.libraryBookId), again)
        assertEquals(1, books.books.value.size)
        assertTrue(disk.files.keys.none { it.startsWith("/staging") })
    }

    @Test
    fun `a file that cannot be read fails alone and leaves nothing staged`() = runTest {
        val broken = AudioInput("bad.mp3", "bad.mp3", 10) { throw IllegalStateException("gone") }

        val outcome = import(input("ok.mp3", byteArrayOf(1)), broken)

        assertEquals(AudiobookImportOutcome.Failed("fallback title"), outcome)
        assertTrue(books.books.value.isEmpty())
        assertTrue(disk.files.keys.none { it.startsWith("/staging") })
    }

    @Test
    fun `not enough free space is said so and nothing is added`() = runTest {
        disk.freeSpace = 1

        val outcome = import(input("a.mp3", ByteArray(100)))

        assertEquals(AudiobookImportOutcome.Failed("fallback title", noSpace = true), outcome)
        assertTrue(books.books.value.isEmpty())
        assertTrue(disk.files.keys.none { it.startsWith("/staging") })
    }

    @Test
    fun `a shared file with no extension keeps the one its first bytes name`() = runTest {
        val m4b = mp4(mp4Text("\u00A9nam", "Shared"), mdat = 100)
        val shared = assertIs<AudiobookImportOutcome.Added>(import(input("Shared", m4b)))
        assertContentEquals(m4b, trackFile(shared.libraryBookId, 1, "m4b"))
        val unknown = assertIs<AudiobookImportOutcome.Added>(import(input("Mystery", ByteArray(50) { 7 })))
        assertContentEquals(ByteArray(50) { 7 }, trackFile(unknown.libraryBookId, 1, "mp3"))
    }

    @Test
    fun `a book that fits the free space before staging is not refused for the space its own copy used`() = runTest {
        // Given a disk of 150 bytes: the 100 byte book fits, and with its staged copy there only 50 are left
        val small = InMemoryFileStore()
        val tight = object : com.retro99.books.data.transfer.BookFileTransferFileStore by small {
            override suspend fun freeSpaceBytes(): Long = 150 - small.files.values.sumOf { it.size.toLong() }
        }
        val manager = AudiobookImportManagerImpl(
            tight,
            StagedAudiobookImporter(library.copyWithStore(tight), tight, LibraryAudiobookDurations(tracksStore, deviceFiles, measurer), StagedAudiobookImporterTest.ReplacedRecorder()),
        )

        // When
        val outcome = manager.importBook("t", null, listOf(input("a.mp3", ByteArray(100) { 9 })), { null }, {})

        // Then
        assertIs<AudiobookImportOutcome.Added>(outcome)
    }

    @Test
    fun `the import says it is finishing once every byte is copied and before it is filed`() = runTest {
        val events = mutableListOf<String>()
        val outcome = manager.importBook(
            "t", null, listOf(input("a.mp3", ByteArray(100) { 9 })), { null },
            onBytes = { events += "bytes" },
            onFinishing = { events += "finishing" },
        )

        assertIs<AudiobookImportOutcome.Added>(outcome)
        assertEquals("finishing", events.last())
        assertEquals(1, events.count { it == "finishing" })
        assertTrue(events.dropLast(1).all { it == "bytes" })
    }

    @Test
    fun `a write that fails with no space left on the device is reported as no space`() = runTest {
        val small = InMemoryFileStore()
        val full = object : com.retro99.books.data.transfer.BookFileTransferFileStore by small {
            override suspend fun write(path: String, offset: Long, bytes: ByteArray) =
                throw RuntimeException("write failed: ENOSPC (No space left on device)")
        }
        val manager = AudiobookImportManagerImpl(full, StagedAudiobookImporter(library.copyWithStore(full), full, LibraryAudiobookDurations(tracksStore, deviceFiles, measurer), StagedAudiobookImporterTest.ReplacedRecorder()))

        val outcome = manager.importBook("t", null, listOf(input("a.mp3", ByteArray(10))), { null }, {})

        assertEquals(AudiobookImportOutcome.Failed("t", noSpace = true), outcome)
    }

    @Test
    fun `a move into the library that runs out of space is reported as no space`() = runTest {
        val small = InMemoryFileStore()
        val full = object : com.retro99.books.data.transfer.BookFileTransferFileStore by small {
            override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) =
                throw RuntimeException("java.io.IOException: No space left on device")
        }
        val manager = AudiobookImportManagerImpl(full, StagedAudiobookImporter(library.copyWithStore(full), full, LibraryAudiobookDurations(tracksStore, deviceFiles, measurer), StagedAudiobookImporterTest.ReplacedRecorder()))

        val outcome = manager.importBook("t", null, listOf(input("a.mp3", ByteArray(10))), { null }, {})

        assertEquals(AudiobookImportOutcome.Failed("a", noSpace = true), outcome)
    }

    @Test
    fun `a file whose size is unknown counts for nothing it did not measure and the known ones still check the space`() = runTest {
        disk.freeSpace = 50

        val outcome = import(input("a.mp3", ByteArray(100)), AudioInput("b.mp3", "b.mp3", -1) { Buffer().apply { write(ByteArray(5)) } })

        assertEquals(AudiobookImportOutcome.Failed("fallback title", noSpace = true), outcome)
    }

    @Test
    fun `a duplicate import keeps the narrator and series the book was added with`() = runTest {
        val tagged = id3("TALB" to "Kept", raw = listOf(txxx("NARRATOR", "First Reader"), txxx("SERIES", "First Saga")))
        val first = assertIs<AudiobookImportOutcome.Added>(import(input("a.mp3", tagged)))
        import(input("a.mp3", tagged))
        val json = books.books.value.getValue(first.libraryBookId).metadataJson
        assertTrue(json!!.contains("First Reader") && json.contains("First Saga"), json)
    }

    @Test
    fun `progress counts every byte copied`() = runTest {
        var copied = 0L
        import(input("a.mp3", ByteArray(3000)), input("b.mp3", ByteArray(500) { 1 }), onBytes = { copied += it })
        assertEquals(3500L, copied)
    }

    @Test
    fun `a three gigabyte file streams through one chunk at a time`() = runTest {
        // Given a source that makes its bytes as they are read and holds none
        val size = 3L * 1024 * 1024 * 1024
        val source = object : RawSource {
            var left = size
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
                if (left == 0L) return -1
                val n = minOf(byteCount, left, 8192)
                sink.write(ByteArray(n.toInt()))
                left -= n
                return n
            }
            override fun close() {}
        }
        var largest = 0
        var writes = 0
        var written = 0L
        var progress = 0L

        // When
        val copied = copyStreaming(source, COPY_CHUNK_BYTES, { offset, bytes ->
            assertEquals(written, offset)
            largest = maxOf(largest, bytes.size)
            writes++
            written += bytes.size
        }, { progress += it })

        // Then
        assertEquals(size, copied)
        assertEquals(size, written)
        assertEquals(size, progress)
        assertEquals(COPY_CHUNK_BYTES, largest)
        assertEquals(3 * 1024, writes)
    }
}

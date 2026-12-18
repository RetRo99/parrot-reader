package com.retro99.parrot.di

import com.retro99.auth.domain.usecase.LogoutUseCase
import com.retro99.base.book.BookFingerprintId
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.links.BookLinkDecisionEntity
import com.retro99.database.api.links.BookLinkWrite
import com.retro99.database.api.links.BookLinksDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.server.api.KeepServerDownloads
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.server.storyteller.source.ServerBooksLocalSource
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.Koin
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-0187 in the app's own graph (real SQLite file, real files in temp folders): removing a
 * Storyteller or Audiobookshelf server the way Settings does keeps every downloaded book as a
 * library book with its files and place; books that were never downloaded leave with the server.
 */
class KeepServerDownloadsOnRemovalTest {

    @Test
    fun `removing Storyteller keeps its downloaded ebook with its place and drops the books never downloaded`() = inGraph { real ->
        // Given
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, server, ebook(EBOOK), ebook(NOT_DOWNLOADED))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        withProfile(koin) { koin.get<PositionDatabase>().upsertPosition(SignOutOfEverythingTest.TestPosition(EBOOK, libraryBookId = null)) }

        // When
        remove(koin, server)

        // Then
        withProfile(koin) {
            val book = assertNotNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(EBOOK_ID))
            assertEquals("Pride and Prejudice", book.title)
            assertEquals("Jane Austen", book.author)
            val file = koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).single()
            assertEquals(DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD, file.origin)
            assertContentEquals(EPUB_BYTES, File(file.filePath).readBytes())
            assertTrue(file.filePath.startsWith(real.libraryRoot.absolutePath))
            assertEquals(EBOOK_ID, koin.get<PositionDatabase>().getPositionByBookUuid(EBOOK_ID)?.libraryBookId)
            assertNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(NOT_DOWNLOADED))
        }
        assertFalse(File(real.downloadsRoot, "${EBOOK}_ebook.epub").exists())
        assertNull(koin.get<ServerRegistry>().getServer(server.id))
    }

    @Test
    fun `a kept ebook gets the id its file names and its fingerprint stays on record`() = inGraph { real ->
        // Given
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, server, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        val hash = sha256(EPUB_BYTES)
        val id = EBOOK_ID

        // When
        assertEquals(emptyList(), koin.get<KeepServerDownloads>().keep(server.id))

        // Then the library book is the one an import of the same file would make, linked to the copy, and the file is the library's
        withProfile(koin) {
            val book = assertNotNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(id))
            assertEquals(hash, book.sourceContentHash)
            assertNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(EBOOK))
            assertEquals(1, koin.get<DeviceFilesDatabase>().getDeviceFiles(id).size)
            val links = koin.get<BookLinksDatabase>().getLinks().filter { it.deletedAt == null }
            assertEquals(listOf(listOf("library:$id", "storyteller:$EBOOK")), links.map { it.members })
            val fingerprint = koin.get<CopyFingerprintDatabase>().forCopy(server.id, EBOOK).single()
            assertEquals(listOf("ebook", "sha-256-v1", hash), listOf(fingerprint.fileRole, fingerprint.algorithm, fingerprint.hash))
        }
    }

    @Test
    fun `removing Audiobookshelf keeps a downloaded audiobook with every track in play order`() = inGraph { real ->
        // Given
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
        saveBooks(koin, server, audiobook(AUDIOBOOK))
        val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
        (1..12).forEach { n -> File(folder, n.toString().padStart(2, '0')).writeBytes(byteArrayOf(n.toByte(), 7, 7)) }

        // When
        remove(koin, server)

        // Then
        withProfile(koin) {
            val file = koin.get<DeviceFilesDatabase>().getDeviceFiles(TWELVE_TRACKS_ID).single()
            assertEquals("audiobook", file.mediaType)
            val tracks = koin.get<LibraryAudioTracksDatabase>().getTracks(TWELVE_TRACKS_ID)
            assertEquals((1..12).map { it.toString().padStart(2, '0') }, tracks.map { it.fileName })
            tracks.forEach { track -> assertTrue(File(file.filePath, track.fileName).isFile) }
            assertEquals(36L, file.fileSize)
        }
    }

    @Test
    fun `a removal killed between its rows and its file moves finishes the moves at the next start`() {
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            // Given two downloaded books, and a library whose moves fail after the rows are written, as a dying app stops
            val koin = real.koin
            val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
            saveBooks(koin, server, ebook(EBOOK), ebook(SECOND))
            File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
            File(real.downloadsRoot, "${SECOND}_ebook.epub").writeBytes(EPUB_BYTES + 1)
            full = true
            val keeper = koin.get<KeepServerDownloads>()

            // When
            val notKept = keeper.keep(server.id)

            // Then both are named, the server stays and every file is still somewhere
            assertEquals(listOf("Pride and Prejudice", "Pride and Prejudice"), notKept)
            assertNotNull(koin.get<ServerRegistry>().getServer(server.id))
            val epubs = (real.downloadsRoot.walk() + real.libraryRoot.walk()).filter { it.isFile && it.name.endsWith(".epub") }
            assertEquals(2, epubs.count())

            // And the next start moves them under the rows already written
            full = false
            keeper.finishPendingMoves()
            withProfile(koin) {
                listOf(EBOOK_ID, SECOND_ID).forEach { id ->
                    val file = koin.get<DeviceFilesDatabase>().getDeviceFiles(id).single()
                    assertTrue(File(file.filePath).isFile, "$id has its file")
                }
            }
            // The server is still registered and lists both books, so its downloads stay (a copy, QA-BUG-0246); removing anyway clears them.
            assertEquals(2, real.downloadsRoot.walk().count { it.isFile })
        }
    }

    @Test
    fun `two servers with the same book uuid but different files keep both files`() = inGraph { real ->
        // Given
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val first = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        saveBooks(koin, first, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        remove(koin, first)
        val second = registry.addServer("Work", ServerType.Storyteller, "http://work.test")
        saveBooks(koin, second, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES + 2)

        // When
        remove(koin, second)

        // Then
        withProfile(koin) {
            val files = koin.get<DeviceFilesDatabase>().observeAllDeviceFiles().first()
            assertEquals(2, files.size)
            assertEquals(setOf(EPUB_BYTES.size, EPUB_BYTES.size + 1), files.map { File(it.filePath).readBytes().size }.toSet())
        }
        assertTrue(real.downloadsRoot.walk().none { it.isFile })
    }

    @Test
    fun `a book that cannot be kept is named and the others are kept`() = inGraph { real ->
        // Given two downloaded ebooks and an audiobook whose download stopped at 2 of its 3 tracks
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
        saveBooks(koin, server, ebook(EBOOK), ebook(SECOND), audiobook(AUDIOBOOK, tracks = 3))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        File(real.downloadsRoot, "${SECOND}_ebook.epub").writeBytes(EPUB_BYTES + 1)
        val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
        listOf("01", "02").forEach { name -> File(folder, name).writeBytes(byteArrayOf(1, 2, 3)) }

        // When
        val notKept = koin.get<KeepServerDownloads>().keep(server.id)

        // Then
        assertEquals(listOf("The Story of Pocahontas"), notKept)
        withProfile(koin) {
            assertEquals(1, koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).size)
            assertEquals(1, koin.get<DeviceFilesDatabase>().getDeviceFiles(SECOND_ID).size)
            assertNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(AUDIOBOOK))
        }
        assertEquals(2, folder.list()!!.size, "an unkept download is left where it was")
    }

    @Test
    fun `removing anyway deletes the downloads that could not be kept with their prepared audio`() = inGraph { real ->
        // Given a kept ebook and an audiobook download that stopped at 2 of its 3 tracks
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
        saveBooks(koin, server, ebook(EBOOK), audiobook(AUDIOBOOK, tracks = 3))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
        listOf("01", "02").forEach { name -> File(folder, name).writeBytes(byteArrayOf(1, 2, 3)) }
        val keeper = koin.get<KeepServerDownloads>()
        assertEquals(listOf("The Story of Pocahontas"), keeper.keep(server.id))

        // When the person chooses Remove anyway
        keeper.deleteNotKept(server.id)

        // Then the unkept download and its prepared audio are gone, the kept book is untouched
        assertFalse(folder.exists())
        assertEquals(listOf(AUDIOBOOK), real.serverDownloads.preparedAudioDeleted)
        withProfile(koin) {
            assertContentEquals(EPUB_BYTES, File(koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).single().filePath).readBytes())
        }
    }

    @Test
    fun `removing anyway never deletes a download its library rows still wait for`() {
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            // Given a book whose rows were written but whose move failed
            val koin = real.koin
            val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
            saveBooks(koin, server, ebook(EBOOK))
            val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            assertEquals(listOf("Pride and Prejudice"), keeper.keep(server.id))

            // When
            keeper.deleteNotKept(server.id)

            // Then it stays for the next start to move
            assertTrue(download.isFile)
            assertTrue(real.serverDownloads.preparedAudioDeleted.isEmpty())
        }
    }

    @Test
    fun `a move that left an empty folder behind is finished at the next start`() {
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            // Given an audiobook whose rows were written, and an empty folder where its tracks should be
            val koin = real.koin
            val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
            saveBooks(koin, server, audiobook(AUDIOBOOK, tracks = 3))
            val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
            listOf("01", "02", "03").forEach { name -> File(folder, name).writeBytes(byteArrayOf(4, 5, 6)) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            keeper.keep(server.id)
            val target = withProfile(koin) { koin.get<DeviceFilesDatabase>().getDeviceFiles(THREE_TRACKS_ID).single().filePath }
            File(target).mkdirs()
            full = false

            // When
            keeper.finishPendingMoves()

            // Then
            assertEquals(listOf("01", "02", "03"), File(target).list()!!.sorted())
            // The server still lists the book, so its download folder stays: a copy, not a move (QA-BUG-0246).
            assertTrue(folder.exists())
        }
    }

    @Test
    fun `a pending move whose row was written with the old track-list hash is still finished`() {
        // The track-list hash named its lines by the saved file names ("01") before stage S3 made them the import's ("0001.<ext>").
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
            saveBooks(koin, server, audiobook(AUDIOBOOK, tracks = 3))
            val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
            listOf("01", "02", "03").forEach { name -> File(folder, name).writeBytes(byteArrayOf(4, 5, 6)) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            keeper.keep(server.id)
            val target = withProfile(koin) {
                val devices = koin.get<DeviceFilesDatabase>()
                val file = devices.getDeviceFiles(THREE_TRACKS_ID).single()
                val old = listOf("01", "02", "03").joinToString("\n") { name -> "$name\t3\t${sha256(byteArrayOf(4, 5, 6))}" }
                devices.upsertDeviceFile(file.copy(contentHash = sha256(old.encodeToByteArray())))
                file.filePath
            }
            File(target).mkdirs()
            full = false

            keeper.finishPendingMoves()

            assertEquals(listOf("01", "02", "03"), File(target).list()!!.sorted())
        }
    }

    @Test
    fun `removing anyway never deletes a download another source's pending move still needs`() {
        // QA-BUG-0248: a uuid that is not canonical gives each source its own library id.
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val registry = koin.get<ServerRegistry>()
            val abs = registry.addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
            saveBooks(koin, abs, ebook("book-1"))
            val download = File(real.downloadsRoot, "book-1_ebook.epub").apply { writeBytes(EPUB_BYTES) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            assertEquals(listOf("Pride and Prejudice"), keeper.keep(abs.id))
            koin.get<LogoutUseCase>().invoke(abs.id)
            registry.removeServer(abs.id)
            val storyteller = registry.addServer("Storyteller", ServerType.Storyteller, "http://st.test")
            saveBooks(koin, storyteller, ebook("book-1"))

            keeper.deleteNotKept(storyteller.id)

            assertTrue(download.isFile)
        }
    }

    @Test
    fun `removing anyway never deletes a download another server's clash id still waits for`() {
        // QA-BUG-0248 (round 2): a copy the person said is not the same book as the library book of its file gets the fallback id "<source>:<uuid>@<server id>"
        // (since stage S3 a copy with other bytes has an id of its own, so the clash is made with a decision on the same bytes).
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val registry = koin.get<ServerRegistry>()
            val first = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
            saveBooks(koin, first, ebook(EBOOK))
            File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
            remove(koin, first)
            neverTheSameBook(koin, "audiobookshelf:$EBOOK", EBOOK_ID)
            val abs = registry.addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
            saveBooks(koin, abs, ebook(EBOOK))
            val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            assertEquals(listOf("Pride and Prejudice"), keeper.keep(abs.id))
            // Signed out of, but still in the registry: its books are gone and its clash row waits for the file.
            koin.get<ServerBooksLocalSource>().clearCache(abs.id)
            val work = registry.addServer("Work", ServerType.Storyteller, "http://work.test")
            saveBooks(koin, work, ebook(EBOOK))

            keeper.deleteNotKept(work.id)

            assertTrue(download.isFile)
        }
    }

    @Test
    fun `removing anyway never deletes a download the clash id of an already removed server still waits for`() {
        // QA-BUG-0342: as above (a decision on the same bytes makes the clash), but the server whose clash row waits for the file is gone from the registry altogether.
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val registry = koin.get<ServerRegistry>()
            val first = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
            saveBooks(koin, first, ebook(EBOOK))
            File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
            remove(koin, first)
            neverTheSameBook(koin, "audiobookshelf:$EBOOK", EBOOK_ID)
            val abs = registry.addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
            saveBooks(koin, abs, ebook(EBOOK))
            val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            assertEquals(listOf("Pride and Prejudice"), keeper.keep(abs.id))
            koin.get<ServerBooksLocalSource>().clearCache(abs.id)
            registry.removeServer(abs.id)
            val work = registry.addServer("Work", ServerType.Storyteller, "http://work.test")
            saveBooks(koin, work, ebook(EBOOK))

            keeper.deleteNotKept(work.id)

            assertTrue(download.isFile)
        }
    }

    @Test
    fun `removing anyway hashes a cache file once however many pending rows there are`() {
        // QA-BUG-0342 round 2: two removed servers each left a clash row for the same file; the file is hashed once, not once per row.
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val registry = koin.get<ServerRegistry>()
            val first = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
            saveBooks(koin, first, ebook(EBOOK))
            File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
            remove(koin, first)
            neverTheSameBook(koin, "audiobookshelf:$EBOOK", EBOOK_ID)
            val keeper = koin.get<KeepServerDownloads>()
            val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub")
            for (name in listOf("Audiobookshelf", "Second")) {
                val server = registry.addServer(name, ServerType.Audiobookshelf, "http://${name.lowercase()}.test")
                saveBooks(koin, server, ebook(EBOOK))
                download.writeBytes(EPUB_BYTES)
                full = true
                assertEquals(listOf("Pride and Prejudice"), keeper.keep(server.id))
                koin.get<ServerBooksLocalSource>().clearCache(server.id)
                registry.removeServer(server.id)
            }
            val work = registry.addServer("Work", ServerType.Storyteller, "http://work.test")
            saveBooks(koin, work, ebook(EBOOK))
            val rows = withProfile(koin) { koin.get<DeviceFilesDatabase>().observeAllDeviceFiles().first() }
                .filter { it.origin == DeviceFileEntity.ORIGIN_SERVER_DOWNLOAD }
            assertTrue(rows.size >= 2, "pending rows: ${rows.size}")
            real.hashed.clear()

            keeper.deleteNotKept(work.id)

            assertTrue(download.isFile)
            assertEquals(1, real.hashed.count { it == download.absolutePath }, "hashed: ${real.hashed}")
        }
    }

    @Test
    fun `removing anyway deletes a shared download once the last server listing it is removed`() = inGraph { real ->
        // QA-BUG-0346: the cache file stays while another server lists it (above); it goes with the last one.
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val a = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        val b = registry.addServer("Work", ServerType.Audiobookshelf, "http://work.test")
        saveBooks(koin, a, ebook(EBOOK))
        saveBooks(koin, b, ebook(EBOOK))
        val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }
        val keeper = koin.get<KeepServerDownloads>()
        remove(koin, a)
        assertTrue(download.isFile)

        assertEquals(emptyList(), keeper.keep(b.id))
        assertTrue(keeper.deleteNotKept(b.id))

        assertFalse(download.exists())
        withProfile(koin) {
            assertContentEquals(EPUB_BYTES, File(koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).single().filePath).readBytes())
        }
    }

    @Test
    fun `keeping a book copies the shared download when another server still lists it`() = inGraph { real ->
        // QA-BUG-0246: the reader cache names a download by uuid, so server B's copy must not vanish when A is removed.
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val a = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        val b = registry.addServer("Work", ServerType.Audiobookshelf, "http://work.test")
        saveBooks(koin, a, ebook(EBOOK))
        saveBooks(koin, b, ebook(EBOOK))
        val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }

        remove(koin, a)

        withProfile(koin) {
            val file = koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).single()
            assertContentEquals(EPUB_BYTES, File(file.filePath).readBytes())
        }
        assertTrue(download.isFile)
    }

    @Test
    fun `a copy that failed earlier is finished as a copy while another server still lists the download`() {
        // QA-BUG-0246 (round 3): the next start must not MOVE the shared cache file out from under server B.
        var full = false
        inGraph(libraryIsFull = { full }) { real ->
            val koin = real.koin
            val registry = koin.get<ServerRegistry>()
            val a = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
            val b = registry.addServer("Work", ServerType.Audiobookshelf, "http://work.test")
            saveBooks(koin, a, ebook(EBOOK))
            saveBooks(koin, b, ebook(EBOOK))
            val download = File(real.downloadsRoot, "${EBOOK}_ebook.epub").apply { writeBytes(EPUB_BYTES) }
            full = true
            val keeper = koin.get<KeepServerDownloads>()
            assertEquals(listOf("Pride and Prejudice"), keeper.keep(a.id))
            registry.removeServer(a.id)
            full = false

            keeper.finishPendingMoves()

            withProfile(koin) {
                val file = koin.get<DeviceFilesDatabase>().getDeviceFiles(EBOOK_ID).single()
                assertContentEquals(EPUB_BYTES, File(file.filePath).readBytes())
            }
            assertTrue(download.isFile, "server B's download stays")
        }
    }

    @Test
    fun `a store that cannot copy says why a shared download is not kept`() = inGraph(libraryCannotCopy = true) { real ->
        // The web moves files only: with server B listing the same download, A's book is named with the reason.
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val a = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        val b = registry.addServer("Work", ServerType.Audiobookshelf, "http://work.test")
        saveBooks(koin, a, ebook(EBOOK))
        saveBooks(koin, b, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)

        val notKept = koin.get<KeepServerDownloads>().keep(a.id)

        assertEquals(1, notKept.size)
        assertTrue(notKept.single().startsWith("Pride and Prejudice"), notKept.single())
        assertTrue("another server" in notKept.single(), notKept.single())
    }

    @Test
    fun `keeping reports each book as it goes`() = inGraph { real ->
        // QA-BUG-0245: a long removal says how far it is.
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, server, ebook(EBOOK), ebook(SECOND))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        File(real.downloadsRoot, "${SECOND}_ebook.epub").writeBytes(EPUB_BYTES + 1)
        val steps = mutableListOf<Pair<Int, Int>>()

        koin.get<KeepServerDownloads>().keep(server.id) { done, total -> steps += done to total }

        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), steps)
    }

    @Test
    fun `removing anyway leaves a download and its audio that another server still lists`() = inGraph { real ->
        // Given two servers listing the same book, whose shared download stopped at 2 of 3 tracks
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val home = registry.addServer("Home", ServerType.Audiobookshelf, "http://home.test")
        val work = registry.addServer("Work", ServerType.Audiobookshelf, "http://work.test")
        saveBooks(koin, home, audiobook(AUDIOBOOK, tracks = 3))
        saveBooks(koin, work, audiobook(AUDIOBOOK, tracks = 3))
        val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
        listOf("01", "02").forEach { name -> File(folder, name).writeBytes(byteArrayOf(1, 2, 3)) }
        val keeper = koin.get<KeepServerDownloads>()
        assertEquals(listOf("The Story of Pocahontas"), keeper.keep(home.id))

        // When Home is removed anyway
        assertTrue(keeper.deleteNotKept(home.id))

        // Then Work's download and prepared audio stay
        assertEquals(2, folder.list()!!.size)
        assertTrue(real.serverDownloads.preparedAudioDeleted.isEmpty())
    }

    @Test
    fun `files that could not be deleted are reported and unfinished leftovers go`() = inGraph { real ->
        // Given an unfinished audiobook that cannot be deleted, and a never-finished ebook download's leftover
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
        saveBooks(koin, server, audiobook(AUDIOBOOK, tracks = 3), ebook(NOT_DOWNLOADED))
        val folder = File(real.downloadsRoot, "${AUDIOBOOK}_audiobook").apply { mkdirs() }
        listOf("01", "02").forEach { name -> File(folder, name).writeBytes(byteArrayOf(1, 2, 3)) }
        val leftover = File(real.downloadsRoot, "${NOT_DOWNLOADED}_ebook.part").apply { mkdirs(); File(this, "x").writeBytes(byteArrayOf(9)) }
        real.serverDownloads.undeletable = setOf(AUDIOBOOK)
        val keeper = koin.get<KeepServerDownloads>()
        keeper.keep(server.id)

        // When
        val allDeleted = keeper.deleteNotKept(server.id)

        // Then
        assertFalse(allDeleted)
        assertFalse(leftover.exists())
    }

    @Test
    fun `adding the server again shows each kept book once`() = inGraph { real ->
        // Given a removed server whose book was kept
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val first = registry.addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, first, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        remove(koin, first)

        // When it is added again, downloaded again and removed again
        val again = registry.addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, again, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        remove(koin, again)

        // Then the server's copy and the library book are one linked book, and there is one library book
        withProfile(koin) {
            val links = koin.get<BookLinksDatabase>().getLinks().filter { it.deletedAt == null }
            assertEquals(listOf(listOf("library:$EBOOK_ID", "storyteller:$EBOOK")), links.map { it.members })
            assertEquals(1, koin.get<LibraryBooksDatabase>().countLibraryBooksWithDeviceFiles())
        }
    }

    // ---- a person's decision and the files a person keeps (fp-sources fix round)

    @Test
    fun `a kept copy the person said is not the same book stays its own book and moves nothing`() = keptNextToDecidedLibraryBook("never")

    @Test
    fun `a kept copy the person unlinked stays its own book and moves nothing`() = keptNextToDecidedLibraryBook("unlinked")

    private fun keptNextToDecidedLibraryBook(decision: String) = inGraph { real ->
        // Given a library book kept from Storyteller, and an Audiobookshelf copy of the same file the person decided about
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val home = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        saveBooks(koin, home, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        remove(koin, home)
        val abs = registry.addServer("Audiobookshelf", ServerType.Audiobookshelf, "http://abs.test")
        saveBooks(koin, abs, ebook(ABS_ITEM))
        File(real.downloadsRoot, "${ABS_ITEM}_ebook.epub").writeBytes(EPUB_BYTES)
        withProfile(koin) { koin.get<PositionDatabase>().upsertPosition(SignOutOfEverythingTest.TestPosition(ABS_ITEM, libraryBookId = null)) }
        neverTheSameBook(koin, "audiobookshelf:$ABS_ITEM", EBOOK_ID, decision)

        // When
        remove(koin, abs)

        // Then the copy is a library book of its own, the first book is as it was, and both files are kept
        withProfile(koin) {
            val links = koin.get<BookLinksDatabase>().getLinks().filter { it.deletedAt == null }.map { it.members.toSet() }
            assertTrue(setOf("library:$EBOOK_ID", "storyteller:$EBOOK") in links, "the first link stays")
            val own = links.single { "audiobookshelf:$ABS_ITEM" in it }.single { it.startsWith("library:") }.removePrefix("library:")
            assertTrue(own != EBOOK_ID, "the copy is its own book")
            assertNull(koin.get<PositionDatabase>().getPositionByBookUuid(EBOOK_ID), "nothing moved into the other book")
            assertEquals(own, koin.get<PositionDatabase>().getPositionByBookUuid(own)?.libraryBookId)
            val files = koin.get<DeviceFilesDatabase>().observeAllDeviceFiles().first()
            assertEquals(setOf(EBOOK_ID, own), files.map { it.libraryBookId }.toSet())
            files.forEach { file -> assertTrue(File(file.filePath).isFile) }
        }
    }

    @Test
    fun `two copies with the same ebook and different audiobooks keep both audiobooks`() = inGraph { real ->
        // Given
        val koin = real.koin
        val registry = koin.get<ServerRegistry>()
        val first = registry.addServer("Home", ServerType.Storyteller, "http://home.test")
        saveBooks(koin, first, ebookAndAudiobook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        File(File(real.downloadsRoot, "${EBOOK}_audiobook").apply { mkdirs() }, "01").writeBytes(byteArrayOf(1, 1, 1))
        remove(koin, first)
        val second = registry.addServer("Work", ServerType.Storyteller, "http://work.test")
        saveBooks(koin, second, ebookAndAudiobook(SECOND))
        File(real.downloadsRoot, "${SECOND}_ebook.epub").writeBytes(EPUB_BYTES)
        File(File(real.downloadsRoot, "${SECOND}_audiobook").apply { mkdirs() }, "01").writeBytes(byteArrayOf(2, 2, 2))

        // When the second server is removed and its downloads cleared, as "remove anyway" does
        val keeper = koin.get<KeepServerDownloads>()
        assertEquals(emptyList(), keeper.keep(second.id))
        keeper.deleteNotKept(second.id)

        // Then both audiobooks are still on the device
        withProfile(koin) {
            val tracks = koin.get<DeviceFilesDatabase>().observeAllDeviceFiles().first()
                .filter { it.mediaType == "audiobook" }
                .map { file -> File(file.filePath).listFiles()!!.single().readBytes().toList() }
            assertEquals(setOf(listOf<Byte>(1, 1, 1), listOf<Byte>(2, 2, 2)), tracks.toSet())
        }
    }

    @Test
    fun `a kept book's read aloud place is carried on a retry after the files were moved`() = inGraph { real ->
        // Given a book kept once, with the crash happening before its place was carried
        val koin = real.koin
        val server = koin.get<ServerRegistry>().addServer("Storyteller", ServerType.Storyteller, "http://storyteller.test")
        saveBooks(koin, server, ebook(EBOOK))
        File(real.downloadsRoot, "${EBOOK}_ebook.epub").writeBytes(EPUB_BYTES)
        val preferences = koin.get<Preferences>()
        preferences.putString(PreferencesKey.UserScoped(PROFILE, PreferencesKey.ReadAloudSentencePlace(server.id, EBOOK).name), "place")
        val carried = PreferencesKey.UserScoped(PROFILE, PreferencesKey.ReadAloudSentencePlace(LOCAL_SERVER_ID, EBOOK_ID).name)
        val keeper = koin.get<KeepServerDownloads>()
        assertEquals(emptyList(), keeper.keep(server.id))
        assertEquals("place", preferences.getStringOrNull(carried))
        preferences.remove(carried)

        // When the keep is tried again, the files already out of the reader cache
        assertEquals(emptyList(), keeper.keep(server.id))

        // Then
        assertEquals("place", preferences.getStringOrNull(carried))
    }

    /** What the person's "not the same book" (or a plain Unlink, [decision] `unlinked`) leaves for a copy and a library book. */
    private suspend fun neverTheSameBook(koin: Koin, copyKey: String, libraryId: String, decision: String = "never") = withProfile(koin) {
        val pair = listOf(copyKey, "library:$libraryId").sorted().joinToString("|")
        koin.get<BookLinksDatabase>().write(BookLinkWrite(decisions = listOf(BookLinkDecisionEntity(pair, decision, "2026-11-14T00:00:00Z"))))
    }

    private suspend fun remove(koin: Koin, server: ServerConfig) {
        // What Settings > Libraries > Remove does (ServerManagementViewModel.onRemoveClick).
        assertEquals(emptyList(), koin.get<KeepServerDownloads>().keep(server.id))
        koin.get<LogoutUseCase>().invoke(server.id)
        koin.get<ServerRegistry>().removeServer(server.id)
    }

    private suspend fun saveBooks(koin: Koin, server: ServerConfig, vararg books: (ServerConfig) -> ServerBook) {
        koin.get<ServerBooksLocalSource>().saveBooks(server.id, books.map { it(server) })
    }

    private fun ebook(uuid: String): (ServerConfig) -> ServerBook = { server ->
        ServerBook(
            uuid = uuid, serverId = server.id, title = "Pride and Prejudice", description = "A novel",
            coverUrl = null, authors = listOf("Jane Austen"), narrators = emptyList(), series = emptyList(),
            tags = emptyList(), hasEbook = true, hasAudiobook = false, hasReadaloud = false,
            ebookFilepath = "/api/v2/books/$uuid/files?format=ebook", serverType = server.type,
        )
    }

    private fun ebookAndAudiobook(uuid: String): (ServerConfig) -> ServerBook = { server ->
        ServerBook(
            uuid = uuid, serverId = server.id, title = "Pride and Prejudice", description = null,
            coverUrl = null, authors = listOf("Jane Austen"), narrators = emptyList(), series = emptyList(),
            tags = emptyList(), hasEbook = true, hasAudiobook = true, hasReadaloud = false,
            ebookFilepath = "/api/v2/books/$uuid/files?format=ebook", audiobookFilepath = "/api/items/$uuid/file/1", serverType = server.type,
        )
    }

    private fun audiobook(uuid: String, tracks: Int = 1): (ServerConfig) -> ServerBook = { server ->
        ServerBook(
            uuid = uuid, serverId = server.id, title = "The Story of Pocahontas", description = null,
            coverUrl = null, authors = listOf("Charles Dudley Warner"), narrators = emptyList(), series = emptyList(),
            tags = emptyList(), hasEbook = false, hasAudiobook = true, hasReadaloud = false,
            audiobookFilepath = (1..tracks).joinToString("|") { "/api/items/$uuid/file/$it" }, serverType = server.type,
        )
    }

    private suspend fun <T> withProfile(koin: Koin, block: suspend () -> T): T =
        koin.get<ProfileDatabaseSession>().withProfile(PROFILE, block)

    private fun inGraph(libraryIsFull: () -> Boolean = { false }, libraryCannotCopy: Boolean = false, test: suspend (RealAppGraph) -> Unit) {
        RealAppGraph(libraryIsFull = libraryIsFull, libraryCannotCopy = libraryCannotCopy).use { real ->
            runBlocking {
                withTimeout(30_000L) {
                    val users = real.koin.get<UserRegistry>()
                    users.createProfile(PROFILE, "A", null)
                    users.setActiveProfile(PROFILE)
                    test(real)
                }
            }
        }
    }

    private companion object {
        const val PROFILE = "a"
        const val EBOOK = "28e9a7b6-6b2f-4ca7-94d2-f58df28e4046"
        const val SECOND = "56da9b5a-21a7-4d54-895c-ee7aa1057d39"
        const val ABS_ITEM = "li_abs1"
        const val NOT_DOWNLOADED = "abcd9632-5b88-4936-b070-98baac812c0f"
        const val AUDIOBOOK = "567b8e58-1001-45ec-ba26-7f8a422f4552"
        val EPUB_BYTES = CatalogueTestEpub.BYTES

        // Stage S3: a kept book has the id its file names, the one an import of the same file gets.
        private fun sha256(bytes: ByteArray) = okio.Buffer().write(bytes).sha256().hex()
        private fun idOf(hash: String, algorithm: String) = BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace(PROFILE), algorithm, hash)
        fun ebookId(bytes: ByteArray) = idOf(sha256(bytes), "sha-256-v1")

        /** Tracks saved as 01, 02... with no extension, as Audiobookshelf's are: the track-list hash names their lines 0001. 0002. */
        fun audiobookId(tracks: List<ByteArray>) = idOf(
            sha256(tracks.mapIndexed { i, bytes -> "${(i + 1).toString().padStart(4, '0')}.\t${bytes.size}\t${sha256(bytes)}" }.joinToString("\n").encodeToByteArray()),
            "tracks-sha-256-v1",
        )

        val EBOOK_ID = ebookId(EPUB_BYTES)
        val SECOND_ID = ebookId(EPUB_BYTES + 1)
        val TWELVE_TRACKS_ID = audiobookId((1..12).map { n -> byteArrayOf(n.toByte(), 7, 7) })
        val THREE_TRACKS_ID = audiobookId(List(3) { byteArrayOf(4, 5, 6) })
    }
}

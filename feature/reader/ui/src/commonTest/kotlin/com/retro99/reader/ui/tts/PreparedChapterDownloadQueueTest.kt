package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.ByteString.Companion.encodeUtf8
import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Step 4 on the device: what the row learns the cloud holds, and what pressing
 * Download does. The engine is a recorder here -- `PreparedAudioDownloadTest`
 * proves the real one -- so what is under test is the discovery, the decision,
 * the verification and the install.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreparedChapterDownloadQueueTest {

    private val root = createTestDirectory("prepared-download")
    private val storeRoot = (root / "store").apply { mkdirs() }
    private val inbox = (root / "inbox").apply { mkdirs() }
    private val sourceRoot = (root / "source").apply { mkdirs() }
    private val audio = (root / "sentence.m4a").apply { writeBytes(ByteArray(1_200) { 7 }) }
    private val store = testPreparedStore(storeRoot)
    private val archive = TtsPreparedChapterArchive()
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val faster = PreparedVoiceSettings("system", null, 1.5f, 1f)
    private val id = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "chapter-one.xhtml")

    @AfterTest fun cleanup() { root.deleteRecursively() }

    // -----------------------------------------------------------------------
    // What the device learns
    // -----------------------------------------------------------------------

    @Test
    fun `a chapter the cloud holds for the current settings is offered with its size`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))

        val audio = assertNotNull(fixture.queue.cloudAudioFor(id, settings))

        assertEquals(packed.length(), audio.sizeBytes)
        assertTrue(audio.forCurrentSettings)
        assertEquals(PreparedChapterDownloadState.AvailableInCloud, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `a chapter the cloud holds for other settings is found and says so`() = runTest {
        val packed = packOnAnotherDevice(faster)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, faster)))

        val audio = assertNotNull(fixture.queue.cloudAudioFor(id, settings, listOf(faster to "Faster")))

        assertFalse(
            audio.forCurrentSettings,
            "the path carries a hash of the settings, so this is all the device can know",
        )
        assertEquals(
            PreparedChapterDownloadState.AvailableInCloud,
            fixture.queue.stateOf(id, settings, listOf(faster to "Faster")),
        )
        fixture.stop()
    }

    @Test
    fun `cloud voice candidate names the matching other-voice copy`() = runTest {
        val f1 = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        val packed = packOnAnotherDevice(f1)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, f1)))

        val audio = assertNotNull(fixture.queue.cloudAudioFor(id, settings, listOf(f1 to "F1")))

        assertEquals("F1", audio.voiceLabel)
        fixture.stop()
    }

    @Test
    fun `a copy at settings no known voice would write is not offered`() = runTest {
        val savedF1 = PreparedVoiceSettings("supertonic:f1", "model-old", 1.2f, 1f)
        val installedF1 = PreparedVoiceSettings("supertonic:f1", "model-current", 1f, 1f)
        val packed = packOnAnotherDevice(savedF1)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, savedF1)))

        assertNull(fixture.queue.cloudAudioFor(id, settings, listOf(installedF1 to "F1")))
        fixture.stop()
    }

    @Test
    fun `named other-voice offer does not make automatic cloud preparation download it`() = runTest {
        val f1 = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        val packed = packOnAnotherDevice(f1)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, f1)))

        assertEquals("F1", fixture.queue.cloudAudioFor(id, settings, listOf(f1 to "F1"))?.voiceLabel)
        assertNull(fixture.queue.exactCloudFileForPreparation(id, settings))
        assertFalse(fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), automatic = true))
        assertTrue(fixture.transfers.downloads.isEmpty())
        fixture.stop()
    }

    @Test
    fun `a version two copy of a known voice is never offered or fetched`() = runTest {
        val fixture = fixture(cloudFiles = listOf(bookFile(), versionTwoFile(settings)))
        val known = listOf(settings to "System")

        assertNull(fixture.queue.cloudAudioFor(id, settings, known))
        assertEquals(PreparedChapterDownloadState.NotInCloud, fixture.queue.download(id, settings, known))
        assertTrue(fixture.transfers.downloads.isEmpty())
        fixture.stop()
    }

    @Test
    fun `a version two copy that sorts first does not hide another voice's current copy`() = runTest {
        val f1 = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        val current = chapterFile(packOnAnotherDevice(f1), f1)
        val stale = versionTwoFile(settings, current.relativePath.substringBeforeLast('/') + "/0000.zip")
        val known = listOf(settings to "System", f1 to "F1")
        val fixture = fixture(cloudFiles = listOf(bookFile(), stale, current))

        assertEquals("F1", fixture.queue.cloudAudioFor(id, settings, known)?.voiceLabel)
        fixture.queue.download(id, settings, known)

        assertEquals(current.relativePath, assertNotNull(fixture.transfers.downloads.singleOrNull()).relativePath)
        fixture.stop()
    }

    @Test
    fun `the exact current copy still wins over another voice's current copy`() = runTest {
        val f1 = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        val mine = chapterFile(packOnAnotherDevice(settings), settings)
        val other = chapterFile(packOnAnotherDevice(f1), f1)
        val known = listOf(settings to "System", f1 to "F1")
        val fixture = fixture(cloudFiles = listOf(bookFile(), other, mine))

        assertTrue(assertNotNull(fixture.queue.cloudAudioFor(id, settings, known)).forCurrentSettings)
        fixture.queue.download(id, settings, known)

        assertEquals(mine.relativePath, assertNotNull(fixture.transfers.downloads.singleOrNull()).relativePath)
        fixture.stop()
    }

    @Test
    fun `when the cloud holds both the one for the current settings is chosen`() = runTest {
        val mine = packOnAnotherDevice(settings)
        val other = packOnAnotherDevice(faster)
        val fixture = fixture(
            cloudFiles = listOf(bookFile(), chapterFile(other, faster), chapterFile(mine, settings)),
        )

        fixture.queue.download(id, settings)

        assertEquals(
            archive.relativePath(id.chapterHref, settings),
            assertNotNull(fixture.transfers.downloads.singleOrNull()).relativePath,
        )
        fixture.stop()
    }

    @Test
    fun `two chapters with the same settings download to their own inbox files`() = runTest {
        val two = id.copy(chapterHref = "chapter-two.xhtml")
        val fixture = fixture(
            cloudFiles = listOf(
                bookFile(),
                chapterFile(packOnAnotherDevice(settings), settings),
                chapterFile(packOnAnotherDevice(settings, href = two.chapterHref), settings, href = two.chapterHref),
            ),
        )

        fixture.queue.download(id, settings)
        fixture.queue.download(two, settings)

        assertEquals(2, fixture.transfers.downloads.map { it.destinationPath }.distinct().size)
        fixture.stop()
    }

    @Test
    fun `two books with the same chapter path download to their own inbox files and each installs its own bytes`() = runTest {
        val other = id.copy(bookId = OTHER_BOOK_ID)
        val packedOne = packOnAnotherDevice(settings)
        val packedOther = packOnAnotherDevice(settings, chapterId = other, fill = 9)
        val fixture = fixture(
            cloudFiles = listOf(bookFile(), chapterFile(packedOne)),
            otherBookFiles = listOf(chapterFile(packedOther)),
        )

        fixture.queue.download(id, settings)
        fixture.queue.download(other, settings)

        val (one, two) = fixture.transfers.downloads
        assertEquals(one.relativePath, two.relativePath, "both books hold the chapter at one path")
        assertTrue(one.destinationPath != two.destinationPath, "each book downloads to its own inbox file")
        // Both are in flight at once: the engine writes each book's bytes before either installs.
        packedOne.copyTo(one.destinationPath.toPath(), overwrite = true)
        packedOther.copyTo(two.destinationPath.toPath(), overwrite = true)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertEquals(PreparedChapterState.Ready(1_200), store.state(other, settings))
        assertContentEqualsBytes(ByteArray(1_200) { 7 }, (store.chapterDirectory(id) / "${KEY_ONE}.m4a").readBytes())
        assertContentEqualsBytes(ByteArray(1_200) { 9 }, (store.chapterDirectory(other) / "${KEY_ONE}.m4a").readBytes())
        fixture.stop()
    }

    @Test
    fun `a refused archive in one book leaves the same chapter path in another book downloadable`() = runTest {
        val other = id.copy(bookId = OTHER_BOOK_ID)
        val packedOne = packOnAnotherDevice(settings)
        val packedOther = packOnAnotherDevice(settings, chapterId = other, fill = 9)
        val fixture = fixture(
            cloudFiles = listOf(bookFile(), chapterFile(packedOne)),
            otherBookFiles = listOf(chapterFile(packedOther)),
        )
        fixture.queue.download(id, settings)
        val refused = fixture.transfers.downloads.single().destinationPath.toPath()
        refused.writeBytes(packedOne.readBytes().copyOfRange(0, 40))
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()
        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, fixture.queue.stateOf(id, settings))

        assertEquals(PreparedChapterDownloadState.AvailableInCloud, fixture.queue.stateOf(other, settings))
        assertEquals(PreparedChapterDownloadState.Downloading, fixture.queue.download(other, settings))
        packedOther.copyTo(fixture.transfers.downloads.last().destinationPath.toPath(), overwrite = true)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(PreparedChapterState.Ready(1_200), store.state(other, settings))
        assertContentEqualsBytes(ByteArray(1_200) { 9 }, (store.chapterDirectory(other) / "${KEY_ONE}.m4a").readBytes())
        fixture.stop()
    }

    @Test
    fun `another chapter's audio is never mistaken for this one`() = runTest {
        val packed = packOnAnotherDevice(settings, href = "chapter-two.xhtml")
        val fixture = fixture(
            cloudFiles = listOf(
                bookFile(),
                chapterFile(packed, settings, href = "chapter-two.xhtml"),
            ),
        )

        assertNull(fixture.queue.cloudAudioFor(id, settings))
        assertEquals(PreparedChapterDownloadState.NotInCloud, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `the book's own backup is not prepared audio`() = runTest {
        val fixture = fixture(cloudFiles = listOf(bookFile()))

        assertNull(fixture.queue.cloudAudioFor(id, settings))
        fixture.stop()
    }

    @Test
    fun `a chapter already on this device needs no download`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        prepareLocally(settings)

        assertEquals(PreparedChapterDownloadState.Installed, fixture.queue.stateOf(id, settings))
        assertEquals(PreparedChapterDownloadState.Installed, fixture.queue.download(id, settings))
        assertTrue(fixture.transfers.downloads.isEmpty())
        fixture.stop()
    }

    @Test
    fun `a chapter deleted from this phone only can be fetched from the cloud again`() = runTest {
        // The designer's answer 8: "Delete from this phone" is the store's local removal.
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        prepareLocally(settings)
        assertEquals(PreparedChapterDownloadState.Installed, fixture.queue.stateOf(id, settings))

        store.delete(id)

        assertEquals(PreparedChapterDownloadState.AvailableInCloud, fixture.queue.stateOf(id, settings))
        assertEquals(PreparedChapterDownloadState.Downloading, fixture.queue.download(id, settings))
        assertEquals(1, fixture.transfers.downloads.size)
        fixture.stop()
    }

    @Test
    fun `no cloud account means nothing is in the cloud as far as the row is concerned`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)), snapshot = null)

        assertEquals(PreparedChapterDownloadState.NotInCloud, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `a catalogue book's chapter is never looked for in the cloud`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        val catalogue = PreparedChapterId("remote-book", "storyteller-1", "chapter-one.xhtml")

        assertNull(fixture.queue.cloudAudioFor(catalogue, settings))
        assertEquals(
            PreparedChapterDownloadState.NotInCloud,
            fixture.queue.stateOf(catalogue, settings),
        )
        fixture.stop()
    }

    // -----------------------------------------------------------------------
    // Downloading and installing
    // -----------------------------------------------------------------------

    @Test
    fun `an exact copy uploaded after the last sync is found by refreshing the book list`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile()))
        fixture.transfers.freshFiles = listOf(bookFile(), chapterFile(packed))

        val found = fixture.queue.exactCloudFileForPreparation(id, settings)

        assertEquals(archive.relativePath(id.chapterHref, settings), found?.relativePath)
        assertEquals(1, fixture.transfers.refreshCount)
        fixture.stop()
    }

    @Test
    fun `a cloud file list refresh that hangs is capped at five seconds`() = runTest {
        val fixture = fixture(cloudFiles = listOf(bookFile()))
        fixture.transfers.refreshAction = { awaitCancellation() }
        val result = async { fixture.queue.exactCloudFileForPreparation(id, settings) }
        runCurrent()

        advanceTimeBy(4_999)
        assertTrue(result.isActive)
        advanceTimeBy(1)
        assertNull(result.await())
        assertEquals(1, fixture.transfers.refreshCount)
        fixture.stop()
    }

    @Test
    fun `a signed out profile skips cloud list refresh`() = runTest {
        val fixture = fixture(cloudFiles = listOf(bookFile()), snapshot = null)

        assertNull(fixture.queue.exactCloudFileForPreparation(id, settings))
        assertEquals(0, fixture.transfers.refreshCount)
        fixture.stop()
    }

    @Test
    fun `the runner can install a verified exact cloud copy instead of generating it`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.transfers.completeDownloadWith(packed)

        val installed = fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE))

        assertTrue(installed)
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertEquals(1, fixture.transfers.downloads.size)
        fixture.stop()
    }

    @Test
    fun `an old French Supertonic cloud copy is not installed for a French book`() = runTest {
        val supertonic = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f)
        val packed = packOnAnotherDevice(supertonic)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, supertonic)))
        fixture.transfers.completeDownloadWith(packed)

        val french = supertonic.forBook("fr")
        assertFalse(fixture.queue.prepareFromCloud(id, french, listOf(KEY_ONE), automatic = true))
        assertNull(fixture.queue.cloudAudioFor(id, french, listOf(french to "F1")))
        assertTrue(fixture.transfers.downloads.isEmpty())
        assertEquals(PreparedChapterState.NotPrepared, store.state(id, french))
        fixture.stop()
    }

    @Test
    fun `automatic cloud preparation does not download on a metered connection`() = runTest {
        // QA-BUG-0309
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, settings)), metered = true)
        fixture.transfers.completeDownloadWith(packed)

        assertFalse(fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), automatic = true))
        assertTrue(fixture.transfers.downloads.isEmpty())
        // A download the person asked for still goes ahead.
        assertTrue(fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)))
        fixture.stop()
    }

    @Test
    fun `a French Supertonic cloud copy made with its language installs and is ready`() = runTest {
        val french = PreparedVoiceSettings("supertonic:f1", "model-1", 1f, 1f).forBook("fr")
        val packed = packOnAnotherDevice(french)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, french)))
        fixture.transfers.completeDownloadWith(packed)

        assertTrue(fixture.queue.prepareFromCloud(id, french, listOf(KEY_ONE), automatic = true))
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, french))
        fixture.stop()
    }

    @Test
    fun `an exact cloud install for an automatic job receives automatic provenance`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.transfers.completeDownloadWith(packed)

        val installed = fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), automatic = true)

        assertTrue(installed)
        assertTrue(store.isPreparedAutomatically(id))
        fixture.stop()
    }

    @Test
    fun `a cloud archive whose keys differ from the book is discarded without replacing local audio`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        store.begin(id, settings, listOf(KEY_TWO))
        store.add(id, KEY_TWO, audio, 1_200)

        val installed = fixture.queue.prepareFromCloud(id, settings, listOf(KEY_TWO))

        assertFalse(installed)
        assertEquals(PreparedChapterState.Partial(1, 1), store.state(id, settings))
        assertEquals(1, fixture.transfers.downloads.size)
        fixture.stop()
    }

    @Test
    fun `a cloud install whose book is deleted after its last check writes nothing`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val writes = TtsPreparedChapterWriteCoordinator()
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)), writes = writes)
        fixture.transfers.completeDownloadWith(packed)
        var checks = 0

        // RA-42 round 3: the delete lands between the last canInstall and the write.
        val installed = fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), canInstall = {
            checks += 1
            if (checks == 3) writes.replaceBook(id.bookId) { store.deleteBook(id.bookId) }
            true
        })

        assertEquals(3, checks)
        assertFalse(installed)
        assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
        fixture.stop()
    }

    @Test
    fun `cloud install refusal while a chapter is in use preserves the local chapter`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        store.begin(id, settings, listOf(KEY_TWO))
        store.add(id, KEY_TWO, audio, 1_200)
        fixture.transfers.completeDownloadWith(packed)

        val installed = fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), canInstall = { false })

        assertFalse(installed)
        assertEquals(PreparedChapterState.Partial(1, 1), store.state(id, settings))
        fixture.stop()
    }

    @Test
    fun `a stalled cloud download falls back after thirty seconds without progress`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        val result = async { fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)) }
        runCurrent()

        advanceTimeBy(29_999)
        assertTrue(result.isActive)
        advanceTimeBy(1)
        assertFalse(result.await())
        fixture.stop()
    }

    @Test
    fun `cancel during cloud download cancels its transfer`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        val result = async { fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)) }
        runCurrent()

        result.cancelAndJoin()

        assertEquals(1, fixture.transfers.cancelledTransfers)
        fixture.stop()
    }

    @Test
    fun `an install intent and its inbox survive the next process startup sweep`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        val result = async { fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)) }
        runCurrent()
        val intent = (inbox / "install-intent.json")
        assertTrue(intent.isFile())

        val restarted = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        restarted.queue.discardUninstalledDownloads()

        assertTrue(intent.isFile())
        result.cancelAndJoin()
        fixture.stop()
        restarted.stop()
    }

    @Test
    fun `a verified inbox archive is installed after restart without downloading again`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.transfers.completeDownloadWith(packed)
        val reachedInstall = CompletableDeferred<Unit>()
        val releaseInstall = CompletableDeferred<Unit>()
        var installChecks = 0
        val firstProcess = async {
            fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE), canInstall = {
                if (++installChecks == 1) {
                    true
                } else {
                    reachedInstall.complete(Unit)
                    releaseInstall.await()
                    false
                }
            })
        }
        runCurrent()
        reachedInstall.await()

        val restarted = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        restarted.queue.discardUninstalledDownloads()
        val recovered = async { restarted.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)) }
        runCurrent()

        assertTrue(recovered.isCompleted, "restart verifies and installs the archived download")
        assertTrue(recovered.await())
        assertEquals(0, restarted.transfers.downloads.size)
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        releaseInstall.complete(Unit)
        assertFalse(firstProcess.await())
        fixture.stop()
        restarted.stop()
    }

    @Test
    fun `a downloaded chapter is verified installed and plays instantly`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))

        assertEquals(PreparedChapterDownloadState.Downloading, fixture.queue.download(id, settings))
        val download = assertNotNull(fixture.transfers.downloads.singleOrNull())
        assertEquals(PARROT_CLOUD_SERVER_ID, download.serverId)
        assertEquals(BOOK_ID, download.libraryBookId)
        assertEquals(PREPARED_AUDIO_MEDIA_TYPE, download.mediaType)
        // The engine puts the bytes where it was told; here, the test does.
        packed.copyTo(download.destinationPath.toPath(), overwrite = true)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertTrue(store.isFromCloud(id), "a manual cloud Download records the source device")
        assertEquals(PreparedChapterDownloadState.Installed, fixture.queue.stateOf(id, settings))
        assertTrue(inbox.listFiles()!!.isEmpty(), "the archive existed only to be unpacked")
        fixture.stop()
    }

    @Test
    fun `a chapter made for other settings installs and the store says what it is for`() = runTest {
        val packed = packOnAnotherDevice(faster)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed, faster)))

        fixture.queue.download(id, settings, listOf(faster to "Faster"))
        packed.copyTo(assertNotNull(fixture.transfers.downloads.singleOrNull()).destinationPath.toPath(), true)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        // Exactly what the row already says for local audio prepared for
        // other settings.
        assertEquals(
            PreparedChapterState.OtherSettings(faster, true, 1, 1),
            store.state(id, settings),
        )
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, faster))
        fixture.stop()
    }

    @Test
    fun `a rejected archive is never installed and leaves nothing behind`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))

        fixture.queue.download(id, settings)
        val destination = assertNotNull(fixture.transfers.downloads.singleOrNull()).destinationPath.toPath()
        // Truncated: the bytes passed the engine's hash check in this test's
        // world, and the archive's own checks still have to catch it.
        destination.writeBytes(packed.readBytes().copyOfRange(0, 40))
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
        assertEquals(
            PreparedChapterDownloadState.FailedArchiveRejected,
            fixture.queue.stateOf(id, settings),
        )
        assertTrue(inbox.listFiles()!!.isEmpty())
        assertTrue(
            systemFileSystem.listRecursively(storeRoot).none { file -> file.name.startsWith("unpack-") },
            "no staging folder survives a rejection",
        )
        fixture.stop()
    }

    @Test
    fun `an installed chapter asks the row to read again exactly once`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.queue.download(id, settings)
        packed.copyTo(fixture.transfers.downloads.single().destinationPath.toPath(), overwrite = true)
        testScheduler.advanceUntilIdle()
        val before = fixture.refreshes.count

        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertEquals(1, fixture.refreshes.count - before, "one refresh for the one install")
        fixture.stop()
    }

    @Test
    fun `a refused archive asks the row to read again as well`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.queue.download(id, settings)
        fixture.transfers.downloads.single().destinationPath.toPath()
            .writeBytes(packed.readBytes().copyOfRange(0, 40))
        testScheduler.advanceUntilIdle()
        val before = fixture.refreshes.count

        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(
            PreparedChapterDownloadState.FailedArchiveRejected,
            fixture.queue.stateOf(id, settings),
        )
        assertEquals(1, fixture.refreshes.count - before, "the row must stop saying Downloading")
        fixture.stop()
    }

    @Test
    fun `a download that never arrives asks the row to read again`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.queue.download(id, settings)
        testScheduler.advanceUntilIdle()
        val before = fixture.refreshes.count

        fixture.transfers.settle("failed", lastError = "network")
        testScheduler.advanceUntilIdle()

        assertEquals(1, fixture.refreshes.count - before)
        fixture.stop()
    }

    @Test
    fun `the engine moving before the end reaches the row too`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.queue.download(id, settings)
        testScheduler.advanceUntilIdle()
        assertTrue(fixture.refreshes.count >= 1, "the queued row is news to the row")

        val before = fixture.refreshes.count
        fixture.transfers.settle("running")
        testScheduler.advanceUntilIdle()

        assertEquals(1, fixture.refreshes.count - before, "downloading is news as well")
        fixture.stop()
    }

    @Test
    fun `a rejected archive is not fetched again by itself`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))
        fixture.queue.download(id, settings)
        fixture.transfers.downloads.single().destinationPath.toPath().writeBytes(ByteArray(8))
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        val again = fixture.queue.download(id, settings)

        assertEquals(PreparedChapterDownloadState.FailedArchiveRejected, again)
        assertEquals(1, fixture.transfers.downloads.size, "once, not in a loop")
        fixture.stop()
    }

    @Test
    fun `an archive that already installed a chapter does not disturb it when a later one is refused`() = runTest {
        val good = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(good)))
        fixture.queue.download(id, settings)
        good.copyTo(fixture.transfers.downloads.single().destinationPath.toPath(), true)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()
        val installed = (store.chapterDirectory(id) / "${KEY_ONE}.m4a").readBytes()

        // A second, broken archive aimed at the same chapter.
        val broken = (root / "broken.zip").apply { writeBytes(ByteArray(12)) }
        fixture.queue.install(id, "tts-prepared/x/y.zip", broken)

        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertContentEqualsBytes(installed, (store.chapterDirectory(id) / "${KEY_ONE}.m4a").readBytes())
        fixture.stop()
    }

    @Test
    fun `no network ends in one state and the archive is not left behind`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))

        fixture.queue.download(id, settings)
        fixture.transfers.settle("failed", lastError = "connection reset")
        testScheduler.advanceUntilIdle()

        assertEquals(
            PreparedChapterDownloadState.FailedNoNetwork,
            fixture.queue.stateOf(id, settings),
        )
        assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
        assertTrue(inbox.listFiles()!!.isEmpty())
        fixture.stop()
    }

    @Test
    fun `a file gone from the cloud ends in its own state and queues nothing`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)), refuseEnqueue = true)

        val state = fixture.queue.download(id, settings)

        assertEquals(PreparedChapterDownloadState.FailedGoneFromCloud, state)
        assertTrue(inbox.listFiles()!!.isEmpty())
        fixture.stop()
    }

    @Test
    fun `a device with no room says so before fetching anything`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)), freeBytes = 100)

        assertEquals(PreparedChapterDownloadState.FailedDeviceFull, fixture.queue.stateOf(id, settings))
        assertEquals(PreparedChapterDownloadState.FailedDeviceFull, fixture.queue.download(id, settings))
        assertTrue(fixture.transfers.downloads.isEmpty())
        fixture.stop()
    }

    @Test
    fun `an archive left over from a previous run is thrown away rather than trusted`() = runTest {
        val fixture = fixture()
        val stale = (inbox / "deadbeef.zip").apply { writeBytes(ByteArray(10)) }

        fixture.queue.discardUninstalledDownloads()

        assertFalse(stale.exists())
        fixture.stop()
    }

    @Test
    fun `an old path only inbox file is deleted at start and the chapter is downloaded again`() = runTest {
        val packed = packOnAnotherDevice(settings)
        val old = (inbox / oldInboxName()).also { packed.copyTo(it) }
        val intent = writeOldIntent()
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packed)))

        fixture.queue.discardUninstalledDownloads()

        assertFalse(old.exists(), "a path-only leftover cannot be attributed to one book")
        assertFalse(intent.exists())
        fixture.transfers.completeDownloadWith(packed)
        assertTrue(fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)))
        assertEquals(1, fixture.transfers.downloads.size, "fetched again and never installed from the leftover")
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        fixture.stop()
    }

    @Test
    fun `the start sweep of old inbox files never deletes installed prepared audio`() = runTest {
        prepareLocally(settings)
        val installed = (store.chapterDirectory(id) / "${KEY_ONE}.m4a").readBytes()
        (inbox / oldInboxName()).writeBytes(ByteArray(10))
        writeOldIntent()
        val fixture = fixture(cloudFiles = listOf(bookFile(), chapterFile(packOnAnotherDevice(settings))))

        fixture.queue.discardUninstalledDownloads()

        assertTrue(inbox.listFiles()!!.isEmpty())
        assertEquals(PreparedChapterState.Ready(1_200), store.state(id, settings))
        assertContentEqualsBytes(installed, (store.chapterDirectory(id) / "${KEY_ONE}.m4a").readBytes())
        assertTrue(fixture.queue.prepareFromCloud(id, settings, listOf(KEY_ONE)))
        assertEquals(0, fixture.transfers.downloads.size)
        fixture.stop()
    }

    /** The name the inbox used before 2026-11-03: the chapter path alone, no book. */
    private fun oldInboxName() = archive.relativePath(id.chapterHref, settings).encodeUtf8().sha256().hex() + ".zip"

    private fun writeOldIntent(): Path {
        val json = Json { encodeDefaults = true }
        return (inbox / "install-intent.json").apply {
            writeText(
                buildJsonObject {
                    put("id", json.encodeToJsonElement(id))
                    put("settings", json.encodeToJsonElement(settings))
                    put("relativePath", archive.relativePath(id.chapterHref, settings))
                    put("destinationName", oldInboxName())
                }.toString(),
            )
        }
    }

    // -----------------------------------------------------------------------
    // Fixture
    // -----------------------------------------------------------------------

    /**
     * Builds a real archive the way another device would have, in a store of
     * its own, so what is downloaded here is a genuine packed chapter.
     */
    private fun packOnAnotherDevice(
        settings: PreparedVoiceSettings,
        href: String = id.chapterHref,
        chapterId: PreparedChapterId = id.copy(chapterHref = href),
        fill: Byte = 7,
    ): Path {
        val label = "${chapterId.hashCode()}-${settings.rate}"
        val otherDevice = testPreparedStore((sourceRoot / "device-$label").apply { mkdirs() })
        val sound = if (fill == 7.toByte()) audio else (root / "sentence-$fill.m4a").apply { writeBytes(ByteArray(1_200) { fill }) }
        otherDevice.begin(chapterId, settings, listOf(KEY_ONE))
        otherDevice.add(chapterId, KEY_ONE, sound, 1_200)
        otherDevice.markComplete(chapterId)
        val destination = (sourceRoot / "$label.zip")
        val packed = archive.pack(otherDevice.chapterDirectory(chapterId), destination)
        assertTrue(packed is PreparedArchiveResult.Packed, "got $packed")
        return destination
    }

    private fun prepareLocally(settings: PreparedVoiceSettings) {
        store.begin(id, settings, listOf(KEY_ONE))
        store.add(id, KEY_ONE, audio, 1_200)
        store.markComplete(id)
    }

    private fun TestScope.fixture(
        cloudFiles: List<CloudBookFileRecord> = emptyList(),
        otherBookFiles: List<CloudBookFileRecord> = emptyList(),
        snapshot: PreparedBackupAccountSnapshot? = snapshot(),
        freeBytes: Long = 100_000_000,
        refuseEnqueue: Boolean = false,
        writes: TtsPreparedChapterWriteCoordinator = TtsPreparedChapterWriteCoordinator(),
        metered: Boolean = false,
    ): Fixture {
        val manager = RecordingTransfers(cloudFiles, refuseEnqueue, otherBookFiles)
        val refreshes = Refreshes()
        val scope = CoroutineScope(coroutineContext + Job())
        return Fixture(
            scope = scope,
            queue = PreparedChapterDownloadQueue(
                store = store,
                archive = archive,
                inbox = inbox,
                transfers = manager,
                account = FakeAccount(snapshot),
                freeBytes = { freeBytes },
                scope = scope,
                onTransferChanged = refreshes::signal,
                writes = writes,
                onMeteredNetwork = { metered },
            ),
            transfers = manager,
            refreshes = refreshes,
        )
    }

    /** How many times the queue has asked the row to read again. */
    private class Refreshes {
        var count = 0
            private set

        fun signal() {
            count += 1
        }
    }

    private class Fixture(
        private val scope: CoroutineScope,
        val queue: PreparedChapterDownloadQueue,
        val transfers: RecordingTransfers,
        val refreshes: Refreshes,
    ) {
        fun stop() = scope.cancel()
    }

    private class FakeAccount(private val snapshot: PreparedBackupAccountSnapshot?) : PreparedBackupAccount {
        override suspend fun snapshot() = snapshot
    }

    private data class RecordedDownload(
        val serverId: String,
        val libraryBookId: String,
        val mediaType: String,
        val relativePath: String,
        val destinationPath: String,
    )

    private class RecordingTransfers(
        files: List<CloudBookFileRecord>,
        private val refuseEnqueue: Boolean,
        private val otherBookFiles: List<CloudBookFileRecord> = emptyList(),
    ) : BookFileTransferManager {
        private var files = files
        var freshFiles: List<CloudBookFileRecord>? = null
        var refreshCount = 0
        var refreshAction: suspend () -> Unit = {}
        private var completedArchive: ByteArray? = null
        var cancelledTransfers = 0
            private set
        val downloads = mutableListOf<RecordedDownload>()
        private val rows = MutableStateFlow(emptyList<BookFileTransfer>())

        fun completeDownloadWith(archive: Path) {
            completedArchive = archive.readBytes()
        }

        fun settle(state: String, lastError: String? = null) {
            rows.value = rows.value.map { row -> row.copy(state = state, lastError = lastError) }
        }

        override suspend fun enqueueAuxiliaryDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            relativePath: String,
            destinationPath: String,
        ): String {
            if (refuseEnqueue) error("No available cloud file was found for this book")
            downloads += RecordedDownload(serverId, libraryBookId, mediaType, relativePath, destinationPath)
            val transferId = "download-${downloads.size}"
            fun same(row: BookFileTransfer) = row.libraryBookId == libraryBookId && row.relativePath == relativePath
            rows.value = rows.value.filterNot(::same) + BookFileTransfer(
                transferId = transferId,
                serverId = serverId,
                libraryBookId = libraryBookId,
                direction = "download",
                mediaType = mediaType,
                state = "pending",
                bytesTransferred = 0,
                totalBytes = 0,
                attemptCount = 0,
                lastError = null,
                relativePath = relativePath,
            )
            completedArchive?.let { bytes ->
                destinationPath.toPath().writeBytes(bytes)
                rows.value = rows.value.map { row ->
                    if (same(row)) {
                        row.copy(state = "completed", bytesTransferred = bytes.size.toLong(), totalBytes = bytes.size.toLong())
                    } else {
                        row
                    }
                }
            }
            return transferId
        }

        override suspend fun cloudFilesFor(libraryBookId: String) =
            when (libraryBookId) {
                BOOK_ID -> files
                OTHER_BOOK_ID -> otherBookFiles
                else -> emptyList()
            }

        override suspend fun refreshCloudFilesFor(libraryBookId: String): Boolean {
            refreshCount++
            refreshAction()
            freshFiles?.let { files = it }
            return true
        }

        override suspend fun transfersFor(serverId: String, libraryBookId: String) =
            rows.value.filter { it.libraryBookId == libraryBookId }

        override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> =
            rows.map { list -> list.filter { it.libraryBookId == libraryBookId } }

        override fun supportsUpload(serverId: String) = true
        override fun supportsDownload(serverId: String) = true
        override fun supportsDeletion(serverId: String) = true

        override suspend fun enqueueUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            rightsAttestation: UploadRightsAttestation,
        ): String = error("not used")

        override suspend fun backupAll(
            serverId: String,
            rightsAttestation: UploadRightsAttestation,
        ) = BackupAllResult(0, 0)

        override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String) =
            error("not used")

        override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = Unit
        override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) = Unit
        override suspend fun invalidateCloudFile(cloudBookFileId: String) = Unit
        override suspend fun cancel(serverId: String, libraryBookId: String) = Unit
        override suspend fun cancelTransfer(transferId: String) {
            cancelledTransfers++
            settle("cancelled")
        }
        override suspend fun retry(transferId: String) = Unit
    }

    private fun assertContentEqualsBytes(expected: ByteArray, actual: ByteArray) {
        assertTrue(expected.contentEquals(actual), "the installed audio changed")
    }

    /** What a version-2 app wrote: the bare settings key, no "|v3". */
    private fun versionTwoFile(
        forSettings: PreparedVoiceSettings,
        path: String = archive.chapterPathPrefix(id.chapterHref) +
            "6:system0:100|100".encodeUtf8().sha256().hex() + ".zip",
    ) = chapterFile(audio, forSettings).copy(cloudBookFileId = "v2-$path", relativePath = path)

    private fun chapterFile(
        packed: Path,
        forSettings: PreparedVoiceSettings = settings,
        href: String = id.chapterHref,
    ) = CloudBookFileRecord(
        cloudBookFileId = "chapter-${packed.name}",
        mediaType = PREPARED_AUDIO_MEDIA_TYPE,
        relativePath = archive.relativePath(href, forSettings),
        fileName = "chapter.zip",
        status = "available",
        sizeBytes = packed.length(),
        contentHash = "c".repeat(64),
        contentHashAlgorithm = "sha-256-v1",
        remoteRevision = 1,
    )

    private companion object {
        const val BOOK_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_BOOK_ID = "22222222-2222-4222-8222-222222222222"
        val KEY_ONE = "a".repeat(64)
        val KEY_TWO = "d".repeat(64)

        fun bookFile() = CloudBookFileRecord(
            cloudBookFileId = "book-file",
            mediaType = "ebook",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = 1_000,
            contentHash = "b".repeat(64),
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
        )

        fun snapshot() = PreparedBackupAccountSnapshot(
            localProfileId = "profile-1",
            autoBackupEnabled = true,
            attestation = UploadRightsAttestation(
                attestedAt = "2026-10-10T00:00:00Z",
                tosVersion = "test",
                attestationVersion = "test",
            ),
        )
    }
}

package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.CloudRoom
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_BACKUP_OFF
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.reader.ui.reader.PreparedChapterBackupState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The last piece of Step 3: what actually hands a prepared chapter to the
 * transfer engine, and what it refuses to hand over. The engine itself is
 * proved in `PreparedAudioUploadTest`; here the engine is a recorder, and what
 * is under test is the decision, the packing and the two triggers.
 */
class PreparedChapterBackupQueueTest {

    private val root = createTestDirectory("prepared-backup")
    private val storeRoot = (root / "store").apply { mkdirs() }
    private val outbox = (root / "outbox").apply { mkdirs() }
    private val audio = (root / "sentence.m4a").apply { writeBytes(ByteArray(1_200) { 7 }) }
    private val store = testPreparedStore(storeRoot)
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val id = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "chapter-one.xhtml")

    @AfterTest fun cleanup() { root.deleteRecursively() }

    // -----------------------------------------------------------------------
    // Queued: the only state that hands work over
    // -----------------------------------------------------------------------

    @Test
    fun `a finished chapter is queued and reaches the engine as one more file of its book`() = runTest {
        val fixture = fixture()
        prepare(id, settings)

        val state = fixture.queue.backUp(id, settings)

        assertEquals(PreparedChapterBackupState.Queued, state)
        val upload = assertNotNull(fixture.transfers.uploads.singleOrNull())
        assertEquals(PARROT_CLOUD_SERVER_ID, upload.serverId)
        assertEquals(BOOK_ID, upload.libraryBookId)
        assertEquals(PREPARED_AUDIO_MEDIA_TYPE, upload.mediaType)
        // Hashes only, and the shape the server constrains relative_path to.
        assertTrue(
            upload.relativePath.matches(Regex("tts-prepared/[0-9a-f]{64}/[0-9a-f]{64}\\.zip")),
            upload.relativePath,
        )
        // The bytes handed over are a real packed archive in the outbox.
        val archive = upload.sourcePath.toPath()
        assertEquals(outbox.canonicalOrMissing(), archive.parent!!.canonicalOrMissing())
        assertEquals(archive.length(), upload.sizeBytes)
        assertTrue(archive.length() > 0)
        // The hash is the engine's business, not the reader's.
        assertEquals(null, upload.contentHash)
        fixture.stop()
    }

    @Test
    fun `the packed archive round-trips into another device's store`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)

        val archive = assertNotNull(fixture.transfers.uploads.singleOrNull()).sourcePath.toPath()
        val otherRoot = (root / "other-device").apply { mkdirs() }
        val other = testPreparedStore(otherRoot)
        val installed = TtsPreparedChapterArchive()
            .unpack(archive, id, other.chapterDirectory(id))

        assertTrue(installed is PreparedArchiveResult.Installed, "got $installed")
        assertEquals(PreparedChapterState.Ready(1_200), other.state(id, settings))
        fixture.stop()
    }

    @Test
    fun `queueing the same chapter twice packs it once more but the engine is handed the same file`() = runTest {
        val fixture = fixture()
        prepare(id, settings)

        fixture.queue.backUp(id, settings)
        val second = fixture.queue.backUp(id, settings)

        assertEquals(PreparedChapterBackupState.Queued, second)
        assertEquals(
            1,
            fixture.transfers.uploads.map { it.relativePath }.distinct().size,
            "the same settings are the same cloud file",
        )
        assertEquals(1, outbox.listFiles()!!.size, "and the same archive in the outbox")
        fixture.stop()
    }

    @Test
    fun `other settings are a different file`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        val faster = settings.copy(rate = 1.5f)
        prepare(id, faster)

        fixture.queue.backUp(id, faster)

        val upload = assertNotNull(fixture.transfers.uploads.singleOrNull())
        assertEquals(
            TtsPreparedChapterArchive().relativePath(id.chapterHref, faster),
            upload.relativePath,
        )
        fixture.stop()
    }

    // -----------------------------------------------------------------------
    // Every state that does not hand work over, and hands none over
    // -----------------------------------------------------------------------

    @Test
    fun `no cloud account queues nothing`() = runTest {
        val fixture = fixture(snapshot = null)
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `an account that must attest again is missing consent and is never asked`() = runTest {
        val fixture = fixture(snapshot = snapshot(attestation = null))
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.ConsentMissing, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `auto backup off queues nothing`() = runTest {
        val fixture = fixture(snapshot = snapshot(autoBackup = false))
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.BackupOff, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `mobile data waits for wifi`() = runTest {
        val fixture = fixture(unmetered = false)
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.WaitingForWifi, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `a book with no backup in the cloud waits for it`() = runTest {
        val fixture = fixture(cloudFiles = emptyList())
        prepare(id, settings)

        assertEquals(
            PreparedChapterBackupState.WaitingForBookBackup,
            fixture.queue.backUp(id, settings),
        )
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `books go first`() = runTest {
        val fixture = fixture(pendingBooks = 2)
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.WaitingForBooks, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `a chapter still being prepared is never packed or uploaded`() = runTest {
        val fixture = fixture()
        store.begin(id, settings, listOf(KEY_ONE, KEY_TWO))
        store.add(id, KEY_ONE, audio, 1_200)

        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
        assertTrue(outbox.listFiles()!!.isEmpty())
    }

    @Test
    fun `a chapter already in the cloud reads as backed up and is not sent again`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(
            cloudFiles = listOf(bookFile(), cloudFile(relativePath, PREPARED_AUDIO_MEDIA_TYPE)),
        )
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.BackedUp, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    @Test
    fun `a full allowance is permanent and queues nothing again`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(
            transfers = listOf(failedTransfer(relativePath, "quota_exceeded")),
        )
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.StorageFull, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty(), "storage full is one message, not a loop")
    }

    @Test
    fun `a full cloud allowance then room news retries the chapter once`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(
            transfers = listOf(failedTransfer(relativePath, "quota_exceeded")),
        )
        prepare(id, settings)
        assertEquals(PreparedChapterBackupState.StorageFull, fixture.queue.backUp(id, settings))
        assertTrue(fixture.transfers.uploads.isEmpty())

        fixture.queue.retryForRoom(CloudRoom.Freed)

        assertEquals(1, fixture.transfers.uploads.size)
        assertEquals(relativePath, fixture.transfers.uploads.single().relativePath)
        fixture.stop()
    }

    @Test
    fun `a chapter of a catalogue book has no cloud identity and is left alone`() = runTest {
        val fixture = fixture()
        val catalogue = PreparedChapterId("remote-book", "storyteller-1", "chapter-one.xhtml")
        prepare(catalogue, settings)

        assertEquals(
            PreparedChapterBackupState.NotApplicable,
            fixture.queue.backUp(catalogue, settings),
        )
        assertTrue(fixture.transfers.uploads.isEmpty())
    }

    // -----------------------------------------------------------------------
    // The app-start sweep
    // -----------------------------------------------------------------------

    @Test
    fun `the sweep offers every chapter prepared earlier and skips the unfinished one`() = runTest {
        val fixture = fixture()
        val second = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "chapter-two.xhtml")
        val unfinished = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "chapter-three.xhtml")
        prepare(id, settings)
        prepare(second, settings)
        store.begin(unfinished, settings, listOf(KEY_ONE, KEY_TWO))
        store.add(unfinished, KEY_ONE, audio, 1_200)

        fixture.queue.backUpEverythingPrepared()

        assertEquals(
            setOf(
                TtsPreparedChapterArchive().relativePath(id.chapterHref, settings),
                TtsPreparedChapterArchive().relativePath(second.chapterHref, settings),
            ),
            fixture.transfers.uploads.map { it.relativePath }.toSet(),
        )
        fixture.stop()
    }

    @Test
    fun `three chapters backed up together each keep their own archive in the outbox`() = runTest {
        val fixture = fixture()
        val chapters = listOf("chapter-one.xhtml", "chapter-two.xhtml", "chapter-three.xhtml")
            .map { PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, it) }
        chapters.forEach { prepare(it, settings) }

        fixture.queue.backUpEverythingPrepared()

        val uploads = fixture.transfers.uploads
        assertEquals(3, uploads.size)
        // Same settings for all three: the outbox name must not be the settings hash alone.
        assertEquals(3, uploads.map { it.sourcePath }.distinct().size, uploads.map { it.sourcePath }.toString())
        for (upload in uploads) {
            val archive = upload.sourcePath.toPath()
            assertTrue(archive.exists(), "the sweep kept ${archive.name}")
            assertEquals(upload.sizeBytes, archive.length(), "nothing overwrote ${archive.name}")
        }
        assertEquals(3, outbox.listFiles()!!.size)
        fixture.stop()
    }

    @Test
    fun `an upload an older build queued keeps its outbox file through the sweep`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val pending = failedTransfer(relativePath, "").copy(state = "pending", lastError = null, attemptCount = 0)
        val fixture = fixture(transfers = listOf(pending))
        prepare(id, settings)
        val legacy = (outbox / relativePath.substringAfterLast('/')).apply { systemFileSystem.write(this) { writeUtf8("old build") } }

        fixture.queue.backUpEverythingPrepared()

        assertTrue(legacy.exists(), "the old build's upload still reads ${legacy.name}")
        fixture.stop()
    }

    @Test
    fun `a chapter whose upload failed verification is offered again by the next sweep`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")))
        prepare(id, settings)

        fixture.queue.backUpEverythingPrepared()

        assertEquals(relativePath, fixture.transfers.uploads.singleOrNull()?.relativePath)
        fixture.stop()
    }

    @Test
    fun `verify failures are repeated three times with growing waits then left alone`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        var now = 0L
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), nowMs = { now })
        prepare(id, settings)
        val hour = 3_600_000L
        suspend fun sweep(at: Long): Int {
            now = at
            fixture.transfers.settle("failed", "verify_failed")
            fixture.queue.backUpEverythingPrepared()
            return fixture.transfers.uploads.size
        }

        assertEquals(1, sweep(0))
        assertEquals(1, sweep(hour - 1), "inside the first wait")
        assertEquals(2, sweep(hour))
        assertEquals(2, sweep(hour + 6 * hour - 1), "inside the second wait")
        assertEquals(3, sweep(7 * hour))
        assertEquals(3, sweep(1_000 * hour), "no fourth try, however late")
        fixture.stop()
    }

    @Test
    fun `a sweep during a retry keeps the count so the wait still holds`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        var now = 0L
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), nowMs = { now })
        prepare(id, settings)
        val hour = 3_600_000L

        fixture.queue.backUpEverythingPrepared()
        now = 10
        fixture.queue.backUpEverythingPrepared() // the retry is pending: a restart mid-retry
        now = hour - 1
        fixture.transfers.settle("failed", "verify_failed")
        val before = fixture.transfers.uploads.size
        fixture.queue.backUpEverythingPrepared()

        assertEquals(before, fixture.transfers.uploads.size, "still inside the first wait")
        fixture.stop()
    }

    @Test
    fun `a refused retry does not use up an attempt`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), refuseEnqueue = true)
        prepare(id, settings)

        fixture.queue.backUpEverythingPrepared()

        assertTrue(outbox.listFiles().orEmpty().none { it.name.endsWith(".verify") }, "nothing was queued, nothing counted")
        fixture.stop()
    }

    @Test
    fun `a count in the verify file beyond Int is read as a malformed file and the chapter is still tried`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), nowMs = { 0L })
        prepare(id, settings)
        fixture.queue.backUpEverythingPrepared()
        val sidecar = outbox.listFiles().orEmpty().single { it.name.endsWith(".verify") }
        val record = systemFileSystem.read(sidecar) { readUtf8() }.split(':')
        systemFileSystem.write(sidecar) { writeUtf8("4294967296:${record[1]}:${record[2]}") }
        fixture.transfers.settle("failed", "verify_failed")

        fixture.queue.backUpEverythingPrepared()

        assertEquals(2, fixture.transfers.uploads.size)
        fixture.stop()
    }

    @Test
    fun `a clock moved back does not hold a retry for long`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        var now = 100 * 3_600_000L
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), nowMs = { now })
        prepare(id, settings)

        fixture.queue.backUpEverythingPrepared()
        now = 0
        fixture.transfers.settle("failed", "verify_failed")
        fixture.queue.backUpEverythingPrepared()

        assertEquals(2, fixture.transfers.uploads.size)
        fixture.stop()
    }

    @Test
    fun `preparing the chapter again after the cap lets it try once more`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        var now = 0L
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "verify_failed")), nowMs = { now })
        prepare(id, settings)
        val hour = 3_600_000L
        for (at in listOf(0L, hour, 7 * hour, 100 * hour)) {
            now = at
            fixture.transfers.settle("failed", "verify_failed")
            fixture.queue.backUpEverythingPrepared()
        }
        assertEquals(3, fixture.transfers.uploads.size)

        val manifest = store.chapterDirectory(id) / "manifest.json"
        manifest.setLastModified(manifest.lastModified() + 5_000)
        now = 101 * hour
        fixture.transfers.settle("failed", "verify_failed")
        fixture.queue.backUpEverythingPrepared()

        assertEquals(4, fixture.transfers.uploads.size)
        fixture.stop()
    }

    @Test
    fun `the sweep on a metered network queues nothing and leaves no archive behind`() = runTest {
        val fixture = fixture(unmetered = false)
        prepare(id, settings)

        fixture.queue.backUpEverythingPrepared()

        assertTrue(fixture.transfers.uploads.isEmpty())
        assertTrue(outbox.listFiles()!!.isEmpty())
    }

    @Test
    fun `the sweep discards an archive whose chapter is gone`() = runTest {
        val fixture = fixture()
        val orphan = (outbox / "deadbeef.zip").apply { writeBytes(ByteArray(10)) }

        fixture.queue.backUpEverythingPrepared()

        assertFalse(orphan.exists(), "an archive with no chapter has nothing to be uploaded for")
    }

    // -----------------------------------------------------------------------
    // Deleting the chapter
    // -----------------------------------------------------------------------

    @Test
    fun `deleting the chapter cancels the upload and removes the cloud file`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        val relativePath = assertNotNull(fixture.transfers.uploads.singleOrNull()).relativePath

        fixture.queue.remove(id, settings)

        assertEquals(listOf(relativePath), fixture.transfers.cancelled)
        assertEquals(listOf(relativePath), fixture.transfers.deleted)
        assertTrue(outbox.listFiles()!!.isEmpty(), "and the packed archive goes with it")
        fixture.stop()
    }

    @Test
    fun `automatic local eviction keeps cloud copy but explicit delete still removes it`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        store.markPreparedAutomatically(id)
        fixture.queue.backUp(id, settings)
        val relativePath = assertNotNull(fixture.transfers.uploads.singleOrNull()).relativePath

        store.admitAutomaticBytes(1, PreparedChapterId("incoming", LOCAL_SERVER_ID, "incoming.xhtml"), null,
            id.chapterHref, automaticBudget = 0)

        assertTrue(store.state(id, settings) is PreparedChapterState.NotPrepared)
        assertTrue(fixture.transfers.deleted.isEmpty())
        fixture.queue.remove(id, settings)
        assertEquals(listOf(relativePath), fixture.transfers.deleted)
        fixture.stop()
    }

    @Test
    fun `deleting a chapter that was never backed up asks the server for nothing`() = runTest {
        val fixture = fixture(snapshot = null)
        prepare(id, settings)

        fixture.queue.remove(id, settings)

        assertTrue(fixture.transfers.cancelled.isEmpty())
        assertTrue(fixture.transfers.deleted.isEmpty())
    }

    // -----------------------------------------------------------------------
    // Analytics
    // -----------------------------------------------------------------------

    @Test
    fun `one event per outcome at the end with the size and nothing else`() = runTest {
        val fixture = fixture()
        prepare(id, settings)

        fixture.queue.backUp(id, settings)
        val upload = assertNotNull(fixture.transfers.uploads.singleOrNull())
        val archive = upload.sourcePath.toPath()
        // Nothing yet: the engine has not finished, so there is no outcome.
        assertTrue(fixture.analytics.events.isEmpty())
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        val event = assertNotNull(fixture.analytics.events.singleOrNull())
        assertEquals("tts_prepared_audio_backup_ended", event.name)
        assertEquals(
            mapOf(
                "operation" to "tts_prepared_audio_backup",
                "stage" to "ended",
                "outcome" to "completed",
                "size_bytes" to upload.sizeBytes,
            ),
            event.parameters,
        )
        assertFalse(archive.exists(), "an uploaded archive has done its job")
        fixture.stop()
    }

    @Test
    fun `a refusal is reported once with the server's reason and keeps no archive`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)

        fixture.transfers.settle("failed", lastError = "quota_exceeded")
        testScheduler.advanceUntilIdle()

        val event = assertNotNull(fixture.analytics.events.singleOrNull())
        assertEquals("quota_exceeded", event.parameters["outcome"])
        fixture.stop()
    }

    @Test
    fun `an engine that refuses before queueing is one event and no transfer`() = runTest {
        val fixture = fixture(refuseEnqueue = true)
        prepare(id, settings)

        val state = fixture.queue.backUp(id, settings)

        assertEquals(PreparedChapterBackupState.Failed, state)
        assertEquals("refused", assertNotNull(fixture.analytics.events.singleOrNull()).parameters["outcome"])
        assertTrue(outbox.listFiles()!!.isEmpty(), "nothing is left waiting for an upload that will not happen")
    }

    // -----------------------------------------------------------------------
    // Telling the row the engine has moved
    // -----------------------------------------------------------------------

    @Test
    fun `an upload that reaches its end asks the row to read again exactly once`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        testScheduler.advanceUntilIdle()
        val before = fixture.refreshes.count

        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(1, fixture.refreshes.count - before, "one refresh for the one end")
        fixture.stop()
    }

    @Test
    fun `a failed upload a full allowance and a cancelled one each ask once`() = runTest {
        for (end in listOf("failed" to null, "failed" to "quota_exceeded", "cancelled" to null)) {
            val fixture = fixture()
            prepare(id, settings)
            fixture.queue.backUp(id, settings)
            testScheduler.advanceUntilIdle()
            val before = fixture.refreshes.count

            fixture.transfers.settle(end.first, lastError = end.second)
            testScheduler.advanceUntilIdle()

            assertEquals(1, fixture.refreshes.count - before, "$end")
            fixture.stop()
            store.delete(id)
            outbox.listFiles()?.forEach { it.deleteQuietly() }
        }
    }

    @Test
    fun `the row is told even with no analytics at all`() = runTest {
        val fixture = fixture(withAnalytics = false)
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        testScheduler.advanceUntilIdle()
        val before = fixture.refreshes.count

        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        assertEquals(1, fixture.refreshes.count - before, "the row does not depend on analytics")
        assertTrue(fixture.analytics.events.isEmpty(), "and no event was invented for it")
        fixture.stop()
    }

    @Test
    fun `the engine moving before the end reaches the row too`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        testScheduler.advanceUntilIdle()
        // The queued row the engine wrote is itself a change the row had not seen.
        assertTrue(fixture.refreshes.count >= 1, "queued is news to the row")

        val beforeRunning = fixture.refreshes.count
        fixture.transfers.settle("running")
        testScheduler.advanceUntilIdle()
        assertEquals(1, fixture.refreshes.count - beforeRunning, "uploading is news as well")

        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()
        assertEquals(beforeRunning + 2, fixture.refreshes.count)
        fixture.stop()
    }

    @Test
    fun `an account without upload consent is an end the row is told about`() = runTest {
        val fixture = fixture(snapshot = snapshot(attestation = null))
        prepare(id, settings)

        val state = fixture.queue.backUp(id, settings)

        assertEquals(PreparedChapterBackupState.ConsentMissing, state)
        assertEquals(1, fixture.refreshes.count)
        fixture.stop()
    }

    @Test
    fun `an engine that refuses before queueing is an end the row is told about`() = runTest {
        val fixture = fixture(refuseEnqueue = true)
        prepare(id, settings)

        assertEquals(PreparedChapterBackupState.Failed, fixture.queue.backUp(id, settings))
        assertEquals(1, fixture.refreshes.count)
        fixture.stop()
    }

    // --- may this phone claim it: the backup's own rule, with the chapter taken as done ---

    @Test
    fun `a chapter not prepared yet can be backed up when every condition holds`() = runTest {
        val fixture = fixture()

        assertTrue(fixture.queue.canBackUp(id, settings))
        assertEquals(emptyList(), fixture.transfers.uploads, "asking never uploads")
        fixture.stop()
    }

    @Test
    fun `no consent backup off a metered network or a book not backed up each mean no`() = runTest {
        val cases = listOf(
            "consent" to fixture(snapshot = snapshot(attestation = null)),
            "add new books automatically" to fixture(snapshot = snapshot(autoBackup = false)),
            "unmetered network" to fixture(unmetered = false),
            "book backed up" to fixture(cloudFiles = emptyList()),
            "signed in" to fixture(snapshot = null),
        )
        for ((condition, fixture) in cases) {
            assertFalse(fixture.queue.canBackUp(id, settings), condition)
            fixture.stop()
        }
    }

    @Test
    fun `a catalogue book is never backed up so never claimable`() = runTest {
        val fixture = fixture()

        assertFalse(fixture.queue.canBackUp(PreparedChapterId(BOOK_ID, "catalogue", "chapter-one.xhtml"), settings))
        fixture.stop()
    }

    // --- the end of a chapter's backup, which is when its claim is given back -------------

    @Test
    fun `a queued upload's end is reported once with its book and path when it settles`() = runTest {
        for (end in listOf("completed", "failed", "cancelled")) {
            val ends = mutableListOf<Pair<String, String>>()
            val fixture = fixture(onBackupEnded = { book, path -> ends += book to path })
            prepare(id, settings)
            fixture.queue.backUp(id, settings)
            testScheduler.advanceUntilIdle()
            assertEquals(emptyList(), ends, "not before the upload ends")

            fixture.transfers.settle(end)
            testScheduler.advanceUntilIdle()

            assertEquals(
                listOf(BOOK_ID to TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)),
                ends,
                end,
            )
            fixture.stop()
            store.delete(id)
            outbox.listFiles()?.forEach { it.deleteQuietly() }
        }
    }

    @Test
    fun `a chapter that is not uploaded at all ends its backup at once`() = runTest {
        val ends = mutableListOf<Pair<String, String>>()
        val fixture = fixture(unmetered = false, onBackupEnded = { book, path -> ends += book to path })
        prepare(id, settings)

        fixture.queue.backUp(id, settings)

        assertEquals(listOf(BOOK_ID to TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)), ends)
        fixture.stop()
    }

    // -----------------------------------------------------------------------
    // The user deleted the book's audio from Parrot Cloud (fix run F1)
    // -----------------------------------------------------------------------

    @Test
    fun `holding a book cancels its waiting upload and drops its archive`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        assertEquals(PreparedChapterBackupState.Queued, fixture.queue.backUp(id, settings))

        fixture.queue.holdBook(BOOK_ID)

        assertEquals(listOf("transfer-1"), fixture.transfers.cancelledTransfers)
        assertTrue(outbox.listFiles().orEmpty().none { it.name.endsWith(".zip") }, "${outbox.listFiles()}")
        fixture.stop()
    }

    @Test
    fun `after the hold neither the sweep nor room news nor a restart sends the book again`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.queue.holdBook(BOOK_ID)
        testScheduler.advanceUntilIdle()

        fixture.queue.backUpEverythingPrepared()
        fixture.queue.retryForRoom(CloudRoom.Freed)
        assertEquals(1, fixture.transfers.uploads.size, "only the upload from before the hold")
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.stateOf(id, settings))
        fixture.stop()

        // A new queue over the same store and outbox is the app started again.
        val restarted = fixture(transfers = listOf(failedTransfer(TtsPreparedChapterArchive().relativePath(id.chapterHref, settings), "quota_exceeded")))
        restarted.queue.backUpEverythingPrepared()
        restarted.queue.retryForRoom(CloudRoom.Freed)
        assertTrue(restarted.transfers.uploads.isEmpty(), "${restarted.transfers.uploads}")
        restarted.stop()
    }

    @Test
    fun `a chapter asked for before the hold and finishing after it neither clears the flag nor uploads`() = runTest {
        val fixture = fixture()
        // The Listen-sheet tap, before the delete on any device.
        fixture.queue.liftHold(BOOK_ID)
        fixture.queue.holdBook(BOOK_ID)

        // The queued job finishing after the delete: it never asks the server again, and the
        // server refuses its upload because the book's flag is set.
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("failed", lastError = PREPARED_AUDIO_BACKUP_OFF)
        testScheduler.advanceUntilIdle()
        fixture.queue.backUpEverythingPrepared()

        assertEquals(listOf("$BOOK_ID:false:uploads=0"), fixture.switch.calls, "only the tap asked the server")
        assertEquals(1, fixture.transfers.uploads.size, "only the refused try: ${fixture.transfers.uploads}")
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `a tap after the hold clears the flag and backs up every held chapter of the book`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        prepare(chapterTwo, settings)
        prepare(otherBook, settings, otherAudio)
        fixture.queue.holdBook(BOOK_ID)
        fixture.queue.holdBook(OTHER_BOOK_ID)

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(listOf("$BOOK_ID:false:uploads=0"), fixture.switch.calls, "the flag is cleared before any upload")
        assertEquals(listOf(BOOK_ID, BOOK_ID), fixture.transfers.uploads.map { it.libraryBookId })
        val marks = outbox.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".held") }
        assertTrue(marks.isNotEmpty() && marks.all { it.startsWith(OTHER_BOOK_ID) }, "the other book stays held: $marks")
        fixture.stop()
    }

    @Test
    fun `a tap on a book whose backup was never off backs nothing up again`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "quota_exceeded")), switchWasOff = false)
        prepare(id, settings)

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(listOf("$BOOK_ID:false:uploads=0"), fixture.switch.calls, "the tap still clears the flag")
        assertTrue(fixture.transfers.uploads.isEmpty(), "a full allowance keeps its own rule")
        fixture.stop()
    }

    @Test
    fun `a lift sends again only the held chapters of the book`() = runTest {
        val twoPath = TtsPreparedChapterArchive().relativePath(chapterTwo.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(twoPath, "quota_exceeded")))
        prepare(id, settings)
        fixture.queue.holdBook(BOOK_ID)
        prepare(chapterTwo, settings)

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(
            listOf(TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)),
            fixture.transfers.uploads.map { it.relativePath },
            "chapter two was not held: its full allowance waits for room as before",
        )
        fixture.stop()
    }

    @Test
    fun `a held chapter refused for room before the delete still waits for room after the tap`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(transfers = listOf(failedTransfer(relativePath, "quota_exceeded")))
        prepare(id, settings)
        fixture.queue.holdBook(BOOK_ID)

        fixture.queue.liftHold(BOOK_ID)

        assertTrue(fixture.transfers.uploads.isEmpty(), "only a finished upload is set aside by the lift")
        fixture.stop()
    }

    @Test
    fun `a tap after the hold backs up again a chapter whose earlier upload had finished`() = runTest {
        // The usual case on a device: the chapter was backed up, then the user deleted the book's
        // audio from Parrot Cloud. Its finished transfer stays, but the cloud file is gone.
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()
        fixture.queue.holdBook(BOOK_ID)

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(2, fixture.transfers.uploads.size, "the first backup and the one after the tap")
        fixture.stop()
    }

    @Test
    fun `a tap right after the delete reads the cloud files afresh before backing up`() = runTest {
        // The delete removes the cloud rows but this device's mirror lists them until it syncs.
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(
            cloudFiles = listOf(bookFile(), cloudFile(relativePath, PREPARED_AUDIO_MEDIA_TYPE)),
            cloudFilesAfterRefresh = listOf(bookFile()),
        )
        prepare(id, settings)
        fixture.queue.holdBook(BOOK_ID)

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(1, fixture.transfers.uploads.size, "${fixture.transfers.uploads}")
        fixture.stop()
    }

    @Test
    fun `a tap on another device after the delete backs up again its finished chapter whose file is gone`() = runTest {
        // Device B: it backed the chapter up earlier; device A deleted the book's audio and set the
        // flag. B has no mark and no refusal, only a finished transfer.
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(2, fixture.transfers.uploads.size, "the first backup and the one after the tap")
        fixture.stop()
    }

    @Test
    fun `a tap on another device does not repeat a finished chapter whose file is still listed`() = runTest {
        val relativePath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
        val fixture = fixture(cloudFilesAfterRefresh = listOf(bookFile(), cloudFile(relativePath, PREPARED_AUDIO_MEDIA_TYPE)))
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(1, fixture.transfers.uploads.size, "${fixture.transfers.uploads}")
        fixture.stop()
    }

    @Test
    fun `a sweep does not upload again a finished chapter whose file is gone`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("completed")
        testScheduler.advanceUntilIdle()

        fixture.queue.backUpEverythingPrepared()

        assertEquals(1, fixture.transfers.uploads.size, "only the lift looks past a finished transfer")
        fixture.stop()
    }

    @Test
    fun `a clear that fails at the tap leaves the chapter held and is not asked again`() = runTest {
        val fixture = fixture(switchFails = true)
        prepare(id, settings)
        fixture.queue.holdBook(BOOK_ID)

        fixture.queue.liftHold(BOOK_ID)
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.backUp(id, settings))
        fixture.queue.backUpEverythingPrepared()

        assertTrue(fixture.transfers.uploads.isEmpty(), "${fixture.transfers.uploads}")
        assertEquals(1, fixture.switch.failures, "one try, at the tap")
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `a backup off refusal drops the archive holds the chapter and is never retried`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        assertEquals(PreparedChapterBackupState.Queued, fixture.queue.backUp(id, settings))

        fixture.transfers.settle("failed", lastError = PREPARED_AUDIO_BACKUP_OFF)
        testScheduler.advanceUntilIdle()

        val names = outbox.listFiles().orEmpty().map { it.name }
        assertTrue(names.none { it.endsWith(".zip") || it.endsWith(".verify") }, "$names")
        assertEquals(1, names.count { it.endsWith(".$ACCOUNT_A.held") }, "$names")
        fixture.queue.backUpEverythingPrepared()
        fixture.queue.retryForRoom(CloudRoom.Freed)
        assertEquals(1, fixture.transfers.uploads.size, "only the refused upload")
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `a tap after a backup off refusal uploads the chapter again`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.transfers.settle("failed", lastError = PREPARED_AUDIO_BACKUP_OFF)
        testScheduler.advanceUntilIdle()

        fixture.queue.liftHold(BOOK_ID)

        assertEquals(2, fixture.transfers.uploads.size, "the refused upload and the one after the tap")
        fixture.stop()
    }

    @Test
    fun `a cloud link with no account id yet backs nothing up and keeps the archive`() = runTest {
        val fixture = fixture(snapshot = snapshot(cloudUserId = ""))
        prepare(id, settings)
        val archive = (outbox / "${BOOK_ID}_${TtsPreparedChapterArchive().relativePath(id.chapterHref, settings).replace('/', '_')}")
            .apply { systemFileSystem.write(this) { writeUtf8("packed earlier") } }

        fixture.queue.backUp(id, settings)
        fixture.queue.backUp(id, settings)
        fixture.queue.backUpEverythingPrepared()
        fixture.queue.liftHold(BOOK_ID)

        assertTrue(fixture.transfers.uploads.isEmpty(), "${fixture.transfers.uploads}")
        assertTrue(fixture.switch.calls.isEmpty(), "${fixture.switch.calls}")
        assertTrue(archive.exists(), "${outbox.listFiles()}")
        fixture.stop()
    }

    @Test
    fun `a hold under one account never blocks another account`() = runTest {
        val first = fixture()
        prepare(id, settings)
        first.queue.holdBook(BOOK_ID)
        first.stop()

        val other = fixture(snapshot = snapshot(cloudUserId = ACCOUNT_B))
        assertEquals(PreparedChapterBackupState.Queued, other.queue.stateOf(id, settings))
        other.queue.backUpEverythingPrepared()
        assertEquals(1, other.transfers.uploads.size)
        other.stop()

        // Back under the first account, after the other account's sweep: still held.
        val again = fixture()
        again.queue.backUpEverythingPrepared()
        assertTrue(again.transfers.uploads.isEmpty(), "${again.transfers.uploads}")
        assertEquals(PreparedChapterBackupState.NotApplicable, again.queue.stateOf(id, settings))
        again.stop()
    }

    @Test
    fun `holding a book leaves other books alone`() = runTest {
        val fixture = fixture()
        val other = PreparedChapterId("22222222-2222-4222-8222-222222222222", LOCAL_SERVER_ID, "chapter-one.xhtml")
        prepare(id, settings)
        prepare(other, settings)

        fixture.queue.holdBook(BOOK_ID)
        fixture.queue.backUpEverythingPrepared()

        assertEquals(listOf(other.bookId), fixture.transfers.uploads.map { it.libraryBookId })
        fixture.stop()
    }

    // -----------------------------------------------------------------------
    // Two books with the same chapter href and voice (naming fix, 2026-11-03)
    // -----------------------------------------------------------------------

    private val otherBook = PreparedChapterId(OTHER_BOOK_ID, LOCAL_SERVER_ID, id.chapterHref)
    private val chapterTwo = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "chapter-two.xhtml")
    private val otherAudio = (root / "other-sentence.m4a").apply { writeBytes(ByteArray(1_500) { 9 }) }
    private val sharedPath = TtsPreparedChapterArchive().relativePath(id.chapterHref, settings)
    private val pathOnlyName = sharedPath.replace('/', '_')

    private fun pending(libraryBookId: String, transferId: String) =
        failedTransfer(sharedPath, "").copy(transferId = transferId, libraryBookId = libraryBookId, state = "pending", lastError = null, attemptCount = 0)

    @Test
    fun `two books with the same chapter href and voice get separate archives and separate held marks`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        prepare(otherBook, settings, otherAudio)

        fixture.queue.backUp(id, settings)
        fixture.queue.backUp(otherBook, settings)

        val sources = fixture.transfers.uploads.map { it.sourcePath }
        assertEquals(2, sources.distinct().size, "one archive per book: $sources")
        sources.forEach { assertTrue(it.toPath().exists(), "$it is still in the outbox") }
        fixture.queue.holdBook(BOOK_ID)
        fixture.queue.holdBook(OTHER_BOOK_ID)
        val held = outbox.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".held") }
        assertEquals(2, held.size, "$held")
        assertEquals(1, held.count { it.startsWith(BOOK_ID) }, "$held")
        assertEquals(1, held.count { it.startsWith(OTHER_BOOK_ID) }, "$held")
        fixture.stop()
    }

    @Test
    fun `uploading one book's chapter never sends the other book's bytes and targets its own book`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        prepare(otherBook, settings, otherAudio)

        fixture.queue.backUp(id, settings)
        fixture.queue.backUp(otherBook, settings)

        val (first, second) = fixture.transfers.uploads
        assertEquals(BOOK_ID, first.libraryBookId)
        assertEquals(OTHER_BOOK_ID, second.libraryBookId)
        // The engine refuses a source whose size is not the one declared; the other book's audio is longer.
        assertEquals(first.sizeBytes, first.sourcePath.toPath().length(), "the first book's archive was overwritten")
        val installed = TtsPreparedChapterArchive()
            .unpack(first.sourcePath.toPath(), id, testPreparedStore((root / "other-device").apply { mkdirs() }).chapterDirectory(id))
        assertTrue(installed is PreparedArchiveResult.Installed, "got $installed")
        fixture.stop()
    }

    @Test
    fun `holding one book leaves the other book's same-path chapter queued and uploadable`() = runTest {
        val fixture = fixture()
        prepare(id, settings)
        prepare(otherBook, settings, otherAudio)
        fixture.queue.backUp(id, settings)
        fixture.queue.backUp(otherBook, settings)
        val (held, kept) = fixture.transfers.uploads

        fixture.queue.holdBook(BOOK_ID)
        fixture.queue.backUpEverythingPrepared()

        assertEquals(listOf("transfer-1"), fixture.transfers.cancelledTransfers)
        assertFalse(held.sourcePath.toPath().exists(), "the held book's archive is dropped")
        assertTrue(kept.sourcePath.toPath().exists(), "the other book's archive stays")
        assertEquals(kept.sizeBytes, kept.sourcePath.toPath().length())
        assertEquals(PreparedChapterBackupState.Queued, fixture.queue.stateOf(otherBook, settings))
        assertEquals(PreparedChapterBackupState.NotApplicable, fixture.queue.stateOf(id, settings))
        fixture.stop()
    }

    @Test
    fun `an old archive of one book only is renamed to its book's name at start`() = runTest {
        val fixture = fixture(transfers = listOf(pending(BOOK_ID, "old-upload")))
        prepare(id, settings)
        val old = (outbox / pathOnlyName).apply { systemFileSystem.write(this) { writeUtf8("old build") } }
        val oldCount = (outbox / "$pathOnlyName.verify").apply { systemFileSystem.write(this) { writeUtf8("1:5:6") } }

        fixture.queue.backUpEverythingPrepared()

        assertFalse(old.exists(), "${outbox.listFiles()}")
        assertFalse(oldCount.exists(), "${outbox.listFiles()}")
        // The upload that read the old file is stopped; the sweep queues the chapter from the renamed one.
        assertEquals(listOf("old-upload"), fixture.transfers.cancelledTransfers)
        val upload = assertNotNull(fixture.transfers.uploads.singleOrNull())
        assertEquals(BOOK_ID, upload.libraryBookId)
        assertTrue(upload.sourcePath.toPath().name.startsWith(BOOK_ID), upload.sourcePath)
        assertTrue(upload.sourcePath.toPath().exists())
        assertEquals("1:5:6", systemFileSystem.read(outbox / (upload.sourcePath.toPath().name + ".verify")) { readUtf8() })
        fixture.stop()
    }

    @Test
    fun `an old archive two books share is dropped and each book is packed again from its own chapter`() = runTest {
        val fixture = fixture(transfers = listOf(pending(BOOK_ID, "old-a"), pending(OTHER_BOOK_ID, "old-b")))
        prepare(id, settings)
        prepare(otherBook, settings, otherAudio)
        val old = (outbox / pathOnlyName).apply { systemFileSystem.write(this) { writeUtf8("whose?") } }

        fixture.queue.backUpEverythingPrepared()

        assertFalse(old.exists(), "${outbox.listFiles()}")
        assertEquals(setOf("old-a", "old-b"), fixture.transfers.cancelledTransfers.toSet())
        val uploads = fixture.transfers.uploads
        assertEquals(setOf(BOOK_ID, OTHER_BOOK_ID), uploads.map { it.libraryBookId }.toSet())
        assertEquals(2, uploads.map { it.sourcePath }.distinct().size, "$uploads")
        uploads.forEach { assertEquals(it.sizeBytes, it.sourcePath.toPath().length(), it.sourcePath) }
        // The prepared chapters used for playback are untouched.
        assertTrue(store.state(id, settings) is PreparedChapterState.Ready)
        assertTrue(store.state(otherBook, settings) is PreparedChapterState.Ready)
        fixture.stop()
    }

    @Test
    fun `an old unkeyed held mark is deleted at the sweep and the server decides`() = runTest {
        val fixture = fixture(transfers = listOf(pending(OTHER_BOOK_ID, "old-b")))
        prepare(id, settings)
        prepare(otherBook, settings, otherAudio)
        // What Q4 left on the phone: the held book's mark from before marks had an account, and an archive two books share.
        val mark = (outbox / "${BOOK_ID}_$pathOnlyName.held").apply { systemFileSystem.write(this) { writeUtf8("") } }
        val old = (outbox / pathOnlyName).apply { systemFileSystem.write(this) { writeUtf8("whose?") } }

        fixture.queue.backUpEverythingPrepared()

        assertFalse(old.exists(), "${outbox.listFiles()}")
        assertFalse(mark.exists(), "${outbox.listFiles()}")
        assertTrue(outbox.listFiles().orEmpty().none { it.name.endsWith(".held") }, "no mark moved to the account: ${outbox.listFiles()}")
        assertEquals(setOf(BOOK_ID, OTHER_BOOK_ID), fixture.transfers.uploads.map { it.libraryBookId }.toSet())
        assertTrue(store.state(id, settings) is PreparedChapterState.Ready)
        fixture.stop()
    }

    // -----------------------------------------------------------------------
    // Fixture
    // -----------------------------------------------------------------------

    private fun prepare(id: PreparedChapterId, settings: PreparedVoiceSettings, sound: Path = audio) {
        store.begin(id, settings, listOf(KEY_ONE))
        store.add(id, KEY_ONE, sound, sound.length())
        store.markComplete(id)
    }

    private fun TestScope.fixture(
        snapshot: PreparedBackupAccountSnapshot? = snapshot(),
        unmetered: Boolean = true,
        cloudFiles: List<CloudBookFileRecord> = listOf(bookFile()),
        transfers: List<BookFileTransfer> = emptyList(),
        pendingBooks: Int = 0,
        refuseEnqueue: Boolean = false,
        withAnalytics: Boolean = true,
        onBackupEnded: (String, String) -> Unit = { _, _ -> },
        nowMs: () -> Long = { 0L },
        switchFails: Boolean = false,
        cloudFilesAfterRefresh: List<CloudBookFileRecord>? = null,
        switchWasOff: Boolean = true,
    ): Fixture {
        val manager = RecordingTransfers(cloudFiles, transfers, pendingBooks, refuseEnqueue, cloudFilesAfterRefresh)
        val switch = RecordingSwitch(manager, switchFails, switchWasOff)
        val analytics = RecordingAnalytics()
        val refreshes = Refreshes()
        // The queue's own scope, so a test can end the outcome watcher it
        // starts. Production's watcher waits for the engine, which here only
        // finishes when a test says so.
        val scope = CoroutineScope(coroutineContext + Job())
        return Fixture(
            scope = scope,
            queue = PreparedChapterBackupQueue(
                store = store,
                archive = TtsPreparedChapterArchive(),
                outbox = outbox,
                transfers = manager,
                account = FakeAccount(snapshot),
                network = FakeNetwork(unmetered),
                scope = scope,
                analytics = analytics.takeIf { withAnalytics },
                onTransferChanged = refreshes::signal,
                onBackupEnded = onBackupEnded,
                nowMs = nowMs,
                backupSwitch = switch,
            ),
            transfers = manager,
            switch = switch,
            analytics = analytics,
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
        val queue: PreparedChapterBackupQueue,
        val transfers: RecordingTransfers,
        val switch: RecordingSwitch,
        val analytics: RecordingAnalytics,
        val refreshes: Refreshes,
    ) {
        /** Ends the outcome watcher, which otherwise waits for the engine. */
        fun stop() = scope.cancel()
    }

    private class FakeAccount(private val snapshot: PreparedBackupAccountSnapshot?) : PreparedBackupAccount {
        override suspend fun snapshot() = snapshot
    }

    /** The server's per-book switch; each call notes how many uploads the engine had been handed by then. */
    private class RecordingSwitch(
        private val transfers: RecordingTransfers,
        private val fails: Boolean,
        private val wasOff: Boolean,
    ) : PreparedAudioBackupSwitch {
        val calls = mutableListOf<String>()
        var failures = 0

        override suspend fun setBackupOff(cloudBookId: String, off: Boolean): Boolean {
            if (fails) {
                failures++
                error("offline")
            }
            calls += "$cloudBookId:$off:uploads=${transfers.uploads.size}"
            return wasOff
        }
    }

    private class FakeNetwork(private val unmetered: Boolean) : PreparedBackupNetwork {
        override fun onUnmeteredNetwork() = unmetered
    }

    private data class RecordedUpload(
        val serverId: String,
        val libraryBookId: String,
        val mediaType: String,
        val relativePath: String,
        val sourcePath: String,
        val sizeBytes: Long,
        val contentHash: String?,
    )

    /**
     * The engine, as far as this class is concerned: it records what it was
     * asked to do and lets a test settle the transfer it created.
     */
    private class RecordingTransfers(
        private var files: List<CloudBookFileRecord>,
        existing: List<BookFileTransfer>,
        private val pendingBooks: Int,
        private val refuseEnqueue: Boolean,
        /** What the server lists when the mirror is refreshed; null keeps the mirror as it is. */
        private val filesAfterRefresh: List<CloudBookFileRecord>? = null,
    ) : BookFileTransferManager {
        override suspend fun refreshCloudFilesFor(libraryBookId: String): Boolean {
            filesAfterRefresh?.let { files = it }
            return true
        }

        val uploads = mutableListOf<RecordedUpload>()
        val cancelled = mutableListOf<String>()
        val cancelledTransfers = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        private val rows = MutableStateFlow(existing)

        fun settle(state: String, lastError: String? = null) {
            rows.value = rows.value.map { row -> row.copy(state = state, lastError = lastError) }
        }

        override fun supportsUpload(serverId: String) = true
        override fun supportsDownload(serverId: String) = true
        override fun supportsDeletion(serverId: String) = true

        override suspend fun enqueueAuxiliaryUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            relativePath: String,
            sourcePath: String,
            sizeBytes: Long,
            contentHash: String?,
            contentHashAlgorithm: String?,
            rightsAttestation: UploadRightsAttestation,
        ): String {
            if (refuseEnqueue) error("Book metadata must sync before its file can be backed up")
            uploads += RecordedUpload(
                serverId, libraryBookId, mediaType, relativePath, sourcePath, sizeBytes, contentHash,
            )
            val transferId = "transfer-${uploads.size}"
            rows.value = rows.value.filterNot { it.libraryBookId == libraryBookId && it.relativePath == relativePath } + BookFileTransfer(
                transferId = transferId,
                serverId = serverId,
                libraryBookId = libraryBookId,
                direction = "upload",
                mediaType = mediaType,
                state = "pending",
                bytesTransferred = 0,
                totalBytes = sizeBytes,
                attemptCount = 0,
                lastError = null,
                relativePath = relativePath,
            )
            return transferId
        }

        override suspend fun cancelUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            relativePath: String,
        ) { cancelled += relativePath }

        override suspend fun deleteRemoteFile(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            relativePath: String,
        ) { deleted += relativePath }

        override suspend fun cloudFilesFor(libraryBookId: String) = files

        // Rows are a book's own, as in the engine: the same relative path in two books is two rows.
        override suspend fun transfersFor(serverId: String, libraryBookId: String) =
            rows.value.filter { it.libraryBookId == libraryBookId }

        override suspend fun pendingBookUploadCount(serverId: String) = pendingBooks

        override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> =
            rows.map { all -> all.filter { it.libraryBookId == libraryBookId } }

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
            cancelledTransfers += transferId
            rows.value = rows.value.map { if (it.transferId == transferId) it.copy(state = "cancelled") else it }
        }
        override suspend fun retry(transferId: String) = Unit
    }

    private companion object {
        const val BOOK_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_BOOK_ID = "22222222-2222-4222-8222-222222222222"
        const val ACCOUNT_A = "aaaaaaaa-0000-4000-8000-00000000000a"
        const val ACCOUNT_B = "bbbbbbbb-0000-4000-8000-00000000000b"
        val KEY_ONE = "a".repeat(64)
        val KEY_TWO = "b".repeat(64)

        fun snapshot(
            autoBackup: Boolean = true,
            attestation: UploadRightsAttestation? = UploadRightsAttestation(
                attestedAt = "2026-10-10T00:00:00Z",
                tosVersion = "test",
                attestationVersion = "test",
            ),
            cloudUserId: String = ACCOUNT_A,
        ) = PreparedBackupAccountSnapshot(
            localProfileId = "profile-1",
            cloudUserId = cloudUserId,
            autoBackupEnabled = autoBackup,
            attestation = attestation,
        )

        fun bookFile() = cloudFile(relativePath = "", mediaType = "ebook")

        fun cloudFile(relativePath: String, mediaType: String) = CloudBookFileRecord(
            cloudBookFileId = "file-${relativePath.hashCode()}",
            mediaType = mediaType,
            relativePath = relativePath,
            fileName = "file",
            status = "available",
            sizeBytes = 1_000,
            contentHash = "c".repeat(64),
            contentHashAlgorithm = "sha-256-v1",
            remoteRevision = 1,
        )

        fun failedTransfer(relativePath: String, lastError: String) = BookFileTransfer(
            transferId = "transfer-failed",
            serverId = PARROT_CLOUD_SERVER_ID,
            libraryBookId = BOOK_ID,
            direction = "upload",
            mediaType = PREPARED_AUDIO_MEDIA_TYPE,
            state = "failed",
            bytesTransferred = 0,
            totalBytes = 1_000,
            attemptCount = 10,
            lastError = lastError,
            relativePath = relativePath,
        )
    }
}

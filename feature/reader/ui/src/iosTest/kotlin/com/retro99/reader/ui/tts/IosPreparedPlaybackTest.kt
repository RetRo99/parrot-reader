package com.retro99.reader.ui.tts

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * R7b: a chapter prepared on another device (real AAC `.m4a` from this platform's encoder,
 * packed into the cloud archive) is fetched through the shared download queue with a fake
 * transport, installed into the store, and played by the shared engine on the store's
 * real lookup (no fake audio source), while the selected voice (Kokoro) is not on this
 * phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IosPreparedPlaybackTest {

    private val root = createTestDirectory("ios-prepared-playback")
    private val store = testPreparedStore((root / "store").apply { mkdirs() })
    private val archive = TtsPreparedChapterArchive()
    private val player = FakeTtsEnginePlayer()
    private val session = FakeReadAloudMediaSession()
    private val synthesizer = KokoroNotOnThisPhone()
    private val core = TtsAudioGeneratorCore(
        synthesizer = synthesizer,
        cache = TtsAudioCacheStore((root / "cache").apply { mkdirs() }),
        prepared = store,
        ioContext = Dispatchers.Unconfined,
    )
    private val texts = listOf("It is a truth universally acknowledged.", "That a single man.", "Must be in want of a wife.")
    private val tonesMs = listOf(700, 1_200, 900)
    private val id = PreparedChapterId(BOOK_ID, LOCAL_SERVER_ID, "OEBPS/chapter-1.xhtml")

    // Android's Kokoro: same voice id as selected here, a model version this phone does not have.
    private val android = PreparedVoiceSettings("kokoro:af_heart", "1.0", 1f, 1f)
    private val errors = mutableListOf<Throwable>()
    private var engine: TtsReadAloudEngine? = null

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    @Test
    fun `the store root is Application Support tts-prepared and excluded from backup`() {
        val directory = TtsModelDirectory()
        val prepared = TtsPreparedAudioStore(directory)
        assertEquals(directory.path / "tts-prepared", prepared.root)
        val folder = root / "excluded"
        TtsPreparedAudioStore.excludeFromBackup(folder)
        assertEquals(true, TtsPreparedAudioStore.isExcludedFromBackup(folder))
    }

    @Test
    fun `a chapter fetched with a fake transport installs and plays with the manifest's timeline`() = runTest {
        val packed = packOnAndroid()
        val manifestDurations = assertNotNull(manifestOf(packed)).sentences.map { checkNotNull(it.durationMs) }
        // Real AAC: the encoder's durations are the tones', within one AAC frame or so.
        manifestDurations.zip(tonesMs).forEach { (actual, tone) -> assertTrue(actual in tone - 60..tone + 60, "$actual vs $tone") }

        val transfers = FakeTransfers(chapterFile(packed), packed)
        val scope = CoroutineScope(coroutineContext + Job())
        val queue = PreparedChapterDownloadQueue(
            store = store, archive = archive, inbox = (root / "inbox").apply { mkdirs() },
            transfers = transfers, account = object : PreparedBackupAccount { override suspend fun snapshot() = SNAPSHOT }, freeBytes = { 100_000_000 }, scope = scope,
        )
        assertEquals(PreparedChapterDownloadState.AvailableInCloud, queue.stateOf(id, android))
        assertEquals(PreparedChapterDownloadState.Downloading, queue.download(id, android))
        advanceUntilIdle()
        assertEquals(PreparedChapterDownloadState.Installed, queue.stateOf(id, android))
        scope.cancel()

        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(texts.mapIndexed { index, text -> TtsSentence(index, "s$index", text) })
        launch { engine.playFrom(index = 0, voiceId = "kokoro:af_heart", rate = 1f, pitch = 1f, showPlaybackNotification = true) }
        advanceUntilIdle()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        advanceUntilIdle()

        val timeline = assertNotNull(session.lastTimeline)
        assertEquals(manifestDurations.sum().toLong(), timeline.durationMs)
        assertEquals(manifestDurations[0], timeline.chapterPositionMs(1, 0L, 0L))
        assertTrue(player.itemCount > 0)
        assertEquals(manifestDurations[0], engine.currentSentenceDurationMs.value)
        assertEquals(0, synthesizer.calls, "every sentence came from the prepared chapter")
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `the first sentence without prepared audio stops with the voice not on this phone`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(TtsSentence(0, "s0", "Nothing was prepared for this.")))

        var error: Throwable? = null
        launch {
            try {
                engine.playFrom(index = 0, voiceId = "kokoro:af_heart", rate = 1f, pitch = 1f, showPlaybackNotification = false)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (thrown: Throwable) {
                error = thrown
            }
        }
        advanceUntilIdle()

        val start = assertIs<TtsPlaybackStartException>(error)
        assertEquals(TtsPlaybackFailureReason.VOICE_UNUSABLE, start.reasonCode)
        assertEquals(0, player.itemCount, "no other voice is played in its place")
    }

    private fun TestScope.createEngine() = TtsReadAloudEngine(
        synthesizer = synthesizer,
        audioGenerator = core,
        mediaSession = session,
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> errors += error },
    ).also { engine = it }

    /** What Android's preparation leaves and its backup uploads: AAC per sentence, packed. */
    private fun packOnAndroid(): Path = runBlocking {
        val android = testPreparedStore((root / "android").apply { mkdirs() })
        val keys = texts.map { text -> core.preparedKeyFor(text, this@IosPreparedPlaybackTest.android, language = null) }
        android.begin(id, this@IosPreparedPlaybackTest.android, keys)
        keys.forEachIndexed { index, key ->
            val wav = root / "tone-$index.wav"
            writePcm16Wav(wav, tone(tonesMs[index]), SAMPLE_RATE)
            val encoded = assertIs<PreparedAudioEncoding.Success>(IosTtsPreparedAacEncoder().encode(wav, root / "tone-$index.m4a"))
            android.add(id, key, encoded.file, encoded.durationMs)
        }
        android.markComplete(id)
        val packed = root / "chapter.zip"
        assertIs<PreparedArchiveResult.Packed>(archive.pack(android.chapterDirectory(id), packed))
        packed
    }

    private fun manifestOf(packed: Path): PreparedChapterManifest? {
        val check = testPreparedStore((root / "check").apply { mkdirs() })
        val result = archive.unpack(packed, id, check.chapterDirectory(id))
        return (result as? PreparedArchiveResult.Installed)?.manifest
    }

    private fun tone(ms: Int) = FloatArray(SAMPLE_RATE * ms / 1000) { i -> 0.3f * sin(2 * PI * 440 * i / SAMPLE_RATE).toFloat() }

    private fun chapterFile(packed: Path) = CloudBookFileRecord(
        cloudBookFileId = "chapter-1",
        mediaType = PREPARED_AUDIO_MEDIA_TYPE,
        relativePath = archive.relativePath(id.chapterHref, android),
        fileName = "chapter.zip",
        status = "available",
        sizeBytes = FileSystem.SYSTEM.metadata(packed).size ?: 0,
        contentHash = "c".repeat(64),
        contentHashAlgorithm = "sha-256-v1",
        remoteRevision = 1,
    )

    private fun playbackInfo() = TtsPlaybackInfo(
        serverId = LOCAL_SERVER_ID,
        bookUuid = BOOK_ID,
        bookType = BookType.EBOOK,
        bookTitle = "Book",
        chapterTitle = "Chapter",
        coverArtwork = null,
        chapterHref = id.chapterHref,
    )

    /** Kokoro selected, no Kokoro pack on this phone: nothing can be synthesized. */
    private class KokoroNotOnThisPhone : TtsSynthesizer {
        var calls = 0
        private val voice = TtsVoice(id = "kokoro:af_heart", name = "Heart", locale = "en-US", isNeural = true)
        override fun isReady() = false
        override suspend fun awaitReady(timeoutMs: Long) = false
        override fun availableVoices() = listOf(voice.copy(isDownloaded = false))
        override fun defaultVoice() = voice
        override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?): TtsSynthesisResult {
            calls++
            return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro model unavailable")
        }
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    /** The transfer engine, for one archive: enqueueing it "downloads" the bytes at once. */
    private class FakeTransfers(private val file: CloudBookFileRecord, private val packed: Path) : BookFileTransferManager {
        private val rows = MutableStateFlow(emptyList<BookFileTransfer>())
        override suspend fun cloudFilesFor(libraryBookId: String) = listOf(file)
        override suspend fun transfersFor(serverId: String, libraryBookId: String) = rows.value
        override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> = rows

        override suspend fun enqueueAuxiliaryDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            relativePath: String,
            destinationPath: String,
        ): String {
            FileSystem.SYSTEM.copy(packed, destinationPath.toPath())
            val size = FileSystem.SYSTEM.metadata(packed).size ?: 0
            rows.value = listOf(
                BookFileTransfer(
                    transferId = "download-1", serverId = serverId, libraryBookId = libraryBookId,
                    direction = "download", mediaType = mediaType, state = "completed",
                    bytesTransferred = size, totalBytes = size, attemptCount = 1, lastError = null,
                    relativePath = relativePath,
                ),
            )
            return "download-1"
        }

        override fun supportsUpload(serverId: String) = false
        override fun supportsDownload(serverId: String) = true
        override fun supportsDeletion(serverId: String) = false
        override suspend fun enqueueUpload(serverId: String, libraryBookId: String, mediaType: String, rightsAttestation: UploadRightsAttestation) =
            error("not used")
        override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation) = BackupAllResult(0, 0)
        override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String) = error("not used")
        override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = Unit
        override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) = Unit
        override suspend fun invalidateCloudFile(cloudBookFileId: String) = Unit
        override suspend fun cancel(serverId: String, libraryBookId: String) = Unit
        override suspend fun cancelTransfer(transferId: String) = Unit
        override suspend fun retry(transferId: String) = Unit
    }

    private companion object {
        const val BOOK_ID = "11111111-1111-4111-8111-111111111111"
        const val SAMPLE_RATE = 24_000
        val SNAPSHOT = PreparedBackupAccountSnapshot(
            localProfileId = "profile-1",
            autoBackupEnabled = true,
            attestation = UploadRightsAttestation(attestedAt = "2026-10-10T00:00:00Z", tosVersion = "test", attestationVersion = "test"),
        )
    }
}

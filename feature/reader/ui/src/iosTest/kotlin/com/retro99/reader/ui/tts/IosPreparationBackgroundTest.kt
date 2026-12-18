package com.retro99.reader.ui.tts

import com.retro99.base.server.LOCAL_SERVER_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** R16: what keeps preparing alive on iPhone, with UIKit's background time faked. */
class IosPreparationBackgroundTest {
    private val pauseState = PreparationPauseState()
    private val preparation = MutableStateFlow<TtsChapterPreparationState>(TtsChapterPreparationState.Idle)
    private val queued = MutableStateFlow(true)
    private var readingAloud = false
    private var pauses = 0
    private var resumes = 0
    private val time = FakeBackgroundTime()

    private fun TestScope.lifecycle() = IosPreparationLifecycle(
        pauseState = pauseState,
        preparation = preparation,
        hasQueuedWork = queued,
        isReadingAloud = { readingAloud },
        pause = { pauses++ },
        resume = { resumes++ },
        time = time,
        scope = CoroutineScope(coroutineContext + Job()),
    )

    @Test
    fun `a tap before the task words are read still begins iOS's task in English`() {
        val begun = mutableListOf<Pair<String, String>>()
        PreparationContinuedTaskRegistry.register(object : PreparationContinuedTaskBridge {
            override fun begin(title: String, subtitle: String): Boolean { begun += title to subtitle; return true }
            override fun update(title: String, subtitle: String, done: Long, total: Long) = Unit
            override fun end(success: Boolean) = Unit
        })
        try {
            IosPreparationKeepAlive().start()

            assertEquals(1, begun.size, "the continued-processing task was skipped")
            assertTrue(PreparationContinuedTaskRegistry.running)
        } finally {
            PreparationContinuedTaskRegistry.bridge = null
            PreparationContinuedTaskRegistry.running = false
        }
    }

    @Test
    fun `the BG task's expiration cancels the running sentence and keeps the job paused`() = runTest {
        val life = lifecycle()
        preparation.value = running(done = 3)

        life.processingExpired()

        assertEquals(1, pauses)
        assertEquals(PreparationPause.PAUSED, pauseState.pause.value)
    }

    @Test
    fun `leaving the app borrows background time and its end pauses the work`() = runTest {
        val life = lifecycle()
        life.onBackground()
        assertEquals(1, time.begun)
        assertEquals(0, pauses)

        time.expire()

        assertEquals(1, pauses)
        assertEquals(PreparationPause.PAUSED, pauseState.pause.value)
        assertEquals(1, time.ended)
    }

    @Test
    fun `read aloud playing in the background keeps preparing when the grace ends`() = runTest {
        readingAloud = true
        val life = lifecycle()
        life.onBackground()
        time.expire()
        assertEquals(0, pauses)
        assertEquals(PreparationPause.NONE, pauseState.pause.value)
    }

    @Test
    fun `nothing queued asks iOS for no background time`() = runTest {
        queued.value = false
        lifecycle().onBackground()
        assertEquals(0, time.begun)
    }

    @Test
    fun `coming back picks up the paused job and the row returns once a new sentence is saved`() = runTest {
        val life = lifecycle()
        preparation.value = running(done = 3)
        life.pauseKeepingWork()

        life.onForeground()
        assertEquals(1, resumes)
        assertEquals(PreparationPause.RESUMING, pauseState.pause.value)

        // runCurrent, not advanceUntilIdle: the pick-up wait has a two-minute timeout.
        runCurrent()
        // The resumed run walks past the three kept sentences first.
        preparation.value = running(done = 1)
        runCurrent()
        preparation.value = running(done = 3)
        runCurrent()
        assertEquals(PreparationPause.RESUMING, pauseState.pause.value)
        preparation.value = running(done = 4)
        runCurrent()
        assertEquals(PreparationPause.NONE, pauseState.pause.value)
    }

    @Test
    fun `the BG task runs the hand-queued chapters first and then the automatic ones`() = runTest {
        val life = lifecycle()
        life.pauseKeepingWork()
        var automatic = 0

        val job = launch { life.runProcessing { automatic++ } }
        advanceUntilIdle()
        assertEquals(1, resumes)
        assertEquals(PreparationPause.NONE, pauseState.pause.value)
        assertEquals(0, automatic)

        queued.value = false
        advanceUntilIdle()
        assertEquals(1, automatic)
        assertTrue(job.isCompleted)
    }

    private fun running(done: Int) = TtsChapterPreparationState.Running(
        chapterHref = "c1.xhtml",
        done = done,
        total = 10,
    )

    private class FakeBackgroundTime : IosBackgroundTime {
        var begun = 0
        var ended = 0
        private var onExpire: (() -> Unit)? = null

        override fun begin(onExpire: () -> Unit): Any {
            begun++
            this.onExpire = onExpire
            return begun
        }

        override fun end(token: Any) {
            ended++
        }

        fun expire() = onExpire?.invoke()
    }
}

/** R16: Settings' storage line reads the real bytes of the iPhone store. */
class IosPreparedAudioStorageTest {
    private val root = createTestDirectory("ios-storage")
    private val id = PreparedChapterId("r16-storage-${Random.nextLong().toULong()}", LOCAL_SERVER_ID, "chapter-one.xhtml")
    private val prepared = TtsPreparedAudioStore(TtsModelDirectory())

    @AfterTest fun cleanup() {
        prepared.store.delete(id)
        root.deleteTestTree()
    }

    @Test
    fun `storage reports the bytes of a fixture archive installed on the phone`() = runTest {
        val settings = PreparedVoiceSettings("system", null, 1f, 1f)
        val source = testPreparedStore((root / "source").also { FileSystem.SYSTEM.createDirectories(it) })
        val audio = (root / "sentence.m4a").also { path -> FileSystem.SYSTEM.write(path) { write(ByteArray(AUDIO_BYTES) { 7 }) } }
        source.begin(id, settings, listOf("a".repeat(64)))
        source.add(id, "a".repeat(64), audio, 1_200)
        source.markComplete(id)
        val archive = TtsPreparedChapterArchive()
        val packed = root / "chapter.zip"
        assertIs<PreparedArchiveResult.Packed>(archive.pack(source.chapterDirectory(id), packed))

        val storage = IosPreparedAudioStorage(prepared, TtsPreparedChapterWriteCoordinator())
        val before = storage.totalBytes()
        assertIs<PreparedArchiveResult.Installed>(archive.unpack(packed, id, prepared.store.chapterDirectory(id)))
        // As PreparedChapterDownloadQueue.install does: the store's in-memory index learns of the files.
        prepared.store.markInstalledFromCloud(id)

        val installed = prepared.store.chapterDirectory(id)
        val onDisk = FileSystem.SYSTEM.listRecursively(installed)
            .sumOf { path -> FileSystem.SYSTEM.metadata(path).takeIf { it.isRegularFile }?.size ?: 0L }
        assertTrue(onDisk > AUDIO_BYTES, "the audio and its manifest")
        assertEquals(onDisk, storage.totalBytes() - before)
    }

    private companion object {
        const val AUDIO_BYTES = 1_200
    }
}

package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.WordAudioClip
import com.retro99.reader.ui.tts.WordAudioSource
import com.retro99.reader.ui.tts.WordPlayer
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * QA-BUG-1190 stress test: a Pause in the gap between a chapter's end and the next chapter's
 * start (the reader open, its hand-over waiting for the reading order or the page) was taken for a
 * Play by the button, and the chapter that had just ended started again from its top. The real
 * controller, engine and coordinator run with a page the test holds; the Pause lands at every
 * step of the wait through the reader's button, the reader's pause and the media card's pause.
 * After it nothing plays; a later Play reads the next chapter from its start and goes on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HandOverGapPauseStressTest {

    private val directory: Path = createTestDirectory("handover-pause-stress")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private enum class Wait { READING_ORDER, PAGE_PENDING }

    private enum class PausePath { BUTTON, READER_PAUSE, MEDIA_CARD }

    /** A Play after the Pause: the button, or the media card. */
    private enum class PlayPath { BUTTON, MEDIA_CARD }

    @Test
    fun `QA-BUG-1190 a Pause in the chapter-end gap holds the hand-over and Play reads the next chapter from its start`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (wait in Wait.entries) for (path in PausePath.entries) for (play in PlayPath.entries) for (startChapter in listOf("c1.xhtml", "c2.xhtml")) {
            for (delayMs in listOf(0L, 1L, 50L, 500L)) {
                interleavings++
                val label = "wait=$wait pause=$path play=$play from=$startChapter delay=${delayMs}ms"
                val problem = runOne(wait, path, play, startChapter, delayMs, playBeforeGapEnds = false)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "the Pause was lost or Play misread in ${failures.size} of $interleavings interleavings")
    }

    /** Review suspicion: Pause, then Play before the coordinator has the next chapter's page or reading order. */
    @Test
    fun `a Pause then Play while the hand-over waits for the next chapter's page starts that chapter once from its start`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (wait in Wait.entries) for (path in PausePath.entries) for (play in PlayPath.entries) for (startChapter in listOf("c1.xhtml", "c2.xhtml")) {
            for (delayMs in listOf(0L, 1L, 50L)) {
                interleavings++
                val label = "wait=$wait pause=$path play=$play from=$startChapter delay=${delayMs}ms"
                val problem = runOne(wait, path, play, startChapter, delayMs, playBeforeGapEnds = true)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "Play after the Pause misread in ${failures.size} of $interleavings interleavings")
    }

    /**
     * One interleaving; null when the Pause held and Play read the next chapter. [playBeforeGapEnds]: Play comes while the
     * hand-over still waits for the page; otherwise after the next chapter's start has settled (the device check's Play).
     */
    private suspend fun TestScope.runOne(
        wait: Wait,
        path: PausePath,
        play: PlayPath,
        startChapter: String,
        delayMs: Long,
        playBeforeGapEnds: Boolean,
    ): String? {
        val iteration = Job(backgroundScope.coroutineContext[Job])
        val scope = CoroutineScope(backgroundScope.coroutineContext + iteration)
        val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
        val page = GatedBook(Ra31Book())
        val coordinator = ReaderSyncCoordinator(page)
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = FakeSentenceAudioSource(directory),
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        )
        val reader = reader(engine, page)
        try {
            runCurrent()
            if (startChapter != "c1.xhtml") page.goToChapter(startChapter)
            scope.launch { reader.enableSentencePlayback() }
            runCurrent()
            coordinator.startNarration(scope, reader)
            reader.togglePlayback()
            runCurrent()
            player.reportPlaylistItem()
            player.reportReady()
            player.reportPlaying(true)
            runCurrent()
            val endedChapter = engine.chapterHref
            val nextChapter = if (endedChapter == "c1.xhtml") "c2.xhtml" else "c3.xhtml"
            val nextId = nextChapter.substringBefore('.')

            val orderGate = CompletableDeferred<Unit>()
            if (wait == Wait.READING_ORDER) page.orderGate = orderGate else page.holdPage = true
            while (engine.chapterHref == endedChapter && engine.currentSentence.value != null) {
                player.finishCurrentItem()
                runCurrent()
            }
            runCurrent()
            if (!coordinator.isHandingOverChapter) return "the hand-over did not open"

            when (path) {
                PausePath.BUTTON -> reader.togglePlayback()
                PausePath.READER_PAUSE -> reader.pause()
                PausePath.MEDIA_CARD -> player.reportOutsidePause()
            }
            if (delayMs > 0) advanceTimeBy(delayMs)
            runCurrent()

            val playNow = {
                when (play) {
                    PlayPath.BUTTON -> reader.togglePlayback()
                    PlayPath.MEDIA_CARD -> player.reportOutsideResume()
                }
            }
            val gapEnds = {
                orderGate.complete(Unit)
                page.releasePage()
            }
            if (playBeforeGapEnds) {
                playNow()
                runCurrent()
                gapEnds()
            } else {
                gapEnds()
                runCurrent()
                advanceTimeBy(2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS)
                runCurrent()
                if (engine.isPlaying.value) return "audio plays after the Pause"
                if (engine.isSessionRunning.value) return "the session runs after the Pause"
                if (engine.chapterHref == endedChapter && engine.currentSentence.value != null) {
                    return "the chapter that had ended started again: ${engine.currentSentence.value?.elementId}"
                }
                playNow()
            }
            runCurrent()
            advanceTimeBy(2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS)
            runCurrent()

            val sentence = engine.currentSentence.value
            if (sentence?.elementId != "$nextId-0") return "Play read ${engine.chapterHref} ${sentence?.elementId}, not $nextId-0"
            if (engine.chapterHref?.substringBefore('#') != nextChapter) return "Play read chapter ${engine.chapterHref}, not $nextChapter"
            if (!engine.isSessionRunning.value) return "the next chapter is not running after Play"
            player.finishCurrentItem()
            runCurrent()
            val after = engine.currentSentence.value?.elementId
            if (after != "$nextId-1") return "the next chapter did not go on: $after"
            return null
        } finally {
            coordinator.close()
            reader.close()
            engine.stop()
            engine.close()
            iteration.cancel()
        }
    }

    private fun TestScope.reader(engine: TtsReadAloudEngine, page: BookController): ReadAloudController =
        object : ReadAloudController(
            analytics = Ra31NoAnalytics,
            book = ReadAloudBook(
                bookUuid = "book-1",
                serverId = "local",
                bookType = BookType.EBOOK,
                title = { "A book" },
                cover = { null },
                savedSentencePlace = { null },
                saveSentencePlace = { },
                otherDeviceReadAtMs = { null },
            ),
            bookController = page,
            engine = engine,
            synthesizer = FakeTtsSynthesizer(),
            voicePacks = object : VoicePackSource {
                override suspend fun refreshManifestIfStale() = Unit
            },
            platform = object : ReadAloudPlatform {
                override suspend fun ensureNotificationPermission() = true
                override fun startVoicePreparation(voiceId: String, updateToLatest: Boolean) = Unit
                override fun isPowerSaveMode() = false
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = Ra31NoPreview,
            wordAudioSource = object : WordAudioSource {
                override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? = null
            },
            wordPlayer = object : WordPlayer {
                override suspend fun play(clip: WordAudioClip, speed: Float) = Unit
                override fun stop() = Unit
            },
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = object : com.retro99.reader.ui.tts.SupertonicTermsStore {
                override fun hasAcceptedCurrentTerms() = true
                override fun acceptCurrentTerms() = Unit
            },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(Ra31Settings()),
        ) {}
}

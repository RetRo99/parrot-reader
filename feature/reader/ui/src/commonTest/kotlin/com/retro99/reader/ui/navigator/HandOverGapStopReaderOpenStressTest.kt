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
 * QA-BUG-1189 stress test, reader open (Listen from Home runs a hidden reader, which hands over as a reader does): the mini-player's
 * Stop (the engine's stop, then the media session's stop of the player) or the reader's own Stop landing in the next chapter's start
 * while the engine still does its first work (the prepared-audio lookup, held by the test), or earlier in the wait for the reading
 * order or the page. After the Stop nothing plays and no chapter starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class HandOverGapStopReaderOpenStressTest {

    private val directory: Path = createTestDirectory("handover-gap-stop-open")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private enum class Gap { READING_ORDER, PAGE_PENDING, ENGINE_START_WORK }

    private enum class StopPath { ENGINE_STOP, ENGINE_STOP_THEN_PLAYER, READER_STOP, MINI_PLAYER, MEDIA_SESSION }

    /** What the mini-player's X calls on the engine; commonTest has no provider, so the engine's stop. Android overrides it. */
    protected open fun miniPlayerStop(engine: TtsReadAloudEngine) = engine.stop()

    /** The session the engine gets; the Android host tests override it so its stop requests come from the real controller. */
    protected open fun newMediaSession() = FakeReadAloudMediaSession()

    /** What the media session does with a Stop key; commonTest has no session, so the fake's request. The Android host tests drive the real TtsSessionPlayer and controller. */
    protected open fun mediaSessionStop(session: FakeReadAloudMediaSession) { session.requestStop() }

    @Test
    fun `QA-BUG-1189 a Stop anywhere in the chapter-end gap with the reader open leaves the next chapter unplayed`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (gap in Gap.entries) for (path in StopPath.entries) for (startChapter in listOf("c1.xhtml", "c2.xhtml")) {
            for (delayMs in listOf(0L, 1L, 75L, 600L)) for (gapEndsBeforeRelease in listOf(true, false)) {
                interleavings++
                val label = "gap=$gap stop=$path from=$startChapter delay=${delayMs}ms gapEndsBeforeRelease=$gapEndsBeforeRelease"
                val problem = runOne(gap, path, startChapter, delayMs, gapEndsBeforeRelease)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "the next chapter played after the Stop in ${failures.size} of $interleavings interleavings")
    }

    private suspend fun TestScope.runOne(gap: Gap, path: StopPath, startChapter: String, delayMs: Long, gapEndsBeforeRelease: Boolean): String? {
        val iteration = Job(backgroundScope.coroutineContext[Job])
        val scope = CoroutineScope(backgroundScope.coroutineContext + iteration)
        val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
        val audio = FakeSentenceAudioSource(directory)
        val page = GatedBook(Ra31Book())
        val coordinator = ReaderSyncCoordinator(page)
        val mediaSession = newMediaSession()
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audio,
            mediaSession = mediaSession,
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

            val orderGate = CompletableDeferred<Unit>()
            val lookupGate = CompletableDeferred<Unit>()
            when (gap) {
                Gap.READING_ORDER -> page.orderGate = orderGate
                Gap.PAGE_PENDING -> page.holdPage = true
                Gap.ENGINE_START_WORK -> audio.preparedLookupGate = lookupGate
            }
            while (engine.chapterHref == endedChapter && engine.currentSentence.value != null) {
                player.finishCurrentItem()
                runCurrent()
            }
            runCurrent()
            if (gap != Gap.ENGINE_START_WORK && !coordinator.isHandingOverChapter) return "the hand-over did not open"

            val releaseAll = {
                orderGate.complete(Unit)
                page.releasePage()
                lookupGate.complete(Unit)
            }
            if (gapEndsBeforeRelease && gap != Gap.ENGINE_START_WORK) {
                // The Stop lands after the wait it is named for has ended: the start then runs into the lookup, which is open.
                lookupGate.complete(Unit)
            }
            when (path) {
                StopPath.ENGINE_STOP -> engine.stop()
                StopPath.ENGINE_STOP_THEN_PLAYER -> {
                    engine.stop()
                    player.stop()
                    player.reportOutsidePause()
                }
                StopPath.READER_STOP -> reader.stop()
                StopPath.MINI_PLAYER -> {
                    miniPlayerStop(engine)
                    player.stop()
                    player.reportOutsidePause()
                }
                // A notification or headset Stop (QA-BUG-1192): the session's player stops, and the session hands the Stop to the engine.
                StopPath.MEDIA_SESSION -> {
                    player.stop()
                    player.reportOutsidePause()
                    mediaSessionStop(mediaSession)
                }
            }
            if (delayMs > 0) advanceTimeBy(delayMs)
            runCurrent()
            releaseAll()
            runCurrent()
            advanceTimeBy(2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS)
            runCurrent()

            return when {
                engine.currentSentence.value != null -> "a sentence reads after the Stop: ${engine.chapterHref} ${engine.currentSentence.value?.elementId}"
                engine.isSessionRunning.value -> "the session runs after the Stop"
                engine.isPlaying.value -> "audio plays after the Stop"
                else -> null
            }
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

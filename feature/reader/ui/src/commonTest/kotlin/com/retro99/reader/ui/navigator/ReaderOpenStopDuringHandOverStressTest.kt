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
 * QA-BUG-1165 stress test: with the reader open the hand-over to the next chapter waits for the
 * page ([ReaderSyncCoordinator.onChapterCompleted]). A Stop anywhere in that wait must leave the
 * next chapter unstarted. The real controller, engine and coordinator run with a page whose
 * reading order and page turn are held by the test, and the Stop lands at every step of the wait
 * (before the reading order arrives, while the page is pending, after a delay of 0 to 500 ms,
 * with the page arriving or timing out), for two Stop paths and two chapter pairs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderOpenStopDuringHandOverStressTest {

    private val directory: Path = createTestDirectory("handover-stop-stress")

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

    private enum class StopPath { READER_STOP, ENGINE_STOP }

    @Test
    fun `QA-BUG-1165 a Stop anywhere in the page wait of a reader-open hand-over leaves the next chapter unstarted`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (wait in Wait.entries) for (path in StopPath.entries) for (startChapter in listOf("c1.xhtml", "c2.xhtml")) {
            for (delayMs in listOf(0L, 1L, 50L, 500L, 5_000L)) for (pageArrives in listOf(true, false)) {
                if (wait == Wait.READING_ORDER && !pageArrives) continue // nothing ever resumes: no window
                interleavings++
                val label = "wait=$wait stop=$path from=$startChapter delay=${delayMs}ms pageArrives=$pageArrives"
                val problem = runOne(wait, path, startChapter, delayMs, pageArrives)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "next chapter started after a Stop in ${failures.size} of $interleavings interleavings")
    }

    /** One interleaving; null when the next chapter stayed unstarted. */
    private suspend fun TestScope.runOne(wait: Wait, path: StopPath, startChapter: String, delayMs: Long, pageArrives: Boolean): String? {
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

            val orderGate = CompletableDeferred<Unit>()
            if (wait == Wait.READING_ORDER) page.orderGate = orderGate else page.holdPage = true
            while (engine.chapterHref == endedChapter && engine.currentSentence.value != null) {
                player.finishCurrentItem()
                runCurrent()
            }
            runCurrent()
            if (!coordinator.isHandingOverChapter) return "the hand-over did not open"

            when (path) {
                StopPath.READER_STOP -> reader.stop()
                StopPath.ENGINE_STOP -> engine.stop()
            }
            if (delayMs > 0) advanceTimeBy(delayMs)
            runCurrent()

            if (pageArrives) {
                orderGate.complete(Unit)
                page.releasePage()
            }
            runCurrent()
            advanceTimeBy(2 * READ_ALOUD_CHAPTER_READY_TIMEOUT_MS)
            runCurrent()
            player.reportPlaylistItem()
            runCurrent()

            return when {
                engine.currentSentence.value != null -> "the next chapter started: ${engine.chapterHref} ${engine.currentSentence.value?.elementId}"
                engine.chapterHref != endedChapter -> "the engine moved to ${engine.chapterHref}"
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

/** A page whose reading order and page turn the test holds, so a Stop can land in the hand-over's wait. */
internal class GatedBook(private val inner: Ra31Book) : BookController by inner {
    var orderGate: CompletableDeferred<Unit>? = null
    var holdPage = false
    private var pending: String? = null

    override suspend fun readingOrderHrefs(): List<String> {
        orderGate?.await()
        return inner.readingOrderHrefs()
    }

    override fun goToChapter(href: String) {
        if (holdPage) pending = href else inner.goToChapter(href)
    }

    /** The held page turn lands. */
    fun releasePage() {
        holdPage = false
        pending?.let(inner::goToChapter)
        pending = null
    }
}

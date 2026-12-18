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
import kotlinx.coroutines.flow.first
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
 * QA-BUG-1191: a hand-over start that round 2's recheck refuses (a Stop that does not go through the reader landed while the next
 * chapter's start did its first work) ended without telling its attempt, so the attempt stayed active: the first Play only cancelled
 * it, and 30 s later a START_TIMEOUT failure fired. The refusal must end the attempt as the older one (takeHandOver) does. Also pins
 * that the refused chapter reaches neither the media card nor the saved reading place, and that Play in a paused gap shows playing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HandOverRefusedStartTest {

    private val directory: Path = createTestDirectory("handover-refused-start")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `QA-BUG-1191 a hand-over start refused after a Stop ends its attempt and the next Play starts on the first press`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (startChapter in listOf("c1.xhtml", "c2.xhtml")) for (delayMs in listOf(0L, 1L, 75L, 600L)) {
            interleavings++
            val problem = runOne(startChapter, delayMs)
            if (problem != null) failures += "from=$startChapter delay=${delayMs}ms: $problem"
        }
        assertEquals(emptyList(), failures, "the refused start left a stale attempt in ${failures.size} of $interleavings interleavings")
    }

    private suspend fun TestScope.runOne(startChapter: String, delayMs: Long): String? {
        val iteration = Job(backgroundScope.coroutineContext[Job])
        val scope = CoroutineScope(backgroundScope.coroutineContext + iteration)
        val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
        val audio = FakeSentenceAudioSource(directory)
        val media = FakeReadAloudMediaSession()
        val page = GatedBook(Ra31Book())
        val coordinator = ReaderSyncCoordinator(page)
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audio,
            mediaSession = media,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        )
        val places = mutableListOf<ReadAloudSentencePlace>()
        val reader = reader(engine, page) { places += it }
        val operations = mutableListOf<TtsPlaybackOperation>()
        try {
            runCurrent()
            if (startChapter != "c1.xhtml") page.goToChapter(startChapter)
            scope.launch { reader.enableSentencePlayback() }
            scope.launch { reader.playbackOperations.collect { operations += it } }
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

            // The next chapter's start sits in the engine's first work (the prepared-audio lookup) when the Stop lands.
            val lookupGate = CompletableDeferred<Unit>()
            audio.preparedLookupGate = lookupGate
            while (engine.chapterHref == endedChapter && engine.currentSentence.value != null) {
                player.finishCurrentItem()
                runCurrent()
            }
            runCurrent()
            if (!reader.isPlaybackStartPending.first()) return "no start was pending in the gap"
            val preparedBefore = media.prepared.size

            // A Stop that is not the reader's own: the mini-player X, the notification or a headset.
            engine.stop()
            player.stop()
            player.reportOutsidePause()
            if (delayMs > 0) advanceTimeBy(delayMs)
            runCurrent()
            lookupGate.complete(Unit)
            runCurrent()

            if (reader.isPlaybackStartPending.first()) return "the refused start left its attempt active"
            val before = operations.size
            advanceTimeBy(40_000L)
            runCurrent()
            val late = operations.drop(before).filterIsInstance<TtsPlaybackOperation.Failed>()
            if (late.isNotEmpty()) return "a failure fired after the refusal: ${late.map { it.reasonCode }}"
            if (engine.currentSentence.value != null || engine.isPlaying.value) return "something plays after the Stop"
            if (media.prepared.size != preparedBefore) return "the media card was prepared for the chapter that never started: ${media.prepared}"
            // (The engine's own playbackInfo still names $nextChapter; nothing reads it for the card or the place until a sentence starts.)
            if (places.any { it.href.substringBefore('#') == nextChapter }) return "the saved place names $nextChapter: $places"

            reader.togglePlayback()
            runCurrent()
            advanceTimeBy(1_000L)
            runCurrent()
            if (engine.currentSentence.value == null || !engine.isPlaying.value) {
                return "the first Play after the refusal did not start: ops=${operations.drop(before).map { it::class.simpleName }}"
            }
            return null
        } finally {
            coordinator.close()
            reader.close()
            engine.stop()
            engine.close()
            iteration.cancel()
        }
    }

    /**
     * Pause in the chapter-end gap, then the in-app Play while the page is still held: the hand-over runs again, so the media session
     * (the notification) must say running, and the next chapter plays when the page lands.
     */
    @Test
    fun `a Play in a paused chapter-end gap shows the session running and the next chapter plays`() = runTest {
        val iteration = Job(backgroundScope.coroutineContext[Job])
        val scope = CoroutineScope(backgroundScope.coroutineContext + iteration)
        val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
        val media = FakeReadAloudMediaSession()
        val page = GatedBook(Ra31Book())
        val coordinator = ReaderSyncCoordinator(page)
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = FakeSentenceAudioSource(directory),
            mediaSession = media,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = UnconfinedTestDispatcher(testScheduler),
        )
        val reader = reader(engine, page) { }
        try {
            runCurrent()
            scope.launch { reader.enableSentencePlayback() }
            runCurrent()
            coordinator.startNarration(scope, reader)
            reader.togglePlayback()
            runCurrent()
            player.reportPlaylistItem()
            player.reportReady()
            player.reportPlaying(true)
            runCurrent()
            page.holdPage = true
            while (engine.chapterHref == "c1.xhtml" && engine.currentSentence.value != null) {
                player.finishCurrentItem()
                runCurrent()
            }
            runCurrent()
            assertTrue(coordinator.isHandingOverChapter, "the hand-over did not open")
            reader.togglePlayback() // Pause in the gap
            runCurrent()
            assertEquals(false, media.lastSessionState?.first, "the session still runs after the Pause")
            reader.togglePlayback() // Play
            runCurrent()
            assertEquals(true, media.lastSessionState?.first, "the notification does not show playing after the in-app Play")
            page.releasePage()
            runCurrent()
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals("c2-0", engine.currentSentence.value?.elementId)
            assertTrue(engine.isPlaying.value, "the next chapter does not play after Play")
        } finally {
            coordinator.close()
            reader.close()
            engine.stop()
            engine.close()
            iteration.cancel()
        }
    }

    private fun TestScope.reader(engine: TtsReadAloudEngine, page: BookController, savePlace: (ReadAloudSentencePlace) -> Unit): ReadAloudController =
        object : ReadAloudController(
            analytics = Ra31NoAnalytics,
            book = ReadAloudBook(
                bookUuid = "book-1",
                serverId = "local",
                bookType = BookType.EBOOK,
                title = { "A book" },
                cover = { null },
                savedSentencePlace = { null },
                saveSentencePlace = savePlace,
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

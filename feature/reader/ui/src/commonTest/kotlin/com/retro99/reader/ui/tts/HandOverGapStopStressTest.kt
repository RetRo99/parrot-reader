package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.navigator.ReadAloudClosedReaderKeeper
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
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
 * QA-BUG-1189 stress test: the mini-player's Stop (the engine's stop, then the media session's own
 * stop of the player) landing anywhere in the gap between a chapter's end and the next chapter's
 * first audio, with the reader closed (the keeper hands over). The gap has three waits after the
 * chapter end: the chapter's text, the engine's own start work ([FakeSentenceAudioSource.preparedLookupGate],
 * which the keeper's token check has already passed), and the first sentence's synthesis. After the
 * Stop nothing plays and nothing starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class HandOverGapStopStressTest {

    private val directory: Path = createTestDirectory("handover-gap-stop-stress")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    private class Run(
        val engine: TtsReadAloudEngine,
        val player: FakeTtsEnginePlayer,
        val audio: FakeSentenceAudioSource,
        val scope: CoroutineScope,
        val job: Job,
        /** The mini-player's X; the Android host test runs the real now-playing provider here ([miniPlayerStop]). */
        val miniPlayerStop: (TtsReadAloudEngine) -> Unit,
        val mediaSession: FakeReadAloudMediaSession,
        val mediaSessionStop: (FakeReadAloudMediaSession) -> Unit,
    ) {
        val started = mutableListOf<String>()
        val places = mutableListOf<ReadAloudSentencePlace>()
    }

    private enum class Gap { CHAPTER_TEXT, ENGINE_START_WORK }

    /** What the mini-player's X does: the engine's stop, then the media session's stop of the shared player. */
    private enum class StopPath(val run: (Run) -> Unit) {
        ENGINE_STOP({ run -> run.engine.stop() }),
        ENGINE_STOP_THEN_PLAYER({ run ->
            run.engine.stop()
            run.player.stop()
            run.player.reportOutsidePause()
        }),
        REVOKE({ run -> run.engine.revokePlayback(7L) }),
        MINI_PLAYER({ run -> run.miniPlayerStop(run.engine) }),
        // A headset or Bluetooth Stop (QA-BUG-1192): the session's player stops, the session hands the Stop to the engine.
        MEDIA_SESSION({ run ->
            run.player.stop()
            run.player.reportOutsidePause()
            run.mediaSessionStop(run.mediaSession)
        }),
    }

    /** The session the engine gets; the Android host tests override it so its stop requests come from the real controller. */
    protected open fun newMediaSession() = FakeReadAloudMediaSession()

    /** What the media session does with a Stop key; commonTest has no session, so the fake's request. The Android host tests drive the real TtsSessionPlayer and controller. */
    protected open fun mediaSessionStop(session: FakeReadAloudMediaSession) { session.requestStop() }

    /** What the mini-player's X calls on the engine; commonTest has no provider, so the engine's stop. Android overrides it. */
    protected open fun miniPlayerStop(engine: TtsReadAloudEngine) = engine.stop()

    @Test
    fun `QA-BUG-1189 a Stop anywhere in the chapter-end gap of a closed reader leaves the next chapter unstarted`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (gap in Gap.entries) for (path in StopPath.entries) for (sentenceCount in 1..3) {
            for (delayMs in listOf(0L, 1L, 75L, 600L)) for (releaseBeforeStop in listOf(false, true)) {
                if (releaseBeforeStop && delayMs > 0) continue
                interleavings++
                val label = "gap=$gap stop=$path sentences=$sentenceCount delay=${delayMs}ms releasedBefore=$releaseBeforeStop"
                val problem = runOne(gap, path, sentenceCount, delayMs, releaseBeforeStop)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "the next chapter played after the Stop in ${failures.size} of $interleavings interleavings")
    }

    private suspend fun TestScope.runOne(gap: Gap, path: StopPath, sentenceCount: Int, delayMs: Long, releaseBeforeStop: Boolean): String? {
        val run = newRun(UnconfinedTestDispatcher(testScheduler))
        try {
            val engine = run.engine
            assertTrue(engine.takePlayback(7L))
            run.scope.launch { playChapter(engine, "one.xhtml", sentences(sentenceCount)) }
            reportStarted(run.player)
            val textGate = CompletableDeferred<Unit>()
            val keeping = keeper(run) { href ->
                if (gap == Gap.CHAPTER_TEXT && href == "two.xhtml") textGate.await()
                sentences(2)
            }.start(run.scope)
            runCurrent()
            // The keeper's own start work in the engine waits on the prepared-audio lookup of the next chapter.
            if (gap == Gap.ENGINE_START_WORK) run.audio.preparedLookupGate = CompletableDeferred()
            repeat(sentenceCount) {
                run.player.finishCurrentItem()
                runCurrent()
            }
            if (releaseBeforeStop) {
                textGate.complete(Unit)
                runCurrent()
            }
            if (delayMs > 0) advanceTimeBy(delayMs)
            path.run(run)
            runCurrent()
            textGate.complete(Unit)
            run.audio.preparedLookupGate?.complete(Unit)
            runCurrent()
            advanceTimeBy(5_000L)
            runCurrent()
            run.player.reportPlaylistItem()
            runCurrent()
            return when {
                engine.currentSentence.value != null -> "a sentence reads after the Stop: ${engine.chapterHref} ${engine.currentSentence.value?.text}"
                engine.isSessionRunning.value -> "the session runs after the Stop"
                engine.isPlaying.value -> "audio plays after the Stop"
                !keeping.isCompleted -> "the keeper lives on after the Stop"
                else -> null
            }
        } finally {
            run.engine.stop()
            run.engine.close()
            run.job.cancel()
        }
    }

    // ---- fixture ----

    private fun TestScope.newRun(engineDispatcher: kotlinx.coroutines.CoroutineDispatcher): Run {
        val player = FakeTtsEnginePlayer()
        val audio = FakeSentenceAudioSource(directory)
        val job = Job(backgroundScope.coroutineContext[Job])
        val mediaSession = newMediaSession()
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audio,
            mediaSession = mediaSession,
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = engineDispatcher,
        )
        return Run(engine, player, audio, CoroutineScope(job + engineDispatcher), job, ::miniPlayerStop, mediaSession, ::mediaSessionStop)
    }

    private fun sentences(count: Int) = List(count) { index -> TtsSentence(index, "parrot-sentence-$index", "Sentence $index.") }

    private fun keeper(
        run: Run,
        chapterSentences: suspend (String) -> List<TtsSentence>? = { sentences(2) },
    ) = ReadAloudClosedReaderKeeper(
        engine = run.engine,
        bookUuid = "book",
        chapterHrefs = listOf("one.xhtml", "two.xhtml"),
        chapterSentences = chapterSentences,
        savePlace = { place -> run.places += place.copy(sessionId = null) },
        playChapter = { href, chapter ->
            run.started += href
            playChapter(run.engine, href, chapter)
        },
        leftLibrary = emptyFlow(),
        clearPlace = {},
        now = { 0L },
        sleepTimer = null,
    )

    private suspend fun playChapter(engine: TtsReadAloudEngine, href: String, sentences: List<TtsSentence>) {
        engine.setPlaybackInfo(
            TtsPlaybackInfo(
                serverId = "server", bookUuid = "book", bookType = BookType.EBOOK, bookTitle = "Book",
                chapterTitle = null, coverArtwork = null, chapterHref = href,
            ),
        )
        engine.setSentences(sentences)
        engine.playFrom(
            index = 0, voiceId = "en-us", rate = 1f, pitch = 1f,
            completeChapterOnEnd = true, showPlaybackNotification = false,
            // As the keeper's own start in the controller does.
            handOver = true,
        )
    }

    private fun TestScope.reportStarted(player: FakeTtsEnginePlayer) {
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }
}

package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.navigator.KeptSleepTimer
import com.retro99.reader.ui.navigator.ReadAloudClosedReaderKeeper
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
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
 * Stress tests of the closed-reader hand-over's token (QA-BUG-1166 and QA-BUG-1167). The real
 * engine and keeper run on the dispatcher the app uses (Main.immediate: a collector or a resumed
 * wait runs inline, or at the end of the unconfined block already running), with a Stop, a revoke,
 * a fresh start or a new hand-over landing inside each window. The next chapter must never start
 * after the Stop.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HandOverTokenRacesStressTest {

    private val directory: Path = createTestDirectory("handover-token-stress")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    /** What outdates the hand-over. */
    private enum class Interference(val run: (TtsReadAloudEngine) -> Unit) {
        STOP({ engine -> engine.stop() }),
        REVOKE({ engine -> engine.revokePlayback(7L) }),
        FRESH_START({ engine -> engine.takePlayback(null) }),
        NEW_HAND_OVER({ engine -> engine.reopenHandOver() }),
    }

    private class Run(
        val engine: TtsReadAloudEngine,
        val player: FakeTtsEnginePlayer,
        val scope: CoroutineScope,
        val keeperScope: CoroutineScope,
        val job: Job,
    ) {
        val started = mutableListOf<String>()
        val places = mutableListOf<ReadAloudSentencePlace>()
    }

    // ---- QA-BUG-1166: the token is read before the first emit of the chapter's end ----

    @Test
    fun `QA-BUG-1166 a collector of the chapter end that stops inline leaves the next chapter unstarted`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (interference in Interference.entries) for (endOfChapterTimer in listOf(false, true)) for (sentenceCount in 1..3) {
            for (collectorBeforeKeeper in listOf(true, false)) for (endByNext in listOf(false, true)) {
                interleavings++
                val label = "$interference timer=$endOfChapterTimer sentences=$sentenceCount collectorFirst=$collectorBeforeKeeper endByNext=$endByNext"
                val problem = chapterEndInterference(interference, endOfChapterTimer, sentenceCount, collectorBeforeKeeper, endByNext)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "the next chapter started after the Stop in ${failures.size} of $interleavings interleavings")
    }

    private suspend fun TestScope.chapterEndInterference(
        interference: Interference,
        endOfChapterTimer: Boolean,
        sentenceCount: Int,
        collectorBeforeKeeper: Boolean,
        endByNext: Boolean,
    ): String? {
        val run = newRun(UnconfinedTestDispatcher(testScheduler))
        try {
            val engine = run.engine
            assertTrue(engine.takePlayback(7L))
            run.scope.launch { playChapter(engine, "one.xhtml", sentences(sentenceCount)) }
            reportStarted(run.player)
            val interfere = { run.scope.launch { engine.chapterCompleted.collect { interference.run(engine) } } }
            if (collectorBeforeKeeper) interfere()
            val keeping = keeper(run, endOfChapterTimer).start(run.scope)
            runCurrent()
            if (!collectorBeforeKeeper) interfere()
            runCurrent()
            repeat(sentenceCount) { index ->
                if (endByNext && index == sentenceCount - 1) engine.skipToNextSentence() else run.player.finishCurrentItem()
                runCurrent()
            }
            advanceTimeBy(5_000L)
            runCurrent()
            return verdict(run, keeping)
        } finally {
            finish(run)
        }
    }

    // ---- QA-BUG-1167: the token of a wait for Play is the one at the Play ----

    private enum class Wait { END_OF_CHAPTER, UNREADABLE_CHAPTER }

    /** Where the Stop lands relative to the Play that ends the wait. */
    private enum class Landing { SAME_BLOCK_AS_PLAY, AFTER_THE_KEEPER_RESUMED }

    @Test
    fun `QA-BUG-1167 a Stop that follows the Play before the keeper resumes leaves the next chapter unstarted`() = runTest {
        val failures = mutableListOf<String>()
        var interleavings = 0
        for (interference in Interference.entries) for (wait in Wait.entries) for (sentenceCount in 1..3) {
            // The keeper's scope on the app's dispatcher: a Play that resumes it inline; and one that resumes it a turn later.
            for (deferredResume in listOf(false, true)) for (landing in Landing.entries) {
                // After the keeper resumed, a Stop that ends the reading stops what it started: only the end state counts.
                if (landing == Landing.AFTER_THE_KEEPER_RESUMED && interference !in listOf(Interference.STOP, Interference.REVOKE)) continue
                interleavings++
                val label = "$interference wait=$wait sentences=$sentenceCount deferredResume=$deferredResume landing=$landing"
                val problem = stopAfterPlay(interference, wait, sentenceCount, deferredResume, landing)
                if (problem != null) failures += "$label: $problem"
            }
        }
        assertTrue(interleavings >= 50, "only $interleavings interleavings ran")
        assertEquals(emptyList(), failures, "the next chapter started after the Stop in ${failures.size} of $interleavings interleavings")
    }

    private suspend fun TestScope.stopAfterPlay(
        interference: Interference,
        wait: Wait,
        sentenceCount: Int,
        deferredResume: Boolean,
        landing: Landing,
    ): String? {
        val keeperDispatcher = if (deferredResume) StandardTestDispatcher(testScheduler) else UnconfinedTestDispatcher(testScheduler)
        val run = newRun(UnconfinedTestDispatcher(testScheduler), keeperDispatcher)
        try {
            val engine = run.engine
            assertTrue(engine.takePlayback(7L))
            run.scope.launch { playChapter(engine, "one.xhtml", sentences(sentenceCount)) }
            reportStarted(run.player)
            var twoReads = 0
            val keeping = keeper(
                run,
                endOfChapterTimer = wait == Wait.END_OF_CHAPTER,
                chapterSentences = { href ->
                    // Unreadable twice: the keeper waits at its start for Play, then tries it again.
                    if (wait == Wait.UNREADABLE_CHAPTER && href == "two.xhtml" && ++twoReads <= 2) null else sentences(2)
                },
            ).start(run.keeperScope)
            runCurrent()
            repeat(sentenceCount) {
                run.player.finishCurrentItem()
                runCurrent()
            }
            advanceTimeBy(5_000L)
            runCurrent()
            if (run.started.isNotEmpty()) return "the keeper did not wait for Play: started ${run.started}"

            when (landing) {
                // Play and the Stop in one synchronous block, as when a Play and a Stop reach the engine in one turn.
                Landing.SAME_BLOCK_AS_PLAY -> {
                    run.scope.launch {
                        run.player.reportOutsideResume()
                        interference.run(engine)
                    }
                    runCurrent()
                    advanceTimeBy(5_000L)
                    runCurrent()
                    if (run.started.isNotEmpty()) return "the next chapter started after the Stop: ${run.started}"
                }
                Landing.AFTER_THE_KEEPER_RESUMED -> {
                    run.player.reportOutsideResume()
                    runCurrent()
                    reportStarted(run.player)
                    interference.run(engine)
                    runCurrent()
                    advanceTimeBy(5_000L)
                    runCurrent()
                }
            }
            return verdict(run, keeping, mustNotStart = landing == Landing.SAME_BLOCK_AS_PLAY)
        } finally {
            finish(run)
        }
    }

    // ---- fixture ----

    private fun verdict(run: Run, keeping: Job, mustNotStart: Boolean = true): String? = when {
        mustNotStart && run.started.isNotEmpty() -> "the next chapter started: ${run.started}"
        run.engine.currentSentence.value != null -> "a sentence reads after the Stop: ${run.engine.currentSentence.value?.text}"
        !keeping.isCompleted -> "the keeper lives on after the Stop"
        else -> null
    }

    private fun TestScope.newRun(engineDispatcher: kotlinx.coroutines.CoroutineDispatcher, keeperDispatcher: kotlinx.coroutines.CoroutineDispatcher = engineDispatcher): Run {
        val player = FakeTtsEnginePlayer()
        val job = Job(backgroundScope.coroutineContext[Job])
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = FakeSentenceAudioSource(directory),
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = engineDispatcher,
        )
        return Run(engine, player, CoroutineScope(job + engineDispatcher), CoroutineScope(job + keeperDispatcher), job)
    }

    private fun finish(run: Run) {
        run.engine.stop()
        run.engine.close()
        run.job.cancel()
    }

    private fun sentences(count: Int) = List(count) { index -> TtsSentence(index, "parrot-sentence-$index", "Sentence $index.") }

    private fun keeper(
        run: Run,
        endOfChapterTimer: Boolean,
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
        sleepTimer = if (endOfChapterTimer) KeptSleepTimer(atChapterEnd = true) else null,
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

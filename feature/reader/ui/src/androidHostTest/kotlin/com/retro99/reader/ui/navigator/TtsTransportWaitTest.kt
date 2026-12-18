package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toOkioPath

/**
 * The play/pause press while reading is on but nothing is audible (D1, B2): in a wait it
 * pauses and the next press resumes the same sentence; during a start it cancels the start;
 * a start that takes too long keeps the place. Real [TtsPlaybackAttempts.onTogglePressed]
 * and a real [TtsReadAloudEngine] behind the player seam.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsTransportWaitTest {

    private val audioDirectory: File = Files.createTempDirectory("tts-transport").toFile()
    private val player = FakeTtsEnginePlayer()
    private val audioSource = FakeSentenceAudioSource(audioDirectory.toOkioPath())
    private val uncaught = mutableListOf<Throwable>()
    private val scopes = mutableListOf<CoroutineScope>()
    private var engine: TtsReadAloudEngine? = null

    private val sentences = (0..4).map { index ->
        TtsSentence(index = index, elementId = "p$index", text = "Sentence $index.")
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        player.reportsPlaybackItself = true
    }

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
        engine?.close()
        Dispatchers.resetMain()
        audioDirectory.deleteRecursively()
    }

    @Test
    fun `a press in the wait pauses and the next press resumes the same sentence`() = runTest {
        val session = newSession()
        audioSource.deferredTexts += sentences.drop(1).map { it.text }
        session.start(0)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        assertTrue(session.engine.isSessionRunning.value && !session.engine.isPlaying.value, "not in a wait")

        session.toggle()
        runCurrent()
        assertFalse(session.engine.isSessionRunning.value, "the press in the wait did not pause")
        audioSource.completeSynthesis(sentences[1].text)
        runCurrent()
        assertFalse(session.engine.isPlaying.value, "sentence 1 played although paused")

        session.toggle()
        runCurrent()
        assertTrue(session.engine.isPlaying.value, "the second press did not resume")
        assertEquals(1, session.engine.currentSentenceIndex, "resumed at another sentence")
        assertTrue(uncaught.isEmpty(), "escaped: $uncaught")
    }

    @Test
    fun `a press during a start cancels it and the next press starts again`() = runTest {
        val session = newSession()
        val modelLoad = CompletableDeferred<Unit>()
        session.beforeStart = { modelLoad.await() }
        session.start(2)
        runCurrent()
        assertEquals(listOf("attempted:controls"), session.outcomes)

        session.toggle()
        runCurrent()
        assertEquals(
            listOf("attempted:controls", "cancelled:operation_cancelled:controls"),
            session.outcomes,
            "a press during the start was ignored",
        )
        assertFalse(session.engine.isSessionRunning.value)

        session.beforeStart = {}
        session.toggle()
        runCurrent()
        assertTrue(session.engine.isPlaying.value, "the next press did not start reading")
        assertTrue(uncaught.isEmpty(), "escaped: $uncaught")
    }

    @Test
    fun `a press while the first sentence is made pauses without a start timeout`() = runTest {
        val session = newSession()
        audioSource.deferredTexts += sentences[2].text
        session.start(2)
        runCurrent()
        assertTrue(session.engine.isSessionRunning.value)

        session.toggle()
        runCurrent()
        advanceTimeBy(START_TIMEOUT_MS + 1)
        runCurrent()

        assertTrue(
            session.outcomes.none { it.startsWith("failed") },
            "the paused start still failed: ${session.outcomes}",
        )
        assertEquals(2, session.engine.currentSentenceIndex, "the pause lost the place")
    }

    @Test
    fun `a start timeout keeps the sentence and Play starts it again`() = runTest {
        val session = newSession()
        audioSource.deferredTexts += sentences[2].text
        session.start(2)
        runCurrent()

        advanceTimeBy(START_TIMEOUT_MS + 1)
        runCurrent()
        assertTrue(session.outcomes.contains("failed:start_timeout:controls"), "${session.outcomes}")
        assertEquals(2, session.engine.currentSentenceIndex, "the timeout threw the place away")
        assertEquals(sentences[2], session.engine.currentSentence.value)
        assertFalse(session.engine.isSessionRunning.value, "a timed-out start still says it is running")

        session.toggle()
        runCurrent()
        audioSource.completeSynthesis(sentences[2].text)
        runCurrent()
        assertTrue(session.engine.isPlaying.value, "Play after the timeout did not read")
        assertEquals(2, session.engine.currentSentenceIndex)
        assertTrue(uncaught.isEmpty(), "escaped: $uncaught")
    }

    @Test
    fun `a sentence that arrives while paused in a wait is highlighted only on resume`() = runTest {
        // RA-22: paused in the wait, the pending sentence arrived, the player became ready and
        // its length moved the highlight and turned the page although nothing was reading.
        val session = newSession()
        val highlighted = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            followSentenceHighlight(session.engine) { sentence, _ -> highlighted += sentence.index }
        }
        audioSource.deferredTexts += sentences.drop(1).map { it.text }
        session.start(0)
        runCurrent()
        player.finishCurrentItem()
        runCurrent()
        session.toggle()
        runCurrent()
        assertFalse(session.engine.isSessionRunning.value, "not paused")

        audioSource.completeSynthesis(sentences[1].text)
        runCurrent()
        player.reportReady()
        runCurrent()
        assertEquals(listOf(0), highlighted, "the highlight moved (and the page turned) while paused")

        session.toggle()
        runCurrent()
        assertEquals(listOf(0, 1), highlighted, "resuming did not show the sentence")
    }

    private inner class Session(val engine: TtsReadAloudEngine, scope: CoroutineScope) {
        val outcomes = mutableListOf<String>()
        var beforeStart: suspend () -> Unit = {}

        val attempts = TtsPlaybackAttempts(
            scope = scope,
            startupTimeoutMs = START_TIMEOUT_MS,
            engine = engine,
            nowMs = { 0L },
            restartAtIndex = { index -> play(index) },
        )

        fun start(index: Int) {
            attempts.request(TtsPlaybackAction.CONTROLS) { attempt -> freshStart(attempt, index) }
        }

        /** `ReadAloudController.togglePlayback`. */
        fun toggle() {
            attempts.onTogglePressed(
                resume = { attempt ->
                    attempts.prepareStart(attempt)
                    engine.resume()
                    null
                },
                freshStart = { attempt -> freshStart(attempt, 0) },
            )
        }

        private suspend fun freshStart(attempt: TtsPlaybackAttempt, index: Int): TtsPlaybackFailureReason? {
            beforeStart()
            attempts.prepareStart(attempt)
            engine.setPlaybackOperationCorrelationId(attempt.correlationId)
            engine.setSentences(sentences)
            play(index)
            return null
        }

        suspend fun play(index: Int) {
            engine.playFrom(index, VOICE_ID, 1f, 1f, completeChapterOnEnd = true, showPlaybackNotification = false)
        }
    }

    private fun TestScope.newSession(): Session {
        val context: CoroutineContext = StandardTestDispatcher(testScheduler) +
            CoroutineExceptionHandler { _, error -> uncaught += error }
        val created = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(),
            audioGenerator = audioSource,
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = context,
        )
        engine = created
        val scope = CoroutineScope(SupervisorJob() + context)
        scopes += scope
        val session = Session(created, scope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.attempts.operations.collect { operation ->
                session.outcomes += when (operation) {
                    is TtsPlaybackOperation.Attempted -> "attempted"
                    is TtsPlaybackOperation.Succeeded -> "succeeded"
                    is TtsPlaybackOperation.Failed -> "failed:${operation.reasonCode.analyticsValue}"
                    is TtsPlaybackOperation.Cancelled -> "cancelled:${operation.reasonCode.analyticsValue}"
                } + ":${operation.action.analyticsValue}"
            }
        }
        return session
    }

    private companion object {
        const val VOICE_ID = "en-us"
        const val START_TIMEOUT_MS = 30_000L
    }
}

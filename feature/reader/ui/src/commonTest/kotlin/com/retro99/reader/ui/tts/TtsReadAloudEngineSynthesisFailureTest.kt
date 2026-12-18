package com.retro99.reader.ui.tts

import okio.Path

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * TTS-F01 and TTS-F02: a sentence that fails synthesis on a path the user did not start.
 * Sentence 0 plays, sentence 1 fails — once by returning an error result, once by
 * throwing — and the engine is pushed onto it by each of the four entry paths that do not
 * go through `AndroidTtsController.requestPlayback`.
 *
 * Each case wants: nothing escapes the engine's scope, exactly one
 * `PlaybackFailure(SYNTHESIS_FAILED)` on `playbackFailures`, and the engine stopped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsReadAloudEngineSynthesisFailureTest {

    private enum class FailureMode { ERROR_RESULT, THROWN }

    private val audioDirectory: Path = createTestDirectory("tts-engine-failure")
    private val player = FakeTtsEnginePlayer()
    private val playerProvider = FakeTtsEnginePlayerProvider(player)
    private val audioSource = FakeSentenceAudioSource(audioDirectory)
    private val mediaSession by lazy { FakeReadAloudMediaSession() }

    /** Everything that escaped the engine's own scope. */
    private val uncaught = mutableListOf<Throwable>()

    private var engine: TtsReadAloudEngine? = null

    private val sentences = listOf(
        TtsSentence(index = 0, elementId = "p0", text = "Sentence zero."),
        TtsSentence(index = 1, elementId = "p1", text = "Sentence one."),
        TtsSentence(index = 2, elementId = "p2", text = "Sentence two."),
    )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        audioDirectory.deleteTestTree()
    }

    @Test
    fun `auto advance onto a sentence whose synthesis errors reports one failure`() =
        runAutoAdvanceCase(FailureMode.ERROR_RESULT)

    @Test
    fun `auto advance onto a sentence whose synthesis throws reports one failure`() =
        runAutoAdvanceCase(FailureMode.THROWN)

    @Test
    fun `skip to next onto a sentence whose synthesis errors reports one failure`() =
        runSkipToNextCase(FailureMode.ERROR_RESULT)

    @Test
    fun `skip to next onto a sentence whose synthesis throws reports one failure`() =
        runSkipToNextCase(FailureMode.THROWN)

    @Test
    fun `skip to previous onto a sentence whose synthesis errors reports one failure`() =
        runSkipToPreviousCase(FailureMode.ERROR_RESULT)

    @Test
    fun `skip to previous onto a sentence whose synthesis throws reports one failure`() =
        runSkipToPreviousCase(FailureMode.THROWN)

    @Test
    fun `seeking onto a sentence whose synthesis errors reports one failure`() =
        runChapterSeekCase(FailureMode.ERROR_RESULT)

    @Test
    fun `seeking onto a sentence whose synthesis throws reports one failure`() =
        runChapterSeekCase(FailureMode.THROWN)

    /**
     * A user start that fails must stay a thrown [TtsPlaybackStartException] and emit
     * nothing on `playbackFailures`, so the user sees one Failed outcome and not two.
     * `AndroidTtsController.requestPlayback` turns the throw into one Failed
     * (`AndroidTtsController.kt:689-713`), and its `playbackFailures` collector
     * (`:240-263`) would turn any event into a second one: when the catch has already
     * cleared the attempt, that collector takes its `else` branch and emits an
     * ACTIVE_PLAYBACK Failed of its own.
     */
    @Test
    fun `a user start whose synthesis fails throws and emits no failure event`() = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        audioSource.failingTexts += sentences[0].text
        engine.setSentences(sentences)

        var thrown: Throwable? = null
        launch {
            try {
                engine.playFrom(
                    index = 0,
                    voiceId = VOICE_ID,
                    rate = 1f,
                    pitch = 1f,
                    completeChapterOnEnd = true,
                    showPlaybackNotification = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                thrown = error
            }
        }
        advanceUntilIdle()

        assertEquals(
            TtsPlaybackFailureReason.SYNTHESIS_FAILED,
            (thrown as? TtsPlaybackStartException)?.reasonCode,
            "expected a TtsPlaybackStartException out of playFrom, got $thrown",
        )
        assertEquals(emptyList(), failures, "the user-start path must emit no failure event")
        assertEquals(emptyList(), uncaught.map { error -> error.toString() })
        assertEquals(-1, engine.currentSentenceIndex)
        assertEquals(false, engine.isLoading.value)
    }

    private fun runAutoAdvanceCase(mode: FailureMode) = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        failSecondSentence(mode)
        engine.setSentences(sentences)
        startAt(engine, index = 0)

        // Sentence 0 played out; the engine advances to sentence 1 on its own.
        player.finishCurrentItem()
        advanceUntilIdle()

        assertOneSynthesisFailure(engine, failures)
    }

    private fun runSkipToNextCase(mode: FailureMode) = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        failSecondSentence(mode)
        engine.setSentences(sentences)
        startAt(engine, index = 0)

        engine.skipToNextSentence()
        advanceUntilIdle()

        assertOneSynthesisFailure(engine, failures)
    }

    private fun runSkipToPreviousCase(mode: FailureMode) = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        failSecondSentence(mode)
        engine.setSentences(sentences)
        startAt(engine, index = 2)

        engine.skipToPreviousSentence()
        advanceUntilIdle()

        assertOneSynthesisFailure(engine, failures)
    }

    private fun runChapterSeekCase(mode: FailureMode) = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        failSecondSentence(mode)
        engine.setSentences(sentences)
        startAt(engine, index = 0)

        // Past the end of sentence 0 (1_000 ms once it is synthesised), inside sentence 1.
        mediaSession.requestChapterPosition(SEEK_INTO_SECOND_SENTENCE_MS)
        advanceUntilIdle()

        assertOneSynthesisFailure(engine, failures)
    }

    // ---- fixture ----

    private fun failSecondSentence(mode: FailureMode) {
        val text = sentences[1].text
        when (mode) {
            FailureMode.ERROR_RESULT -> audioSource.failingTexts += text
            FailureMode.THROWN -> audioSource.throwingTexts += text
        }
    }

    private fun assertOneSynthesisFailure(
        engine: TtsReadAloudEngine,
        failures: List<TtsReadAloudEngine.PlaybackFailure>,
    ) {
        assertEquals(
            emptyList(),
            uncaught.map { error -> error.toString() },
            "an exception escaped the engine's scope",
        )
        assertEquals(1, failures.size, "expected exactly one playback failure, got $failures")
        assertEquals(TtsPlaybackFailureReason.SYNTHESIS_FAILED, failures.single().reasonCode)
        assertEquals(CORRELATION_ID, failures.single().correlationId)
        assertEquals(-1, engine.currentSentenceIndex)
        assertNull(engine.currentSentence.value)
        assertEquals(false, engine.isLoading.value)
        assertEquals(false, engine.isPlaying.value)
    }

    /** A sentence of the typed-in speech server's voice that fails names why (key refused, unreachable, too slow), not a bare synthesis failure. */
    @Test
    fun `a user start on the speech server's voice that fails throws the server's reason`() = runTest {
        for ((failure, expected) in listOf(
            SpeechFailure.UNAUTHORIZED to TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED,
            SpeechFailure.NETWORK to TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE,
            SpeechFailure.TIMEOUT to TtsPlaybackFailureReason.ENDPOINT_TIMEOUT,
        )) {
            val engine = createEngine()
            audioSource.failingTexts += sentences[0].text
            audioSource.failureErrors[sentences[0].text] = failure.name
            engine.setSentences(sentences)
            var thrown: Throwable? = null
            launch {
                try {
                    engine.playFrom(
                        index = 0, voiceId = ENDPOINT_VOICE_ID, rate = 1f, pitch = 1f,
                        completeChapterOnEnd = true, showPlaybackNotification = false,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    thrown = error
                }
            }
            advanceUntilIdle()
            assertEquals(expected, (thrown as? TtsPlaybackStartException)?.reasonCode, "failure $failure, got $thrown")
            engine.close()
        }
    }

    /** The shared failure field reads null (as after a preview's success): the engine's own failure reason must stay (QA-BUG-0574). */
    @Test
    fun `a speech server failure keeps its reason when the shared failure field reads null`() = runTest {
        val server = object : TtsSynthesizer by FakeTtsSynthesizer() {
            override fun lastEndpointFailure(): SpeechFailure? = null
        }
        val engine = createEngine(server)
        audioSource.failingTexts += sentences[0].text
        audioSource.failureErrors[sentences[0].text] = SpeechFailure.UNAUTHORIZED.name
        engine.setSentences(sentences)
        var thrown: Throwable? = null
        launch {
            try {
                engine.playFrom(
                    index = 0, voiceId = ENDPOINT_VOICE_ID, rate = 1f, pitch = 1f,
                    completeChapterOnEnd = true, showPlaybackNotification = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                thrown = error
            }
        }
        advanceUntilIdle()
        assertEquals(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, (thrown as? TtsPlaybackStartException)?.reasonCode, "got $thrown")
        engine.close()
    }

    @Test
    fun `a failure without a server result does not reuse a preview error`() = runTest {
        val engine = createEngine(timeoutServer)
        audioSource.failingTexts += sentences[0].text
        engine.setSentences(sentences)

        val starts = Starts(this, engine)
        starts.start(0)

        assertEquals(listOf(TtsPlaybackFailureReason.SYNTHESIS_FAILED), starts.seen)
        engine.close()
    }

    /** A later sentence that throws has no endpoint result of its own (QA-BUG-0574). */
    private fun TestScope.staleReasonCase(warmCache: Boolean) {
        val four = sentences + TtsSentence(index = 3, elementId = "p3", text = "Sentence three.")
        val server = object : TtsSynthesizer by FakeTtsSynthesizer() {
            override fun lastEndpointFailure(): SpeechFailure? = SpeechFailure.TIMEOUT
        }
        val engine = createEngine(server)
        audioSource.failingTexts += four[0].text
        audioSource.failureErrors[four[0].text] = SpeechFailure.UNAUTHORIZED.name
        audioSource.throwingTexts += four[3].text
        engine.setSentences(four)
        suspend fun play(index: Int): Throwable? = try {
            engine.playFrom(index = index, voiceId = ENDPOINT_VOICE_ID, rate = 1f, pitch = 1f, completeChapterOnEnd = true, showPlaybackNotification = false)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            error
        }
        val seen = mutableListOf<TtsPlaybackFailureReason>()
        // A play that succeeds does not return while it reads, so each step runs in its own coroutine.
        fun step(index: Int) { launch { (play(index) as? TtsPlaybackStartException)?.reasonCode?.let { seen += it } }; advanceUntilIdle() }
        if (warmCache) step(1) // reading sentence one prefetches sentence two
        step(0)
        step(if (warmCache) 2 else 1) // plays: from the cache, or freshly synthesized
        step(3)
        assertEquals(listOf(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.SYNTHESIS_FAILED), seen, "uncaught $uncaught")
        engine.close()
    }

    @Test
    fun `a sentence that plays after a speech server failure clears its reason`() = runTest { staleReasonCase(warmCache = false) }

    @Test
    fun `a sentence played from the cache after a speech server failure clears its reason`() = runTest { staleReasonCase(warmCache = true) }

    /**
     * Reasons seen by user starts of [indices], in order: each runs in its own coroutine (a start that plays does not return
     * while it reads) and ends at the first failure or when the engine is idle.
     */
    private class Starts(private val scope: TestScope, private val engine: TtsReadAloudEngine) {
        val seen = mutableListOf<TtsPlaybackFailureReason>()
        fun start(index: Int) {
            scope.launch {
                try {
                    engine.playFrom(index = index, voiceId = ENDPOINT_VOICE_ID, rate = 1f, pitch = 1f, completeChapterOnEnd = true, showPlaybackNotification = false)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    (error as? TtsPlaybackStartException)?.reasonCode?.let { seen += it }
                }
            }
            scope.advanceUntilIdle()
        }
    }

    private fun dropEveryAudioFile() = audioDirectory.listNames().forEach { systemFileSystem.delete(audioDirectory / it) }

    private val timeoutServer = object : TtsSynthesizer by FakeTtsSynthesizer() {
        override fun lastEndpointFailure(): SpeechFailure? = SpeechFailure.TIMEOUT
    }

    /** A synthesis that throws is not the server's earlier refusal of the same sentence (QA-BUG-0574). */
    @Test
    fun `a sentence whose synthesis throws after a speech server failure reports a generic failure`() = runTest {
        val engine = createEngine(timeoutServer)
        audioSource.failingTexts += sentences[0].text
        audioSource.failureErrors[sentences[0].text] = SpeechFailure.UNAUTHORIZED.name
        engine.setSentences(sentences)
        val starts = Starts(this, engine)
        starts.start(0)
        audioSource.failingTexts -= sentences[0].text
        audioSource.throwingTexts += sentences[0].text
        starts.start(0)
        assertEquals(listOf(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.SYNTHESIS_FAILED), starts.seen, "uncaught $uncaught")
        engine.close()
    }

    /** A prefetch of a later sentence fails with the server's refusal: that is not the reason for the sentence the user starts (QA-BUG-0574). */
    @Test
    fun `a prefetch of a later sentence failing does not set the reason of the sentence played now`() = runTest {
        val four = sentences + TtsSentence(index = 3, elementId = "p3", text = "Sentence three.")
        val engine = createEngine(timeoutServer)
        for (later in four.drop(1).take(2)) {
            audioSource.failingTexts += later.text
            audioSource.failureErrors[later.text] = SpeechFailure.UNAUTHORIZED.name
        }
        audioSource.throwingTexts += four[3].text
        engine.setSentences(four)
        val starts = Starts(this, engine)
        starts.start(0) // reads sentence zero; the prefetch of sentences one and two fails with the key refusal
        assertEquals(true, four[1].text in audioSource.requestedTexts, "the prefetch ran")
        starts.start(3) // its synthesis throws without an endpoint result
        assertEquals(listOf(TtsPlaybackFailureReason.SYNTHESIS_FAILED), starts.seen, "uncaught $uncaught")
        engine.close()
    }

    /** Prepared audio of another voice plays sentence zero after the server refused it: its reason is cleared (QA-BUG-0574). */
    @Test
    fun `a sentence that plays from prepared audio after a speech server failure clears its reason`() = runTest {
        val prepared = audioDirectory / "prepared.m4a"
        var preparedOn = false
        val source = object : TtsSentenceAudioSource by audioSource {
            // One sentence, so no prefetch of another one touches the reason; the chapter is prepared in another voice.
            override suspend fun preparedChapterForPlayback(bookId: String, serverId: String?, chapterHref: String, texts: List<String>, language: String?) =
                TtsPreparedChapterPlayback(
                    bookId, serverId, chapterHref, voiceId = "kokoro:heart", modelVersion = null, rate = 1f, pitch = 1f,
                    keys = listOf("k0"), durationsMs = listOf(1_000L), readLive = false,
                )

            override suspend fun preparedAudioForPlayback(bookId: String, serverId: String?, chapterHref: String, key: String): TtsSynthesisResult? {
                if (!preparedOn) return null
                prepared.writeBytes(byteArrayOf(1, 2, 3))
                return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, prepared, durationMs = 1_000L)
            }
        }
        val engine = createEngine(timeoutServer, source)
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", com.retro99.books.domain.model.BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        audioSource.failingTexts += sentences[0].text
        audioSource.failureErrors[sentences[0].text] = SpeechFailure.UNAUTHORIZED.name
        engine.setSentences(sentences.take(1))
        val starts = Starts(this, engine)
        starts.start(0)
        preparedOn = true
        starts.start(0) // plays from prepared audio, though its live synthesis still fails
        engine.setSentences(sentences.take(1))
        preparedOn = false
        dropEveryAudioFile()
        audioSource.failingTexts -= sentences[0].text
        audioSource.throwingTexts += sentences[0].text
        starts.start(0)
        assertEquals(listOf(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.SYNTHESIS_FAILED), starts.seen, "uncaught $uncaught")
        engine.close()
    }

    /** A cast sentence joined from its pieces plays after the server refused it: its reason is cleared (QA-BUG-0574). */
    @Test
    fun `a cast sentence that plays after a speech server failure clears its reason`() = runTest {
        val engine = createEngine(timeoutServer)
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", com.retro99.books.domain.model.BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.castSource = { _, _, _ -> listOf(listOf(com.retro99.reader.domain.cast.SpokenPiece("A piece.", "voice-x"))) }
        audioSource.failingTexts += "A piece."
        audioSource.failingTexts += sentences[0].text
        audioSource.failureErrors[sentences[0].text] = SpeechFailure.UNAUTHORIZED.name
        engine.setSentences(sentences.take(1))
        val starts = Starts(this, engine)
        starts.start(0) // the piece fails, so the narrator reads it and the server refuses
        audioSource.failingTexts -= "A piece."
        starts.start(0) // the cast plays, though the narrator's synthesis still fails
        engine.setSentences(sentences.take(1))
        dropEveryAudioFile()
        audioSource.throwingTexts += "A piece."
        starts.start(0)
        assertEquals(listOf(TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED, TtsPlaybackFailureReason.SYNTHESIS_FAILED), starts.seen, "uncaught $uncaught")
        engine.close()
    }

    private fun TestScope.createEngine(synthesizer: TtsSynthesizer = FakeTtsSynthesizer(), source: TtsSentenceAudioSource = audioSource): TtsReadAloudEngine =
        TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = source,
            mediaSession = mediaSession,
            playerProvider = playerProvider,
            mainContext = StandardTestDispatcher(testScheduler) +
                    CoroutineExceptionHandler { _, error -> uncaught += error },
        ).also { created ->
            created.setPlaybackOperationCorrelationId(CORRELATION_ID)
            engine = created
        }

    /** A user start that succeeds, with the player reporting playback as it would. */
    private fun TestScope.startAt(engine: TtsReadAloudEngine, index: Int) {
        launch {
            try {
                engine.playFrom(
                    index = index,
                    voiceId = VOICE_ID,
                    rate = 1f,
                    pitch = 1f,
                    completeChapterOnEnd = true,
                    showPlaybackNotification = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                throw AssertionError("the user start itself failed", error)
            }
        }
        advanceUntilIdle()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
    }

    private fun TestScope.collectFailures(
        engine: TtsReadAloudEngine,
    ): List<TtsReadAloudEngine.PlaybackFailure> {
        val collected = mutableListOf<TtsReadAloudEngine.PlaybackFailure>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.playbackFailures.collect { failure -> collected += failure }
        }
        return collected
    }

    private companion object {
        const val VOICE_ID = "en-us"
        const val CORRELATION_ID = "correlation-1"
        const val SEEK_INTO_SECOND_SENTENCE_MS = 1_500L
    }
}

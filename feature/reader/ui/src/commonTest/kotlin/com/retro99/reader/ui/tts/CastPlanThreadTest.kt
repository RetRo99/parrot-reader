package com.retro99.reader.ui.tts

import com.retro99.reader.domain.cast.SpokenPiece
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse

/** Reading a chapter's text and building its cast plan is heavy: the engine must not do it on the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class CastPlanThreadTest {
    private val dir = createTestDirectory("cast-thread")
    private val source = FakeSentenceAudioSource(dir)
    private val info = TtsPlaybackInfo("local", "book-1", com.retro99.books.domain.model.BookType.EBOOK, "Book", "Chapter", null, "c.xhtml")
    private var created: TtsReadAloudEngine? = null

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterTest fun tearDown() { created?.close(); Dispatchers.resetMain() }

    @Test fun `the cast plan is built off the main dispatcher`() = runTest {
        // Repeated: QA-BUG-3414 was a rare race, so a regression shows up here.
        repeat(100) { builtOffMain(); created?.close(); created = null }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.builtOffMain() {
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = source, mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(FakeTtsEnginePlayer()), mainContext = Dispatchers.Main,
        ).also { created = it }
        val builtOn = CompletableDeferred<kotlin.coroutines.CoroutineContext.Element?>()
        engine.castSource = { _, _, _ ->
            builtOn.complete(currentCoroutineContext()[ContinuationInterceptor])
            // Park here: the engine resuming on this Default thread would mutate the fakes while the test thread closes it (QA-BUG-3414).
            awaitCancellation()
        }
        engine.setPlaybackInfo(info)
        engine.setSentences(listOf(TtsSentence(0, "p0", "Narration one."), TtsSentence(1, "p1", "“Hello,” said Anne.")))

        val job = launch(Dispatchers.Main) { engine.playFrom(0, "narr", 1f, 1f, showPlaybackNotification = false) }
        val dispatcher = withContext(Dispatchers.Default) { withTimeout(10_000) { builtOn.await() } }

        assertFalse(dispatcher is MainCoroutineDispatcher, "the plan was built on the main dispatcher: $dispatcher")
        job.cancelAndJoin()
    }
}

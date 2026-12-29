package com.retro99.reader.ui.tts

import okio.Path

import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryEntity
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.setMain

/**
 * What [TtsReadAloudEngine] does today, pinned before anything is changed. The engine is
 * driven through the player seam, so no Android runtime is involved.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsReadAloudEngineTest {

    private val audioDirectory: Path = createTestDirectory("tts-engine")
    private val mediaSession = FakeReadAloudMediaSession()
    private val player = FakeTtsEnginePlayer()
    private val playerProvider = FakeTtsEnginePlayerProvider(player)
    private val audioSource = FakeSentenceAudioSource(audioDirectory)

    /** Everything that escaped the engine's own scope. */
    private val uncaught = mutableListOf<Throwable>()

    private var engine: TtsReadAloudEngine? = null

    private val lastChapter =
        TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml", isLastChapter = true)

    private val sentences = listOf(
        TtsSentence(index = 0, elementId = "p0", text = "Sentence zero."),
        TtsSentence(index = 1, elementId = "p1", text = "Sentence one."),
        TtsSentence(index = 2, elementId = "p2", text = "Sentence two."),
    )

    @Test
    fun `live lookahead finishes the next sentence before starting a farther one`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter)
        engine.setSentences(sentences)
        val next = sentences[1].text
        audioSource.deferredTexts += next

        assertNull(userStart(engine, index = 0))
        assertTrue(audioSource.isAwaitingCompletion(next))
        assertEquals(sentences.take(2).map { it.text }, audioSource.requestedTexts)

        audioSource.completeSynthesis(next)
        advanceUntilIdle()

        assertEquals(sentences.map { it.text }, audioSource.requestedTexts)
    }

    @Test
    fun `completed default-system sentence is persisted without a reader-flow subscriber`() = runTest {
        val history = RecordingHistory()
        val engine = createEngine(history)
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "text/c1.xhtml"))
        engine.setSentences(sentences)
        launch { engine.playFrom(0, null, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        startedPlaying()

        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals(1, history.rows.size)
        assertEquals("book-1", history.rows.single().bookId)
        assertEquals("text/c1.xhtml", history.rows.single().chapterHref)
        assertEquals(0, history.rows.single().sentenceIndex)
        assertEquals("system", history.rows.single().voiceKind)
        assertNull(history.rows.single().voiceId)
        assertEquals(3, history.rows.single().sentenceCount)
    }

    @Test
    fun `QA-BUG-0672 - a sentence heard in the own voice is recorded as neural`() = runTest {
        val history = RecordingHistory()
        val engine = createEngine(history)
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "text/c1.xhtml"))
        engine.setSentences(sentences)
        launch { engine.playFrom(0, OWN_VOICE_ID, 1f, 1f, showPlaybackNotification = false) }
        advanceUntilIdle()
        startedPlaying()

        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals("neural", history.rows.single().voiceKind)
        assertEquals(OWN_VOICE_ID, history.rows.single().voiceId)
    }

    @Test
    fun `RA-62 - the book's language reaches every synthesis and key the engine asks for`() = runTest {
        val engine = createEngine()
        val savedAudio = collectLiveAudio(engine)
        val languages = mutableListOf<String?>()
        audioSource.onPreparedChapterLookup = { language -> languages += language }
        engine.setPlaybackInfo(
            TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml", bookLanguage = "fr-FR"),
        )
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals(listOf<String?>("fr-FR"), languages.distinct(), "the prepared chapter lookup")
        assertTrue(audioSource.requests.isNotEmpty())
        assertEquals(listOf<String?>("fr-FR"), audioSource.requests.map { request -> request.language }.distinct())
        assertEquals(sentences.map { sentence -> "${sentence.text}|$VOICE_ID|1.0|1.0|fr-FR" }, savedAudio.single().keys.value)
    }

    @Test
    fun `the chapter in the active playback session stays protected while paused`() = runTest {
        val engine = createEngine()
        val id = PreparedChapterId("book-1", "local", "chapter.xhtml")
        engine.setPlaybackInfo(
            TtsPlaybackInfo(
                serverId = "local",
                bookUuid = "book-1",
                bookType = BookType.EBOOK,
                bookTitle = "Book",
                chapterTitle = "Chapter",
                coverArtwork = null,
                chapterHref = id.chapterHref,
            ),
        )
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        assertTrue(engine.isChapterActive(id))
        engine.pause()
        assertTrue(engine.isChapterActive(id))
        engine.stop()
        assertEquals(false, engine.isChapterActive(id))
    }

    @Test
    fun `a paused session is still in use but not running`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(
            TtsPlaybackInfo(
                serverId = "local", bookUuid = "book-1", bookType = BookType.EBOOK, bookTitle = "Book",
                chapterTitle = "Chapter", coverArtwork = null, chapterHref = "chapter.xhtml",
            ),
        )
        engine.setSentences(sentences)
        assertEquals(false, engine.isInUse)
        userStart(engine, index = 0)
        startedPlaying()
        assertEquals(true, engine.isInUse)
        engine.pause()
        assertEquals(false, engine.isSessionRunning.value)
        assertEquals(true, engine.isInUse, "A paused session holds its model: pause is not idle")
        engine.stop()
        assertEquals(false, engine.isInUse)
    }

    /** Round 6 (a): backgrounded, a paused session lets its model go; one that plays or starts keeps it. */
    @Test
    fun `a paused session is in use but not playing or starting`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(
            TtsPlaybackInfo(
                serverId = "local", bookUuid = "book-1", bookType = BookType.EBOOK, bookTitle = "Book",
                chapterTitle = "Chapter", coverArtwork = null, chapterHref = "chapter.xhtml",
            ),
        )
        engine.setSentences(sentences)
        assertEquals(false, engine.isPlayingOrStarting)
        userStart(engine, index = 0)
        startedPlaying()
        assertEquals(true, engine.isPlayingOrStarting)
        engine.pause()
        assertEquals(true, engine.isInUse)
        assertEquals(false, engine.isPlayingOrStarting, "A paused session counted as playing")
    }

    @Test
    fun `a completed live sentence exposes its WAV and ordered prepared keys`() = runTest {
        val engine = createEngine()
        val id = PreparedChapterId("book-1", "local", "chapter.xhtml")
        val savedAudio = collectLiveAudio(engine)
        engine.setPlaybackInfo(
            TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, id.chapterHref),
        )
        engine.setSentences(sentences)
        userStart(engine, index = 0, pitch = 1.3f)
        startedPlaying()

        player.finishCurrentItem()
        advanceUntilIdle()

        val live = savedAudio.single()
        assertEquals(id, live.id)
        assertEquals(PreparedVoiceSettings(VOICE_ID, null, 1f, 1.3f), live.settings)
        assertEquals(sentences.map { sentence -> "${sentence.text}|$VOICE_ID|1.0|1.3" }, live.keys.value)
        assertEquals(live.keys.value?.first(), live.key)
        assertEquals("wav", live.wav.extension)
    }

    @Test
    fun `starting playback needs no prepared save keys even in a long chapter`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.setSentences(List(1_200) { i -> TtsSentence(index = i, elementId = "p$i", text = "Sentence $i.") })

        assertNull(userStart(engine, index = 0))
        assertTrue(audioSource.requests.isNotEmpty(), "live synthesis already started")
        assertEquals(0, audioSource.preparedKeyCalls, "playback does not need the chapter's save keys")
    }

    @Test
    fun `the chapter's prepared keys are computed once per chapter not per sentence`() = runTest {
        val engine = createEngine()
        val savedAudio = collectLiveAudio(engine)
        val chapter = List(8) { i -> TtsSentence(index = i, elementId = "p$i", text = "Sentence $i.") }
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.setSentences(chapter)
        userStart(engine, index = 0)
        startedPlaying()
        repeat(3) {
            player.finishCurrentItem()
            advanceUntilIdle()
        }
        engine.skipToPreviousSentence()
        advanceUntilIdle()

        assertEquals(3, savedAudio.size)
        savedAudio.forEach { assertEquals(chapter.size, it.keys.value?.size) }
        assertEquals(chapter.size, audioSource.preparedKeyCalls, "prepared keys computed for an 8-sentence chapter")
    }

    @Test
    fun `seek pause and resume keep the chapter's keys and only a new chapter computes them again`() = runTest {
        val engine = createEngine()
        val savedAudio = collectLiveAudio(engine)
        val chapter = List(20) { i -> TtsSentence(index = i, elementId = "p$i", text = "Sentence $i.") }
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        engine.setSentences(chapter)
        userStart(engine, index = 0)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()
        assertEquals(chapter.size, savedAudio.single().keys.value?.size)

        // A seek well past what was made ahead, then pause and resume.
        userStart(engine, index = 15)
        startedPlaying()
        engine.pause()
        player.reportPlaying(false)
        engine.resume()
        player.reportPlaying(true)
        userStart(engine, index = 3)
        startedPlaying()
        advanceUntilIdle()
        assertEquals(chapter.size, audioSource.preparedKeyCalls, "keys after seeks, pause and resume in one chapter")

        val next = List(5) { i -> TtsSentence(index = i, elementId = "q$i", text = "Next $i.") }
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter 2", null, "d.xhtml"))
        engine.setSentences(next)
        userStart(engine, index = 0)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()
        assertEquals(next.size, savedAudio.last().keys.value?.size)
        assertEquals(chapter.size + next.size, audioSource.preparedKeyCalls, "a new chapter computes its own keys")
    }

    @Test
    fun `a delayed save uses the chapter and voice that produced the heard WAV`() = runTest {
        val lexicon = PronunciationLexicon(InMemoryPreferences())
        val previous = SpokenTexts.testing
        SpokenTexts.testing = lexicon
        try {
            val synthesizer = FakeTtsSynthesizer().apply { modelVersion = "played-pack" }
            val engine = createEngine(synthesizer = synthesizer)
            val savedAudio = collectLiveAudio(engine)
            val info = TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml")
            lexicon.save(info.bookUuid, PronunciationRule("Sentence", "Original"), PronunciationScope.Book)
            engine.setPlaybackInfo(info)
            engine.setSentences(sentences)
            userStart(engine, index = 0)
            startedPlaying()
            player.finishCurrentItem()
            advanceUntilIdle()

            val save = savedAudio.single()
            synthesizer.modelVersion = "new-pack"
            lexicon.save(info.bookUuid, PronunciationRule("Sentence", "Updated"), PronunciationScope.Book)
            engine.setPlaybackInfo(info.copy(chapterHref = "next.xhtml"))
            engine.setSentences(listOf(TtsSentence(index = 0, elementId = "next", text = "Next.")))

            assertEquals(0, audioSource.preparedKeyCalls)
            assertEquals("c.xhtml", save.id.chapterHref)
            assertEquals("Original zero.|$VOICE_ID|1.0|1.0", save.key)
            assertEquals(listOf("played-pack"), audioSource.preparedModelVersions.distinct())
            assertEquals(sentences.size, audioSource.preparedKeyCalls)
        } finally {
            SpokenTexts.testing = previous
        }
    }

    @BeforeTest
    fun setUp() {
        // MediaPlaybackController builds a main-dispatcher scope of its own.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        engine?.close()
        Dispatchers.resetMain()
        audioDirectory.deleteTestTree()
    }

    @Test
    fun `playing from the first sentence makes it current and playing`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)

        val failure = userStart(engine, index = 0)
        startedPlaying()

        assertNull(failure)
        assertEquals(sentences[0], engine.currentSentence.value)
        assertEquals(0, engine.currentSentenceIndex)
        assertEquals(3, engine.sentenceCount.value)
        assertTrue(engine.isPlaying.value)
        assertEquals(false, engine.isLoading.value)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `a sentence playing out advances to the next sentence`() = runTest {
        val engine = createEngine()
        val finished = collectFinished(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        player.finishCurrentItem()
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex)
        assertEquals(sentences[1], engine.currentSentence.value)
        assertEquals(listOf(sentences[0]), finished)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `the last sentence ending completes the chapter once and stops`() = runTest {
        val engine = createEngine()
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        repeat(sentences.size) {
            player.finishCurrentItem()
            advanceUntilIdle()
        }

        assertEquals(1, chapterCompletions.size)
        assertNull(engine.currentSentence.value)
        assertEquals(-1, engine.currentSentenceIndex)
        assertEquals(false, engine.isPlaying.value)
        assertEquals(false, engine.isLoading.value)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `pause then resume keeps the sentence index`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 1)
        startedPlaying()

        engine.pause()
        player.reportPlaying(false)

        assertEquals(1, engine.currentSentenceIndex)
        assertEquals(sentences[1], engine.currentSentence.value)
        assertEquals(false, engine.isPlaying.value)

        engine.resume()
        player.reportPlaying(true)

        assertEquals(1, engine.currentSentenceIndex)
        assertTrue(engine.isPlaying.value)
        assertTrue(player.commands.contains("pause"))
        assertEquals(2, player.commands.count { it == "play" })
    }

    @Test
    fun `stop clears the current sentence and index`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        engine.stop()
        advanceUntilIdle()

        assertNull(engine.currentSentence.value)
        assertEquals(-1, engine.currentSentenceIndex)
        assertEquals(false, engine.isPlaying.value)
        assertEquals(false, engine.isLoading.value)
        assertEquals(0, engine.currentSentenceDurationMs.value)
        // The sentence list itself survives a stop.
        assertEquals(3, engine.sentenceCount.value)
    }

    @Test
    fun `a second play request while the first is synthesising wins`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)

        launch { runCatching { play(engine, index = 0) } }
        launch { runCatching { play(engine, index = 2) } }
        advanceUntilIdle()
        startedPlaying()

        assertEquals(2, engine.currentSentenceIndex)
        assertEquals(sentences[2], engine.currentSentence.value)
        val lastPlaylist = player.commands.last { it.startsWith("setItems:") }
        assertEquals("setItems:tts::2", lastPlaylist)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `skip to next sentence plays the next one`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        engine.skipToNextSentence()
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex)
        assertEquals(sentences[1], engine.currentSentence.value)
        // Sentence 2 is already synthesised, so it is queued behind the skip target.
        assertEquals(
            "setItems:tts::1,tts::2",
            player.commands.last { it.startsWith("setItems:") },
        )
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `a next-sentence request from the media session moves one sentence on`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        mediaSession.requestNextSentence()
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `skip to next on the last sentence completes the chapter and stops`() = runTest {
        val engine = createEngine()
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()

        engine.skipToNextSentence()
        advanceUntilIdle()

        assertEquals(1, chapterCompletions.size)
        assertEquals(-1, engine.currentSentenceIndex)
        assertNull(engine.currentSentence.value)
    }

    /** RA-7: after the last chapter ended, Previous from the notification or lock screen reads again. */
    @Test
    fun `Previous from the media session after the chapter ended reads the last sentence again`() = runTest {
        val engine = createEngine()
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        assertEquals(1, chapterCompletions.size)

        mediaSession.requestPreviousSentence()
        advanceUntilIdle()

        assertEquals(2, engine.currentSentenceIndex, "Previous after the end did not read again")
        assertTrue(engine.isSessionRunning.value)
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29: at the book's end, Next from the notification stays at the end, even after a seek. */
    @Test
    fun `Next from the media session after the chapter ended does not start the chapter again`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter)
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()

        mediaSession.requestNextSentence()
        advanceUntilIdle()
        assertEquals(-1, engine.currentSentenceIndex, "Next after the end started the chapter again")
        // Round 2: Next at the end keeps nothing; a held Next would move whatever start came next.
        handOverStart(engine, index = 1)
        assertEquals(1, engine.currentSentenceIndex, "Next at the book's end was kept and moved the next start")
        assertEquals(1, chapterCompletions.size)
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29: at the book's end, a seek does not make Next start reading. */
    @Test
    fun `Next after a seek at the book's end does not start reading`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter)
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()

        mediaSession.requestChapterPosition(0L)
        advanceUntilIdle()
        mediaSession.requestNextSentence()
        advanceUntilIdle()
        assertEquals(-1, engine.currentSentenceIndex, "Next after a seek at the end started reading")
        assertFalse(engine.isSessionRunning.value)
        assertEquals(1, chapterCompletions.size)
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29 review: the stop that follows the book's end does not forget it; Previous reads again. */
    @Test
    fun `Previous after the book ended and reading stopped reads the last sentence again`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter)
        val chapterCompletions = collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()
        assertEquals(1, chapterCompletions.size)

        engine.stop()
        advanceUntilIdle()
        mediaSession.requestPreviousSentence()
        advanceUntilIdle()

        assertEquals(2, engine.currentSentenceIndex, "the stop after the end made Previous do nothing")
        assertTrue(engine.isSessionRunning.value)
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29 review: Next in a chapter hand-over, before the first sentence starts, is not dropped. */
    @Test
    fun `Next before a chapter's first sentence starts moves to the sentence after it`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter.copy(isLastChapter = false))
        collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()

        mediaSession.requestNextSentence()
        advanceUntilIdle()
        engine.stop() // the locator move to the next chapter
        engine.setSentences(sentences.map { it.copy(elementId = "next-${it.elementId}") })
        handOverStart(engine, index = 0)

        assertEquals(1, engine.currentSentenceIndex, "Next in the hand-over was dropped")
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29 round 2: Next while a Play is still starting moves that start one sentence on. */
    @Test
    fun `Next while a start is under way moves that start on`() = runTest {
        val engine = createEngine()
        val lookup = CompletableDeferred<Unit>()
        audioSource.preparedLookupGate = lookup
        engine.setPlaybackInfo(lastChapter)
        engine.setSentences(sentences)
        launch { play(engine, index = 0) }
        runCurrent()
        assertEquals(-1, engine.currentSentenceIndex, "precondition: the start is still under way")

        mediaSession.requestNextSentence()
        lookup.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex, "Next during the start was dropped")
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29 round 2: with reading stopped no start is coming, so Next keeps nothing for the next Play. */
    @Test
    fun `Next with reading stopped does not move the next Play`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 1)
        startedPlaying()
        engine.stop()
        advanceUntilIdle()

        mediaSession.requestNextSentence()
        advanceUntilIdle()
        userStart(engine, index = 1)
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex, "Next while stopped moved the next Play one sentence on")
        assertTrue(uncaught.isEmpty())
    }

    /** RA-29 round 2: a Next held for the hand-over does not move a start the user asks for after a Stop. */
    @Test
    fun `Next in a chapter hand-over then Stop then read from here starts where asked`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(lastChapter.copy(isLastChapter = false))
        collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        player.finishCurrentItem()
        advanceUntilIdle()

        mediaSession.requestNextSentence()
        advanceUntilIdle()
        engine.stop()
        engine.setSentences(sentences.map { it.copy(elementId = "next-${it.elementId}") })
        userStart(engine, index = 1)
        advanceUntilIdle()

        assertEquals(1, engine.currentSentenceIndex, "read from here started one sentence late")
        assertTrue(uncaught.isEmpty())
    }

    /** RA-7: a seek from the media session after the end forgets it; Previous then stays silent. */
    @Test
    fun `a media session seek after the chapter ended does not read and clears the end`() = runTest {
        val engine = createEngine()
        collectChapterCompletions(engine)
        engine.setSentences(sentences)
        userStart(engine, index = 2)
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()

        mediaSession.requestChapterPosition(0L)
        advanceUntilIdle()
        assertEquals(-1, engine.currentSentenceIndex, "a seek after the end started reading")

        mediaSession.requestPreviousSentence()
        advanceUntilIdle()
        assertEquals(-1, engine.currentSentenceIndex, "the seek did not clear the end")
        assertFalse(engine.isSessionRunning.value)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `closing the engine tells the media session reading stopped`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 1)
        startedPlaying()
        advanceUntilIdle()
        assertEquals(true, mediaSession.lastSessionState?.first, "precondition: running sent")

        engine.close()
        advanceUntilIdle()

        assertEquals(Triple(false, false, false), mediaSession.lastSessionState, "close left a running state")
    }

    @Test
    fun `skip to previous plays the previous sentence and does nothing at the start`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 1)
        startedPlaying()

        engine.skipToPreviousSentence()
        advanceUntilIdle()

        assertEquals(0, engine.currentSentenceIndex)
        assertEquals(
            "setItems:tts::0,tts::1,tts::2",
            player.commands.last { it.startsWith("setItems:") },
        )

        val commandsBefore = player.commands.toList()
        engine.skipToPreviousSentence()
        advanceUntilIdle()

        assertEquals(0, engine.currentSentenceIndex)
        assertEquals(commandsBefore, player.commands)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun `a player error emits one player failure and stops`() = runTest {
        val engine = createEngine()
        val failures = collectFailures(engine)
        engine.setPlaybackOperationCorrelationId(CORRELATION_ID)
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()

        val error = IllegalStateException("decoder died")
        player.reportError(error)
        advanceUntilIdle()

        assertEquals(1, failures.size)
        assertEquals(TtsPlaybackFailureReason.PLAYER_ERROR, failures.single().reasonCode)
        assertEquals(CORRELATION_ID, failures.single().correlationId)
        assertEquals(error, failures.single().error)
        assertEquals(-1, engine.currentSentenceIndex)
        assertEquals(false, engine.isPlaying.value)
        assertEquals(false, engine.isLoading.value)
    }

    // ---- fixture ----

    // Round 7: Home's Listen knows its voice by its owner, which the engine keeps across the restarts of one session.
    @Test
    fun `the owner of a voice stays across the next sentence and a restart of the session`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        engine.skipToNextSentence()
        advanceUntilIdle()
        userStart(engine, index = 1) // a restart for a speed change goes through playFrom with no new owner
        assertEquals(7L, engine.playbackOwner)
    }

    @Test
    fun `a fresh start by anybody else takes the owner away`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        assertTrue(engine.takePlayback(null)) // the user's own Play
        assertEquals(null, engine.playbackOwner)
    }

    @Test
    fun `a revoked owner stops its voice and cannot start again but another voice is left alone`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        engine.revokePlayback(8L) // not the owner of this voice
        assertTrue(engine.isSessionRunning.value)
        engine.revokePlayback(7L)
        assertEquals(false, engine.isSessionRunning.value)
        assertEquals(false, engine.takePlayback(7L))
        assertTrue(engine.takePlayback(null))
    }

    // Round 9, item 3: ids grow in one process, so a start is refused when its id is at or below the highest one revoked, however
    // many Listens were cancelled since (round 8 kept the last 16 and accepted an older id again).
    @Test
    fun `the late start of the first of twenty cancelled Listens is refused`() = runTest {
        val engine = createEngine()
        repeat(20) { engine.revokePlayback(it + 1L) }
        assertEquals(false, engine.takePlayback(1L), "the first cancelled Listen's late start was accepted")
        assertEquals(false, engine.takePlayback(20L))
        assertTrue(engine.takePlayback(21L), "a later Listen is not refused")
        assertTrue(engine.takePlayback(null), "the user's own Play is never refused")
    }

    // Round 9, item 4: a chapter hand-over during a Listen goes on with the Listen's owner, and a cancel that comes in the gap stops it.
    @Test
    fun `a chapter hand-over keeps the owner of the Listen and a cancel in the gap stops the next chapter`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        repeat(sentences.size) {
            engine.skipToNextSentence()
            advanceUntilIdle()
        }
        assertTrue(engine.isHandingOver, "the chapter ended and the next one is due")
        assertEquals(7L, engine.playbackOwner, "the owner was lost between two chapters")
        val token = engine.handOverToken
        engine.revokePlayback(7L)
        assertEquals(null, engine.playbackOwner)
        // The controller's start of the next chapter is already on its way: it asks the engine before it starts anything.
        assertEquals(false, engine.takeHandOver(token), "the next chapter of a cancelled Listen was allowed to start")
    }

    @Test
    fun `a chapter hand-over of a voice nobody cancelled may start and a later Play ends the refusal`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        repeat(sentences.size) {
            engine.skipToNextSentence()
            advanceUntilIdle()
        }
        assertTrue(engine.takeHandOver(engine.handOverToken), "an uncancelled hand-over is refused")
        engine.revokePlayback(7L)
        assertTrue(engine.takePlayback(null)) // the user's own Play after the cancel
        engine.reopenHandOver() // a Play that retries the chapter opens a new hand-over
        assertTrue(engine.takeHandOver(engine.handOverToken), "a refusal outlived the Play of the user")
    }

    // Round 10, item 1: a hand-over holds a token taken when the chapter ends; the start checks it, so nothing that came between wins.
    private fun TestScope.endChapterOfListen(engine: TtsReadAloudEngine) {
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        repeat(sentences.size) {
            engine.skipToNextSentence()
            advanceUntilIdle()
        }
        assertTrue(engine.isHandingOver)
    }

    @Test
    fun `a hand-over made before the Play of the user does not start on top of it`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val stale = engine.handOverToken
        assertTrue(engine.takePlayback(null)) // the user's Play, while the next chapter's start is on its way
        assertEquals(false, engine.takeHandOver(stale), "a stale hand-over started on top of the user's Play")
    }

    @Test
    fun `of two hand-overs in a row only the current one starts`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val first = engine.handOverToken
        engine.endChapterGap()
        engine.reopenHandOver()
        val second = engine.handOverToken
        assertEquals(false, engine.takeHandOver(first), "the older hand-over started")
        assertTrue(engine.takeHandOver(second), "the current hand-over was refused")
    }

    // Round 12, hole B: a keeper ends only the gap it still owns.
    @Test
    fun `ending the gap with an outdated token leaves a newer hand-over open`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val old = engine.handOverToken
        engine.reopenHandOver()
        engine.endChapterGap(old)
        assertTrue(engine.isHandingOver, "an outdated token ended a newer hand-over")
        engine.endChapterGap(engine.handOverToken)
        assertFalse(engine.isHandingOver, "the current token did not end its hand-over")
    }

    // Round 12, hole A: the token is the one of the chapter's end, whatever happened before the collector ran.
    @Test
    fun `the chapter end event carries the token of the hand-over it opened`() = runTest {
        val engine = createEngine()
        val ends = mutableListOf<TtsReadAloudEngine.ChapterEnd>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.chapterEnds.collect { ends += it } }
        endChapterOfListen(engine)
        val token = engine.handOverToken
        assertEquals(1, ends.size)
        assertEquals(token, ends.single().token)
        engine.stop()
        assertEquals(false, engine.takeHandOver(ends.single().token), "a Stop did not outdate the token of the chapter end")
    }

    @Test
    fun `a hand-over cancelled after it was authorised and before it starts does not start`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val token = engine.handOverToken
        assertTrue(engine.takeHandOver(token), "the authorisation itself")
        engine.revokePlayback(7L)
        assertEquals(false, engine.takeHandOver(token), "the cancel between authorisation and start was lost")
    }

    // Round 10, H1 on the Samsung: the mini-player's X pressed 150 ms after a chapter ended did not stop the next chapter, which started
    // anyway and opened the reader (r10/h1-run1-logcat.txt). A stop in the hand-over is a real stop (see stop()).
    @Test
    fun `a stop in the gap between two chapters refuses the hand-over on its way`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val token = engine.handOverToken
        engine.stop()
        assertEquals(false, engine.takeHandOver(token), "the next chapter started after the user stopped in the gap")
    }

    // Round 11, item 3: every path that ends or cancels a hand-over bumps the number, so a start holding the token of the one it ended is refused.
    @Test
    fun `a hand-over that ended without a start refuses the token it held`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val token = engine.handOverToken
        engine.endChapterGap() // End of ch., a chapter that could not be loaded
        assertEquals(false, engine.takeHandOver(token), "a start went ahead on the token of a hand-over that had ended")
    }

    @Test
    fun `the book's end found in the gap refuses the token of the hand-over`() = runTest {
        val engine = createEngine()
        endChapterOfListen(engine)
        val token = engine.handOverToken
        engine.markBookEnded()
        assertEquals(false, engine.takeHandOver(token), "a start went ahead on the token of a hand-over the book's end closed")
    }

    @Test
    fun `switching away from the book in the gap refuses the token of the hand-over`() = runTest {
        val engine = createEngine()
        engine.setPlaybackInfo(TtsPlaybackInfo("local", "book-1", BookType.EBOOK, "Book", "Chapter", null, "c.xhtml"))
        endChapterOfListen(engine)
        assertTrue(engine.isBetweenChapters, "precondition: between two chapters of book-1")
        val token = engine.handOverToken
        engine.stopIfPlayingAnotherBook("book-2")
        assertFalse(engine.isHandingOver, "precondition: the switch ended the session")
        assertEquals(false, engine.takeHandOver(token), "book-1's next chapter started after book-2 took the engine")
    }

    @Test
    fun `a stop while a chapter plays refuses a token taken before it`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        userStart(engine, index = 0)
        startedPlaying()
        val token = engine.handOverToken
        engine.stop()
        assertEquals(false, engine.takeHandOver(token), "a token from before the stop was accepted")
    }

    // Round 8, item 2: a stop ends the voice's owner too.
    @Test
    fun `a stop of a voice that plays clears its owner`() = runTest {
        val engine = createEngine()
        engine.setSentences(sentences)
        assertTrue(engine.takePlayback(7L))
        userStart(engine, index = 0)
        startedPlaying()
        engine.stop()
        assertEquals(null, engine.playbackOwner, "a later playback that bypasses takePlayback still matches the old request")
    }

    @Test
    fun `a stop with nothing loaded keeps the owner for the chapter hand-over that follows`() = runTest {
        val engine = createEngine()
        assertTrue(engine.takePlayback(7L))
        engine.stop() // the locator move a completed chapter causes, before the next chapter starts
        assertEquals(7L, engine.playbackOwner)
    }

    /** A chapter whose pieces are about 2.5, 3.3, 2.2, 18.9 and 8.9 s long (the Safari wasm walk), like the real voice: 556 ms to start and 78 ms a character. */
    private fun TestScope.slowChapter(workPerSpeech: Double): List<Long> {
        val seconds = listOf(2_500L, 3_300L, 2_200L, 18_900L, 8_900L).map { 556L + 78L * ((it - 556L) / 78L) }
        val chapter = seconds.mapIndexed { i, ms -> TtsSentence(index = i, elementId = "p$i", text = "x".repeat(((ms - 556L) / 78L).toInt())) }
        chapter.zip(seconds).forEach { (sentence, ms) -> audioSource.durationsByText[sentence.text] = ms }
        audioSource.workPerSpeech = workPerSpeech
        audioSource.firstPieceWorkFactor = 1.2
        val engine = createEngine()
        engine.clockMs = { testScheduler.currentTime }
        engine.setPlaybackInfo(lastChapter)
        engine.setSentences(chapter)
        userStartInSteps(engine)
        return seconds
    }

    /** Runs the start in 50 ms steps of virtual time and notes when each player command first appeared. */
    private val commandSeenAtMs = mutableMapOf<String, Long>()

    private fun TestScope.userStartInSteps(engine: TtsReadAloudEngine) {
        launch { play(engine, 0) }
        repeat(600) {
            runCurrent()
            player.commands.forEach { commandSeenAtMs.getOrPut(it) { testScheduler.currentTime } }
            testScheduler.advanceTimeBy(50)
        }
        runCurrent()
        player.commands.forEach { commandSeenAtMs.getOrPut(it) { testScheduler.currentTime } }
    }

    /** The longest silence a listener would hear after the first sound: when a piece reaches the player against when it is needed. */
    private fun longestSilenceMs(speechMs: List<Long>): Long {
        val firstSound = commandSeenAtMs.getValue("play")
        var needed = firstSound
        var worst = 0L
        for ((index, ms) in speechMs.withIndex()) {
            val piece = Regex("tts:book-1:$index(,|$)")
            val queued = commandSeenAtMs.entries.first { (command, _) -> piece.containsMatchIn(command) }.value
            worst = maxOf(worst, queued - needed)
            needed = maxOf(needed, queued) + ms
        }
        return worst
    }

    @Test
    fun `a slow voice holds the first sound so the long fourth sentence leaves no silence`() = runTest {
        val speech = slowChapter(workPerSpeech = 0.55)
        assertTrue(longestSilenceMs(speech) <= 100L, "silence ${longestSilenceMs(speech)} ms, play at ${commandSeenAtMs["play"]} ms")
        assertTrue(commandSeenAtMs.getValue("play") in 5_000L..9_000L, "play at ${commandSeenAtMs["play"]} ms")
    }

    @Test
    fun `a fast voice starts at the first piece as before`() = runTest {
        slowChapter(workPerSpeech = 0.1)
        val firstReadyAt = (2_506L * 0.1 * 1.2).toLong() + 115L // the first piece is made 20 percent slower, plus the 115 ms a piece
        assertTrue(commandSeenAtMs.getValue("play") <= firstReadyAt + 100L, "play at ${commandSeenAtMs["play"]} ms")
    }

    private fun TestScope.createEngine(
        history: TtsDeviceVoiceChapterHistoryDatabase? = null,
        synthesizer: TtsSynthesizer = FakeTtsSynthesizer(),
    ): TtsReadAloudEngine =
        TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = audioSource,
            mediaSession = mediaSession,
            playerProvider = playerProvider,
            mainContext = engineContext(),
            deviceVoiceHistory = history,
        ).also { created -> engine = created }

    private class RecordingHistory : TtsDeviceVoiceChapterHistoryDatabase {
        val rows = mutableListOf<TtsDeviceVoiceSentenceCompletion>()
        override fun observeAll(): Flow<List<TtsDeviceVoiceChapterHistoryEntity>> = emptyFlow()
        override suspend fun recordFinishedSentence(completion: TtsDeviceVoiceSentenceCompletion) {
            rows += completion
        }
    }

    private fun TestScope.engineContext(): CoroutineContext =
        StandardTestDispatcher(testScheduler) +
                CoroutineExceptionHandler { _, error -> uncaught += error }

    /** A user playback request, the way `AndroidTtsController.requestPlayback` makes it. */
    private suspend fun play(engine: TtsReadAloudEngine, index: Int, pitch: Float = 1f, handOver: Boolean = false) {
        engine.playFrom(
            index = index,
            voiceId = VOICE_ID,
            rate = 1f,
            pitch = pitch,
            completeChapterOnEnd = true,
            showPlaybackNotification = false,
            handOver = handOver,
        )
    }

    /** The chapter hand-over's start of the next chapter, the way the controller makes it. */
    private fun TestScope.handOverStart(engine: TtsReadAloudEngine, index: Int) {
        launch { play(engine, index, handOver = true) }
        advanceUntilIdle()
    }

    /** Runs a user start to completion; returns what it threw, as the controller sees it. */
    private fun TestScope.userStart(engine: TtsReadAloudEngine, index: Int, pitch: Float = 1f): Throwable? {
        var failure: Throwable? = null
        launch {
            try {
                play(engine, index, pitch)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                failure = error
            }
        }
        advanceUntilIdle()
        return failure
    }

    /** What the player reports once a playlist has been handed to it. */
    private fun startedPlaying() {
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

    private fun TestScope.collectChapterCompletions(engine: TtsReadAloudEngine): List<Unit> {
        val collected = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.chapterCompleted.collect { collected += Unit }
        }
        return collected
    }

    private fun TestScope.collectFinished(engine: TtsReadAloudEngine): List<TtsSentence> {
        val collected = mutableListOf<TtsSentence>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.finishedSentences.collect { sentence -> collected += sentence }
        }
        return collected
    }

    private fun collectLiveAudio(engine: TtsReadAloudEngine): List<TtsPreparedLiveAudioSave> {
        val collected = mutableListOf<TtsPreparedLiveAudioSave>()
        engine.onLiveAudioFinished = { item -> collected += item }
        return collected
    }

    private companion object {
        const val VOICE_ID = "en-us"
        const val CORRELATION_ID = "correlation-1"
    }
}

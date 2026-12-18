package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** A pronunciation fix reaches the voice and the prepared-audio lookup through the engine, and never the page text. */
@OptIn(ExperimentalCoroutinesApi::class)
class PronunciationEngineTest {

    private val directory = createTestDirectory("tts-pronunciation")
    private val player = FakeTtsEnginePlayer()
    private val source = PreparedSentenceAudioSource(directory)
    private val lexicon = PronunciationLexicon(InMemoryPreferences())
    private var engine: TtsReadAloudEngine? = null

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        SpokenTexts.testing = lexicon
    }

    @AfterTest
    fun tearDown() {
        SpokenTexts.testing = null
        engine?.close()
        Dispatchers.resetMain()
        directory.deleteTestTree()
    }

    @Test
    fun `the voice is given the respelling and the lookup of prepared audio is asked with it`() = runTest {
        lexicon.save("book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        val page = listOf(TtsSentence(0, "p0", "Hermione's wand was here."), TtsSentence(1, "p1", "Nothing to fix."))
        engine.setSentences(page)

        engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = false)
        advanceUntilIdle()

        // The engine reads one sentence ahead, so both are made: the fixed one first, the other as written.
        assertEquals(listOf("her-MY-oh-nee's wand was here.", "Nothing to fix."), source.synthesizedTexts)
        assertEquals(listOf("her-MY-oh-nee's wand was here.", "Nothing to fix."), source.lookedUpTexts)
        assertEquals("Hermione's wand was here.", page[0].text, "the page text is never changed")
    }

    @Test
    fun `a book without the fix is read as written`() = runTest {
        lexicon.save("another-book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        engine.setSentences(listOf(TtsSentence(0, "p0", "Hermione ran.")))

        engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = false)
        advanceUntilIdle()

        assertEquals(listOf("Hermione ran."), source.synthesizedTexts)
    }

    private fun TestScope.createEngine() = TtsReadAloudEngine(
        underruns = TtsSynthesisUnderrunRecord(),
        synthesizer = FakeTtsSynthesizer(),
        audioGenerator = source,
        mediaSession = FakeReadAloudMediaSession(),
        playerProvider = FakeTtsEnginePlayerProvider(player),
        mainContext = StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, error -> throw error },
    ).also { engine = it }

    private fun playbackInfo() = TtsPlaybackInfo(
        serverId = "server",
        bookUuid = "book",
        bookType = BookType.EBOOK,
        bookTitle = "Book",
        chapterTitle = "Chapter",
        coverArtwork = null,
        chapterHref = "chapter.xhtml",
    )

    @Test
    fun `a respelling of another length leaves the sentence the reader highlights untouched`() = runTest {
        lexicon.save("book", PronunciationRule("Hermione", "her-my-oh-nee-with-a-much-longer-respelling"), PronunciationScope.Book)
        val engine = createEngine()
        engine.setPlaybackInfo(playbackInfo())
        val page = listOf(TtsSentence(0, "p0", "Hermione ran.", startOffset = 10, rawText = "Hermione ran."), TtsSentence(1, "p1", "Then she stopped.", startOffset = 24))
        engine.setSentences(page)

        engine.playFrom(index = 0, voiceId = "en-us", rate = 1f, pitch = 1f, showPlaybackNotification = false)
        advanceUntilIdle()

        assertEquals(0, engine.currentSentenceIndex, "the highlight follows the sentence index and its element, not the spoken length")
        assertEquals(listOf("p0", "p1"), page.map { it.elementId })
        assertEquals(listOf(10, 24), page.map { it.startOffset }, "offsets into the page are those of the written text")
        assertEquals("Hermione ran.", page[0].text)
    }
}

package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.TocPlace
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.tts.FakeReadAloudMediaSession
import com.retro99.reader.ui.tts.FakeSentenceAudioSource
import com.retro99.reader.ui.tts.FakeTtsEnginePlayer
import com.retro99.reader.ui.tts.FakeTtsEnginePlayerProvider
import com.retro99.reader.ui.tts.FakeTtsSynthesizer
import com.retro99.reader.ui.tts.PreparationPauseState
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparationQueueAdmission
import com.retro99.reader.ui.tts.TtsPreparationRequest
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesisUnderrunRecord
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.preparationWorkOrder
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PreparingPausedChapterTest {
    @Test
    fun `Prepare starts at the held sentence after Pause`() = runTest {
        withReader { reader, engine, player, _, requests ->
            startLaterSentence(reader, player)
            assertTrue(engine.isSessionRunning.value)
            assertEquals(4, engine.currentSentenceIndex)

            reader.pause()
            player.reportPlaying(false)
            runCurrent()
            assertFalse(engine.isSessionRunning.value)
            assertTrue(engine.isHeldPaused)
            assertEquals(4, engine.currentSentenceIndex)

            assertEquals(TtsChapterPreparationRequest.QUEUED, reader.prepareChapter(CHAPTER, null))
            val request = requests.single()
            assertEquals(CHAPTER, request.identity.chapterHref)
            assertEquals(4, request.startSentenceIndex, "the manual preparation request must start at the held sentence")
            assertEquals(listOf(4, 5, 0, 1, 2, 3), preparationWorkOrder(6, request.startSentenceIndex))
        }
    }

    @Test
    fun `Prepare uses the active sentence and ignores a pause in another chapter`() = runTest {
        withReader { reader, engine, player, book, requests ->
            startLaterSentence(reader, player)
            assertTrue(engine.isSessionRunning.value)
            reader.prepareChapter(CHAPTER, null)

            reader.pause()
            player.reportPlaying(false)
            book.goToChapter(PREVIOUS_CHAPTER)
            runCurrent()
            assertTrue(engine.isHeldPaused)
            assertEquals(CHAPTER, engine.chapterHref)
            assertEquals(4, engine.currentSentenceIndex)
            reader.prepareChapter(PREVIOUS_CHAPTER, null)

            assertEquals(listOf(CHAPTER to 4, PREVIOUS_CHAPTER to 0), requests.map {
                it.identity.chapterHref to it.startSentenceIndex
            })
        }
    }

    @Test
    fun `Prepare uses the visible fallback before Play and after Stop`() = runTest {
        withReader { reader, engine, player, _, requests ->
            reader.prepareChapter(CHAPTER, null)
            startLaterSentence(reader, player)
            reader.stop()
            runCurrent()
            assertEquals(-1, engine.currentSentenceIndex)
            assertFalse(engine.isHeldPaused)
            reader.prepareChapter(CHAPTER, null)

            assertEquals(listOf(0, 0), requests.map { it.startSentenceIndex })
        }
    }

    /** QA-BUG-2664: read-aloud reaching a found chapter goes to its title words, not the file top. */
    @Test
    fun `read aloud goes to a found chapter by its title words`() = runTest {
        val found = "c1.xhtml#parrot-toc-p-3"
        val toc = listOf(TocItemUiModel(found, "Part One", place = TocPlace(0.4, "b ", "PART ONE", " a")))
        withReader(toc) { reader, _, _, book, _ ->
            reader.playFromSentence("c1-0", found) {}
            runCurrent()
            assertEquals(listOf("c1.xhtml"), searches.map { it.href })
            assertEquals("PART ONE", searches.single().match)
            assertFalse(found in book.turns, "the id is not in the file: going to it lands at the file top")
        }
    }

    private val searches = mutableListOf<ReaderSearchResult>()

    private fun TestScope.startLaterSentence(reader: PreparingReadAloudController, player: FakeTtsEnginePlayer) {
        reader.playFromSentence("c2-4", CHAPTER) {}
        runCurrent()
        player.reportPlaylistItem()
        player.reportReady()
        player.reportPlaying(true)
        runCurrent()
    }

    private suspend fun TestScope.withReader(
        toc: List<TocItemUiModel> = emptyList(),
        test: suspend (
            PreparingReadAloudController,
            TtsReadAloudEngine,
            FakeTtsEnginePlayer,
            TwoChapterBook,
            List<TtsPreparationRequest>,
        ) -> Unit,
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val synthesizer = FakeTtsSynthesizer()
        val engine = TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = FakeSentenceAudioSource(createTestDirectory("preparing-paused-chapter")),
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = dispatcher,
        )
        val book = TwoChapterBook(mapOf(PREVIOUS_CHAPTER to 6, CHAPTER to 6)).apply { goToChapter(CHAPTER) }
        val bookController = object : BookController by book {
            override suspend fun getVisibleSentenceId(): String = "${book.currentLocator.value.href.substringBefore('.')}-0"
            override fun goToSearchResult(result: ReaderSearchResult) {
                searches += result
                book.goToChapter(result.href)
            }
        }
        val requests = mutableListOf<TtsPreparationRequest>()
        val controller = object : PreparingReadAloudController(
            analytics = ControlsNoAnalytics,
            book = ReadAloudBook("book", "server", BookType.EBOOK, title = { "Test Book" }, cover = { null }),
            epubPublication = mockk {
                every { bookUuid } returns "book"
                every { serverId } returns "server"
                every { language } returns "en"
                every { tableOfContents } returns toc
            },
            bookController = bookController,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = mockk(relaxed = true),
            platform = mockk(relaxed = true) {
                coEvery { ensureNotificationPermission() } returns true
            },
            preparationStateHolder = TtsVoicePreparationStateHolder(),
            previewPlayer = ControlsNoPreview,
            wordAudioSource = mockk(relaxed = true),
            wordPlayer = mockk(relaxed = true),
            otherWordInterruptions = emptyList(),
            supertonicTermsStore = mockk { every { hasAcceptedCurrentTerms() } returns true },
            getReaderSettingsUseCase = GetReaderSettingsUseCase(mockk {
                every { getReaderSettings() } returns flowOf(ReaderSettingsDomainModel())
            }),
            synthesisUnderruns = TtsSynthesisUnderrunRecord(),
            chapterPreparationJob = mockk {
                every { state } returns MutableStateFlow(TtsChapterPreparationState.Idle)
            },
            audioQueue = mockk(relaxed = true) {
                coEvery { request(capture(requests)) } returns TtsPreparationQueueAdmission.QUEUED
            },
            preparedStore = { error("preparation requests do not read stored audio") },
            preparedChapterBackup = mockk(relaxed = true),
            chapterText = book.text,
            chapterRange = { first, last -> "$first – $last" },
            chapterRangeMore = { first, count -> "$first and $count more" },
            pauseState = PreparationPauseState(),
            ensurePreparationAllowed = { true },
        ) {
            override val voiceId get() = synthesizer.defaultVoice().id
        }
        try {
            runCurrent()
            controller.enableSentencePlayback()
            runCurrent()
            test(controller, engine, player, book, requests)
        } finally {
            controller.stop()
            controller.close()
            engine.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private companion object {
        const val CHAPTER = "c2.xhtml"
        const val PREVIOUS_CHAPTER = "c1.xhtml"
    }
}

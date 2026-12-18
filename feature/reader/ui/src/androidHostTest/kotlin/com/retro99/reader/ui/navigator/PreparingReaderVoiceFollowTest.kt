package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.publication.EpubPublication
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
import kotlinx.coroutines.test.advanceTimeBy
import com.retro99.reader.ui.tts.TtsPreparationJob
import com.retro99.reader.ui.tts.TtsPreparationJobIdentity
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationJobStatus
import com.retro99.reader.ui.tts.TtsPreparationVoiceKind
import com.retro99.reader.ui.tts.TtsChapterAudioQueue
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
class PreparingReaderVoiceFollowTest {
    @Test
    fun `choosing another voice while a hand-asked job runs asks it again in that voice`() = runTest {
        withReader { reader, voice, removed, requests, _ ->
            voice.value = "supertonic:9"
            reader.selectVoice("supertonic:9")
            advanceTimeBy(800)
            runCurrent()

            assertEquals(listOf("job-1"), removed)
            assertEquals(listOf("supertonic:9"), requests.map { it.identity.voiceId })
            assertEquals(listOf(CHAPTER to 7), requests.map { it.identity.chapterHref to it.startSentenceIndex })
        }
    }

    @Test
    fun `choosing the voice already preparing moves nothing`() = runTest {
        withReader { reader, _, removed, requests, _ ->
            reader.selectVoice("en-us")
            advanceTimeBy(800)
            runCurrent()

            assertEquals(emptyList(), removed)
            assertEquals(emptyList(), requests)
        }
    }

    @Test
    fun `following a voice change never asks for the notification permission`() = runTest {
        withReader { reader, voice, _, requests, permissionAsks ->
            voice.value = "supertonic:9"
            reader.selectVoice("supertonic:9")
            advanceTimeBy(800)
            runCurrent()

            assertEquals(1, requests.size)
            assertEquals(0, permissionAsks.value, "no prompt from the background")
        }
    }

    private suspend fun TestScope.withReader(
        test: suspend (
            PreparingReadAloudController,
            kotlinx.coroutines.flow.MutableStateFlow<String>,
            List<String>,
            List<TtsPreparationRequest>,
            kotlinx.coroutines.flow.MutableStateFlow<Int>,
        ) -> Unit,
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakeTtsEnginePlayer()
        val synthesizer = FakeTtsSynthesizer()
        val engine = TtsReadAloudEngine(
            synthesizer = synthesizer,
            audioGenerator = FakeSentenceAudioSource(createTestDirectory("preparing-voice-follow")),
            mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(player),
            mainContext = dispatcher,
        )
        val book = TwoChapterBook(mapOf(PREVIOUS_CHAPTER to 6, CHAPTER to 6)).apply { goToChapter(CHAPTER) }
        val voice = MutableStateFlow("en-us")
        val removed = mutableListOf<String>()
        val requests = mutableListOf<TtsPreparationRequest>()
        val permissionAsks = MutableStateFlow(0)
        val running = TtsPreparationJob(
            jobId = "job-1",
            identity = TtsPreparationJobIdentity("book", "server", CHAPTER, "en-us", null, 100, 100),
            chapterTitle = "Chapter",
            voiceKind = TtsPreparationVoiceKind.SYSTEM,
            startSentenceIndex = 7,
            origin = TtsPreparationJobOrigin.MANUAL,
            sequence = 1,
            status = TtsPreparationJobStatus.RUNNING,
            attemptCount = 0,
            extractionVersion = 1,
        )
        val queue = mockk<TtsChapterAudioQueue>(relaxed = true) {
            every { jobsFlow } returns flowOf(listOf(running))
            coEvery { remove(any()) } answers { removed += firstArg<String>(); true }
            coEvery { request(capture(requests)) } returns TtsPreparationQueueAdmission.QUEUED
        }
        val controller = object : PreparingReadAloudController(
            analytics = ControlsNoAnalytics,
            book = ReadAloudBook("book", "server", BookType.EBOOK, title = { "Test Book" }, cover = { null }),
            epubPublication = mockk {
                every { bookUuid } returns "book"
                every { serverId } returns "server"
                every { language } returns "en"
                every { tableOfContents } returns emptyList()
            },
            bookController = book,
            engine = engine,
            synthesizer = synthesizer,
            voicePacks = mockk(relaxed = true),
            platform = mockk(relaxed = true),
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
            audioQueue = queue,
            preparedStore = { error("following a voice change does not read stored audio") },
            preparedChapterBackup = mockk(relaxed = true),
            chapterText = book.text,
            chapterRange = { first, last -> "$first - $last" },
            chapterRangeMore = { first, count -> "$first and $count more" },
            pauseState = PreparationPauseState(),
            ensurePreparationAllowed = { permissionAsks.value += 1; true },
        ) {
            override val voiceId get() = voice.value
        }
        try {
            runCurrent()
            test(controller, voice, removed, requests, permissionAsks)
        } finally {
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

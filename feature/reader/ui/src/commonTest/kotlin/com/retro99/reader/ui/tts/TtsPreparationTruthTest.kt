package com.retro99.reader.ui.tts

import com.retro99.reader.ui.reader.PreparedChapterQueue
import com.retro99.reader.ui.reader.PreparedChapterQueuePosition
import com.retro99.reader.ui.reader.PreparedChapterRowState
import com.retro99.reader.ui.reader.PreparedChapterVoice
import com.retro99.reader.ui.reader.derivePreparedChapterRow
import com.retro99.reader.ui.reader.preparedChapterDeleteBytes
import com.retro99.reader.ui.reader.preparedChapterRowUi
import com.retro99.reader.ui.reader.PreparedChapterAction
import com.retro99.translations.StringRes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_plain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Run readaloud-prep-truth: what Parrot shows about preparing is true (RA-35, RA-36, RA-17, RA-24). */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparationTruthTest {

    private val chapter = "c6.xhtml"
    private val kokoro = "kokoro:3"
    private val supertonic = "supertonic:2"

    private fun row(
        preparation: TtsChapterPreparationState,
        audio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
        queue: PreparedChapterQueue = PreparedChapterQueue(),
        selectedVoiceId: String? = kokoro,
    ) = derivePreparedChapterRow(
        isReadAloudAvailable = true,
        isNarrationSelected = false,
        chapterHref = chapter,
        audio = audio,
        preparation = preparation,
        voice = PreparedChapterVoice.USABLE,
        queue = queue,
        selectedVoiceId = selectedVoiceId,
    )

    // --- RA-35: a preparation knows its voice ---------------------------------------------

    @Test fun `a run in another voice is named and not shown as the selected voice's progress`() {
        val running = TtsChapterPreparationState.Running(
            chapterHref = chapter, done = 22, total = 144, startSentenceIndex = 19, voiceId = kokoro,
        )
        assertEquals(
            PreparedChapterRowState.PreparingInAnotherVoice(
                voiceLabel = "Kokoro Heart",
                chosenVoiceLabel = "Supertonic Clara",
                isQueued = false,
            ),
            row(running, selectedVoiceId = supertonic),
        )
    }

    @Test fun `a queued job in another voice is named too with the selected voice's own part shown`() {
        val queue = PreparedChapterQueue(position = PreparedChapterQueuePosition(ahead = 1, voiceId = kokoro))
        assertEquals(
            PreparedChapterRowState.PreparingInAnotherVoice(
                voiceLabel = "Kokoro Heart",
                chosenVoiceLabel = "Supertonic Clara",
                isQueued = true,
                chosenDone = 12,
                chosenTotal = 144,
            ),
            row(
                TtsChapterPreparationState.Idle,
                audio = TtsPreparedChapterAudio.Partial(12, 144),
                queue = queue,
                selectedVoiceId = supertonic,
            ),
        )
    }

    @Test fun `the same voice still shows its progress`() {
        val running = TtsChapterPreparationState.Running(
            chapterHref = chapter, done = 22, total = 144, startSentenceIndex = 19, voiceId = kokoro,
        )
        assertIs<PreparedChapterRowState.PreparingFromHere>(row(running, selectedVoiceId = kokoro))
    }

    @Test fun `the other-voice row offers to prepare in the selected voice`() {
        val ui = preparedChapterRowUi(
            PreparedChapterRowState.PreparingInAnotherVoice("Kokoro Heart", "Supertonic Clara", isQueued = false),
        )
        assertEquals(PreparedChapterAction.PREPARE_IN_CHOSEN_VOICE, ui.buttons.single().action)
        assertEquals(listOf<Any>("Supertonic Clara"), ui.buttons.single().labelArgs)
    }

    @Test fun `the job knows the voice it is made in`() = runTest {
        val source = BlockingSource()
        val core = core(this, source)
        core.start(input(texts = listOf("One.", "Two.")))
        runCurrent()
        assertEquals(kokoro, (core.state.value as TtsChapterPreparationState.Running).voiceId)
        source.gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test fun `moving to the chosen voice takes this book's hand-asked jobs in other voices and its automatic one of this chapter`() {
        val queue = listOf(
            job("a", "c1.xhtml", kokoro, status = TtsPreparationJobStatus.RUNNING),
            job("b", "c2.xhtml", supertonic),
            job("c", "c3.xhtml", kokoro, bookId = "other-book"),
            job("d", "c4.xhtml", kokoro, origin = TtsPreparationJobOrigin.AUTOMATIC),
            job("e", "c5.xhtml", kokoro),
        )
        assertEquals(listOf("a", "e"), preparationJobsInOtherVoice(queue, "book", "c1.xhtml", supertonic).map { it.jobId })
        // An automatic job moves only when it is the chapter the button is on.
        assertEquals(listOf("a", "d", "e"), preparationJobsInOtherVoice(queue, "book", "c4.xhtml", supertonic).map { it.jobId })
    }

    @Test fun `a sentence cut off by Prepare in another voice is never marked ready`() = runTest {
        val source = BlockingSource()
        val core = core(this, source)
        core.start(input(texts = listOf("One.", "Two.")))
        runCurrent()

        core.cancel()
        source.gate.complete(Unit)
        advanceUntilIdle()

        assertIs<TtsChapterPreparationState.Cancelled>(core.state.value)
        assertTrue(source.store.isEmpty(), "the half-made sentence is not in the store")
    }

    // --- RA-36: one measure, one wording -------------------------------------------------

    @Test fun `the notification says the same ready-to sentence as the sheet and names the voice`() {
        val running = TtsChapterPreparationState.Running(
            chapterHref = chapter, done = 30, total = 144, remainingMs = 5 * 60_000L,
            startSentenceIndex = 19, voiceId = kokoro, readyToIndex = 41,
        )
        val notification = chapterPreparationNotificationText(running)
        assertEquals(TtsChapterPreparationNotificationLine.PARTS_READY_LEFT, notification.line)
        assertEquals(listOf<Any>(20, 41, 144, 5), notification.args)
        assertEquals("Kokoro Heart", notification.voiceLabel)
        val sheet = preparedChapterRowUi(row(running)!!)
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_parts_ready, sheet.progressNote)
        assertEquals(notification.args, sheet.progressNoteArgs)
    }

    @Test fun `from the first sentence the sheet says ready-to as well which is the number made`() {
        val running = TtsChapterPreparationState.Running(chapterHref = chapter, done = 17, total = 144, voiceId = kokoro)
        val notification = chapterPreparationNotificationText(running)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO, notification.line)
        assertEquals(listOf<Any>(17, 144), notification.args)
        val sheet = preparedChapterRowUi(row(running)!!)
        assertEquals(StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain, sheet.progressNote)
        assertEquals(listOf<Any>(17, 144), sheet.progressNoteArgs)
    }

    @Test fun `sentences ready before the run count at once before the first sentence is made`() = runTest {
        val source = BlockingSource()
        // Ten sentences from the third; the fifth and sixth were made earlier (by listening).
        val texts = (1..10).map { "S$it." }
        source.store += source.key("S5.", settings)
        source.store += source.key("S6.", settings)
        val core = core(this, source)
        core.start(input(texts = texts, start = 2))
        runCurrent()
        val first = core.state.value as TtsChapterPreparationState.Running
        assertEquals(2, first.done)
        assertEquals(2, first.readyToIndex)
        source.gate.complete(Unit)
        advanceUntilIdle()
    }

    // --- RA-17: the row says preparing at once -------------------------------------------

    @Test fun `a job taken from the queue but not begun yet already shows as preparing`() {
        val queue = listOf(job("a", chapter, kokoro, status = TtsPreparationJobStatus.RUNNING))
        val forRow = preparedChapterQueueFor(queue, TtsChapterPreparationState.Idle, "book", chapter)
        assertTrue(forRow.isStarting)
        assertEquals(
            PreparedChapterRowState.Preparing(done = 17, total = 144, readyToIndex = 17),
            row(TtsChapterPreparationState.Idle, TtsPreparedChapterAudio.Partial(17, 144), forRow),
        )
    }

    // --- RA-24: what Delete frees ---------------------------------------------------------

    @Test fun `a partly prepared chapter says what Delete frees`() {
        val state = row(TtsChapterPreparationState.Idle, TtsPreparedChapterAudio.Partial(88, 120, bytes = 1_200_000))
        assertEquals(PreparedChapterRowState.Partly(88, 120, bytes = 1_200_000), state)
        assertEquals(1_200_000L, preparedChapterDeleteBytes(state))
    }

    @Test fun `audio partly made in another voice says what Delete frees too`() {
        val state = PreparedChapterRowState.PartlyAnotherVoice(10, 120, "Heart", canContinue = true, bytes = 300_000)
        assertEquals(300_000L, preparedChapterDeleteBytes(state))
    }

    // --- helpers ------------------------------------------------------------------------

    private val settings = PreparedVoiceSettings(kokoro, "v1", 1f, 1f)
    private val id = PreparedChapterId("book", "server", chapter)

    private fun input(texts: List<String>, start: Int = 0) =
        TtsChapterPreparationInput(id, settings, TtsPreparationVoiceKind.NEURAL, texts, startSentenceIndex = start)

    private fun core(scope: kotlinx.coroutines.CoroutineScope, source: BlockingSource) = TtsChapterPreparationCore(
        sentences = source,
        chapters = source.chapters,
        scope = scope,
        analytics = {},
        usableBytes = { Long.MAX_VALUE },
        now = { 0L },
    )

    private fun job(
        jobId: String,
        href: String,
        voiceId: String,
        bookId: String = "book",
        origin: TtsPreparationJobOrigin = TtsPreparationJobOrigin.MANUAL,
        status: TtsPreparationJobStatus = TtsPreparationJobStatus.QUEUED,
    ) = TtsPreparationJob(
        jobId = jobId,
        identity = TtsPreparationJobIdentity(bookId, "server", href, voiceId, "v1", 100, 100),
        chapterTitle = null,
        voiceKind = TtsPreparationVoiceKind.NEURAL,
        startSentenceIndex = 0,
        origin = origin,
        sequence = jobId.first().code.toLong(),
        status = status,
        attemptCount = 0,
        extractionVersion = 1,
    )

    /** Holds every sentence until [gate] opens, so the state can be read before the first is made. */
    private class BlockingSource : TtsPreparationSentenceSource {
        val store = mutableSetOf<String>()
        val gate = CompletableDeferred<Unit>()
        val chapters = object : TtsPreparationChapterStore {
            override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) = Unit
            override fun isPrepared(id: PreparedChapterId, key: String) = key in store
            override fun markComplete(id: PreparedChapterId) = Unit
            override fun enforceLimit(active: PreparedChapterId) = Unit
        }

        override fun key(text: String, settings: PreparedVoiceSettings) = "key-$text-${settings.voiceId}"

        override suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding {
            gate.await()
            store += key(text, settings)
            return PreparedAudioEncoding.Success("$text.m4a".toPath(), 1_000)
        }
    }
}

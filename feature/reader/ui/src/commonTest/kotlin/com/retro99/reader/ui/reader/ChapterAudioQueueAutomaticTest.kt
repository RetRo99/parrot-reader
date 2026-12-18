package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparationJob
import com.retro99.reader.ui.tts.TtsPreparationJobIdentity
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationJobStatus
import com.retro99.reader.ui.tts.TtsPreparationVoiceKind
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import resources.translations.reader_tts_queue_now_preparing_while_charging
import resources.translations.reader_tts_queue_row_book
import resources.translations.reader_tts_queue_stopped_automatic
import resources.translations.reader_tts_queue_row_waits_for_charging

/**
 * The chapters prepared while charging, as the "Chapter audio" sheet and the Settings row
 * show them: named, with their book, and shown as being prepared while a slice runs and in
 * the seconds between two slices.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChapterAudioQueueAutomaticTest {

    private fun job(
        id: String,
        origin: TtsPreparationJobOrigin = TtsPreparationJobOrigin.AUTOMATIC,
        status: TtsPreparationJobStatus = TtsPreparationJobStatus.QUEUED,
        title: String? = "Chapter $id",
    ) = TtsPreparationJob(
        jobId = id,
        identity = TtsPreparationJobIdentity("book-1", null, "$id.xhtml", null, null, 100, 100),
        chapterTitle = title,
        voiceKind = TtsPreparationVoiceKind.SYSTEM,
        startSentenceIndex = 0,
        origin = origin,
        sequence = 0,
        status = status,
        attemptCount = 0,
        extractionVersion = 1,
    )

    private suspend fun entries(vararg jobs: TtsPreparationJob) =
        chapterAudioQueueEntries(jobs.toList(), isDownloadingFromCloud = { false }) { "Pride and Prejudice" }

    private val progress = ChapterAudioQueueProgress(done = 120, total = 475, remainingMs = null)

    // --- D1: every row names its chapter and its book ----------------------------------------

    @Test fun `a chapter asked for by hand says its book - as a While charging one does`() = runTest {
        val ui = chapterAudioQueueUi(
            entries(job("manual", origin = TtsPreparationJobOrigin.MANUAL), job("auto")),
            running = null,
        )

        val manual = ui.upNext.single()
        assertEquals("Chapter manual", manual.chapterTitle)
        assertEquals("Pride and Prejudice", manual.bookTitle)
        assertEquals(StringRes.reader_tts_queue_row_book, manual.sub)
        val automatic = ui.whileCharging.single()
        assertEquals("Chapter auto", automatic.chapterTitle)
        assertEquals("Pride and Prejudice", automatic.bookTitle)
        assertEquals(StringRes.reader_tts_queue_row_waits_for_charging, automatic.sub)
    }

    // --- D3: the chapter a slice is working on is Now ----------------------------------------

    @Test fun `the automatic chapter being prepared is Now and not a waiting row`() = runTest {
        val entries = entries(job("a", status = TtsPreparationJobStatus.RUNNING), job("b"), job("c"))

        val ui = chapterAudioQueueUi(entries, running = progress, runningChapterHref = "a.xhtml")

        val now = checkNotNull(ui.now)
        assertEquals("a", now.jobId)
        assertTrue(now.isAutomatic)
        assertEquals(120, now.done)
        assertEquals(listOf("b", "c"), ui.whileCharging.map { row -> row.jobId })
        assertEquals(ChapterAudioQueueSummary(preparing = 1, waiting = 2), chapterAudioQueueSummary(entries, "a.xhtml"))
    }

    // --- Designer's answer 5: an automatic chapter running now has Stop -----------------------

    @Test fun `an automatic chapter under Now says it is preparing while charging and stopping it is confirmed`() = runTest {
        val ui = chapterAudioQueueUi(
            entries(job("a", status = TtsPreparationJobStatus.RUNNING), job("b")),
            running = progress,
            runningChapterHref = "a.xhtml",
        )

        val now = checkNotNull(ui.now)
        assertEquals(StringRes.reader_tts_queue_now_preparing_while_charging, now.sub)
        assertEquals(listOf<Any>("Pride and Prejudice"), now.subArgs)
        assertEquals(StringRes.reader_tts_queue_stopped_automatic, now.stoppedMessage)
    }

    @Test fun `a chapter asked for by hand under Now names its book and stops without a message`() = runTest {
        val ui = chapterAudioQueueUi(
            entries(job("m", origin = TtsPreparationJobOrigin.MANUAL, status = TtsPreparationJobStatus.RUNNING)),
            running = progress,
            runningChapterHref = "m.xhtml",
        )

        val now = checkNotNull(ui.now)
        assertEquals(StringRes.reader_tts_queue_row_book, now.sub)
        assertEquals(listOf<Any>("Pride and Prejudice"), now.subArgs)
        assertNull(now.stoppedMessage)
    }

    @Test fun `between two slices the chapter stays Now with its counts and the Settings row keeps 1 preparing`() = runTest {
        val entries = entries(job("a"), job("b"), job("c"))
            .withAutomaticPause(AutomaticPreparationPause("a.xhtml", progress))

        val ui = chapterAudioQueueUi(entries, running = null, runningChapterHref = null)

        val now = checkNotNull(ui.now)
        assertEquals("a", now.jobId)
        assertEquals(120, now.done)
        assertEquals(475, now.total)
        assertEquals(listOf("b", "c"), ui.whileCharging.map { row -> row.jobId })
        assertEquals(ChapterAudioQueueSummary(preparing = 1, waiting = 2), chapterAudioQueueSummary(entries))
    }

    @Test fun `after a chapter finishes the next automatic one counts as preparing until its slice starts`() = runTest {
        val entries = entries(job("b"), job("c")).withAutomaticPause(AutomaticPreparationPause(null, null))

        assertEquals(ChapterAudioQueueSummary(preparing = 1, waiting = 1), chapterAudioQueueSummary(entries))
        assertEquals("b", chapterAudioQueueUi(entries, running = null).now?.jobId)
    }

    @Test fun `a pause never shows an automatic chapter as preparing while one asked for by hand waits`() = runTest {
        val entries = entries(job("manual", origin = TtsPreparationJobOrigin.MANUAL), job("a"))
            .withAutomaticPause(AutomaticPreparationPause("a.xhtml", progress))

        assertNull(chapterAudioQueueUi(entries, running = null).now)
        assertEquals(ChapterAudioQueueSummary(preparing = 0, waiting = 2), chapterAudioQueueSummary(entries))
    }

    // --- when there is a pause to show -------------------------------------------------------

    private fun running(done: Int, automatic: Boolean = true) = TtsChapterPreparationState.Running(
        chapterHref = "a.xhtml", done = done, total = 475, isAutomatic = automatic,
    )

    @Test fun `a slice that yields is held as a pause for a short while and then let go`() = runTest {
        val state = MutableStateFlow<TtsChapterPreparationState>(running(119))
        val seen = mutableListOf<AutomaticPreparationPause?>()
        val collecting = launch { state.automaticPreparationPauses(holdMs = 20_000L).collect { pause -> seen += pause } }
        runCurrent()

        state.value = running(120)
        runCurrent()
        state.value = TtsChapterPreparationState.Idle
        runCurrent()
        assertEquals(listOf(null, AutomaticPreparationPause("a.xhtml", progress)), seen)

        advanceTimeBy(20_001L)
        assertEquals(listOf(null, AutomaticPreparationPause("a.xhtml", progress), null), seen)
        collecting.cancel()
    }

    @Test fun `the next slice starting ends the pause at once`() = runTest {
        val state = MutableStateFlow<TtsChapterPreparationState>(running(120))
        val seen = mutableListOf<AutomaticPreparationPause?>()
        val collecting = launch { state.automaticPreparationPauses(holdMs = 20_000L).collect { pause -> seen += pause } }
        runCurrent()
        state.value = TtsChapterPreparationState.Idle
        runCurrent()

        state.value = running(0)
        runCurrent()

        assertNull(seen.last())
        collecting.cancel()
    }

    @Test fun `a finished automatic chapter pauses for the next one`() = runTest {
        val state = MutableStateFlow<TtsChapterPreparationState>(running(474))
        val seen = mutableListOf<AutomaticPreparationPause?>()
        val collecting = launch { state.automaticPreparationPauses(holdMs = 20_000L).collect { pause -> seen += pause } }
        runCurrent()

        state.value = TtsChapterPreparationState.Completed("a.xhtml", isAutomatic = true)
        runCurrent()

        assertEquals(AutomaticPreparationPause(null, null), seen.last())
        collecting.cancel()
    }

    @Test fun `unplugging - a chapter asked for by hand and a failure are never held`() = runTest {
        val state = MutableStateFlow<TtsChapterPreparationState>(running(120))
        val seen = mutableListOf<AutomaticPreparationPause?>()
        val collecting = launch { state.automaticPreparationPauses(holdMs = 20_000L).collect { pause -> seen += pause } }
        runCurrent()

        state.value = TtsChapterPreparationState.Cancelled("a.xhtml") // constraints lost
        runCurrent()
        state.value = TtsChapterPreparationState.Idle
        runCurrent()
        state.value = running(5, automatic = false)
        runCurrent()
        state.value = TtsChapterPreparationState.Idle
        runCurrent()
        state.value = TtsChapterPreparationState.Completed("a.xhtml")
        runCurrent()

        assertEquals(listOf<AutomaticPreparationPause?>(null), seen)
        collecting.cancel()
    }
}

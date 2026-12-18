package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.preparationChapterTitle
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.awaitBookRunEnded
import com.retro99.reader.ui.tts.preparationCancelReaches
import com.retro99.reader.ui.tts.preparedChapterQueueFor
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** RA-42 to RA-46: the preparation queue across books, Contents entries and the voice slot. */
class PrepareQueueBookMatchTest {
    private val href = "chapter_005.xhtml"
    private val runOfTwo = TtsChapterPreparationState.Running(chapterHref = href, done = 34, total = 49, bookId = "book-2")

    @Test fun `RA-45 book One card at the same chapter file shows nothing of book Two run`() {
        val row = derivePreparedChapterRow(
            isReadAloudAvailable = true,
            isNarrationSelected = false,
            chapterHref = href,
            audio = TtsPreparedChapterAudio.NotPrepared,
            preparation = runOfTwo,
            voice = PreparedChapterVoice.USABLE,
            queue = preparedChapterQueueFor(emptyList(), runOfTwo, "book-1", href),
            bookId = "book-1",
        )
        assertFalse(row is PreparedChapterRowState.Preparing, "book One's row took book Two's run: $row")
        assertEquals(emptyList(), preparedRanges(href, TtsPreparedChapterAudio.NotPrepared, runOfTwo, bookId = "book-1"))
        assertEquals(0f, preparedRangeFraction(href, TtsPreparedChapterAudio.NotPrepared, runOfTwo, bookId = "book-1"))
    }

    @Test fun `RA-45 book Two own card still shows its run`() {
        val row = derivePreparedChapterRow(
            isReadAloudAvailable = true,
            isNarrationSelected = false,
            chapterHref = href,
            audio = TtsPreparedChapterAudio.NotPrepared,
            preparation = runOfTwo,
            voice = PreparedChapterVoice.USABLE,
            queue = preparedChapterQueueFor(emptyList(), runOfTwo, "book-2", href),
            bookId = "book-2",
        )
        assertTrue(row is PreparedChapterRowState.Preparing, "$row")
    }

    @Test fun `RA-45 book One Contents show nothing of book Two run`() {
        val statuses = contentsChapterStatuses(
            hrefs = listOf("chapter_004.xhtml", href),
            readyHrefs = emptySet(),
            preparation = runOfTwo,
            bookId = "book-1",
        )
        assertEquals(emptyMap(), statuses)
    }

    @Test fun `RA-45 book One Cancel leaves Two run going`() {
        assertFalse(preparationCancelReaches(runOfTwo, "book-1"), "book One's Cancel reached book Two's run")
        assertTrue(preparationCancelReaches(runOfTwo, "book-2"))
        assertTrue(preparationCancelReaches(TtsChapterPreparationState.Idle, "book-1"))
    }

    @Test fun `RA-45 the queue sheet names the running book row and not another book row at the same file`() {
        val entries = listOf(
            entry(jobId = "one", bookId = "book-1"),
            entry(jobId = "two", bookId = "book-2"),
        )
        val ui = chapterAudioQueueUi(
            entries = entries,
            running = ChapterAudioQueueProgress(done = 34, total = 49, remainingMs = null),
            runningChapterHref = href,
            runningBookId = "book-2",
        )
        assertEquals("two", ui.now?.jobId, "the sheet showed another book's row as preparing")
    }

    @Test fun `RA-43 a run of a file with two Contents entries shows under the first entry only`() {
        val statuses = contentsChapterStatuses(
            hrefs = listOf("chapter_002.xhtml", "chapter_003.xhtml", "chapter_003.xhtml#part2"),
            readyHrefs = emptySet(),
            preparation = TtsChapterPreparationState.Running(chapterHref = "chapter_003.xhtml", done = 5, total = 100),
        )
        assertEquals(setOf("chapter_003.xhtml"), statuses.keys, "entries showing the run: ${statuses.keys}")
    }

    @Test fun `RA-43 a run starting in the second part shows under that part entry`() {
        val statuses = contentsChapterStatuses(
            hrefs = listOf("chapter_003.xhtml", "chapter_003.xhtml#part2"),
            readyHrefs = emptySet(),
            preparation = TtsChapterPreparationState.Running(
                chapterHref = "chapter_003.xhtml",
                done = 5,
                total = 100,
                startSentenceIndex = 60,
            ),
        )
        assertEquals(setOf("chapter_003.xhtml#part2"), statuses.keys)
    }

    @Test fun `RA-44 the run title is the Contents entry where it starts`() {
        val toc = listOf(
            TocItemUiModel(href = "chapter_002.xhtml", title = "Chapter II"),
            TocItemUiModel(href = "chapter_003.xhtml", title = "Chapter III"),
            TocItemUiModel(href = "chapter_003.xhtml#part2", title = "Chapter IV"),
        )
        val texts = List(10) { "A sentence of the same length." }
        assertEquals("Chapter III", preparationChapterTitle(toc, emptyList(), "chapter_003.xhtml", texts, 0))
        assertEquals("Chapter IV", preparationChapterTitle(toc, emptyList(), "chapter_003.xhtml", texts, 8))
        assertNull(preparationChapterTitle(emptyList(), emptyList(), "chapter_003.xhtml", texts, 0))
    }

    @Test fun `RA-46 a cancelled voice preparation still runs its end`() {
        val slot = TtsPreparationJobSlot()
        val job = Job()
        slot.job = job
        slot.cancel()
        var ended = false
        slot.endIfCurrent(job) { ended = true }
        assertTrue(job.isCancelled)
        assertTrue(ended, "the cancelled job's end was skipped so the card stays preparing")
    }

    @Test fun `RA-42 forgetting a book waits for its run to stop`() = runTest {
        val state = MutableStateFlow<TtsChapterPreparationState>(runOfTwo)
        assertTrue(awaitBookRunEnded(state, "book-1"), "another book's run does not hold the delete")
        val waiting = async { awaitBookRunEnded(state, "book-2") }
        runCurrent()
        assertFalse(waiting.isCompleted, "the delete went on while the book's run was still going")
        state.value = TtsChapterPreparationState.Cancelled(href)
        assertTrue(waiting.await())
    }

    private fun entry(jobId: String, bookId: String) = ChapterAudioQueueEntry(
        jobId = jobId,
        chapterHref = href,
        chapterTitle = "Chapter VI",
        bookTitle = bookId,
        startSentenceIndex = 0,
        isRunning = false,
        bookId = bookId,
    )
}

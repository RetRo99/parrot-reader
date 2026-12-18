package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import resources.translations.reader_tts_queue_now_progress
import resources.translations.reader_tts_queue_now_progress_hours
import resources.translations.reader_tts_queue_now_progress_plain
import resources.translations.reader_tts_queue_now_progress_short
import resources.translations.reader_tts_queue_row_book
import resources.translations.reader_tts_queue_row_from_sentence
import resources.translations.reader_tts_queue_row_waits_for_charging

/**
 * The "Chapter audio" sheet (`prep-queue`): Now, Up next, and the empty state. Decided
 * outside the composable so every section can be asserted in a test, as the row's own
 * states already are.
 *
 * No "While charging" section: that is phase C.
 */
class ChapterAudioQueueUiTest {

    private fun entry(
        jobId: String,
        chapter: String? = "6. The Long Table",
        book: String? = "The Winter Kitchen",
        startSentenceIndex: Int = 0,
        isRunning: Boolean = false,
        isAutomatic: Boolean = false,
        isDownloadingFromCloud: Boolean = false,
        href: String = "c$jobId.xhtml",
    ) = ChapterAudioQueueEntry(
        jobId = jobId,
        chapterHref = href,
        chapterTitle = chapter,
        bookTitle = book,
        startSentenceIndex = startSentenceIndex,
        isRunning = isRunning,
        isAutomatic = isAutomatic,
        isDownloadingFromCloud = isDownloadingFromCloud,
    )

    @Test fun `the chapter the preparation says is running is Now - whatever the row says`() {
        // Found on the Samsung: the sheet listed the chapter being prepared under "Up next"
        // with no "Now" section at all, because the row's own status column had not been
        // observed yet. The app already knows which chapter is preparing — the preparation
        // state is in the same view state — so that is the one truth the sheet uses.
        val ui = chapterAudioQueueUi(
            entries = listOf(
                entry("j1", chapter = "4. Stocks and Sauces", href = "c4.xhtml", isRunning = false),
                entry("j2", chapter = "7. The Long Table", href = "c7.xhtml", isRunning = false),
            ),
            running = ChapterAudioQueueProgress(done = 126, total = 300, remainingMs = 4 * 60_000L),
            runningChapterHref = "c4.xhtml",
        )
        assertEquals("j1", checkNotNull(ui.now).jobId)
        assertEquals(listOf("j2"), ui.upNext.map { row -> row.jobId })
    }

    @Test fun `automatic chapters appear under While charging after the manual queue`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(
                entry("manual", chapter = "Manual chapter"),
                entry("auto", chapter = "Next chapter", isAutomatic = true),
            ),
            running = null,
        )

        assertEquals(listOf("manual"), ui.upNext.map { row -> row.jobId })
        assertEquals(listOf("auto"), ui.whileCharging.map { row -> row.jobId })
        assertEquals(StringRes.reader_tts_queue_row_waits_for_charging, ui.whileCharging.single().sub)
    }

    @Test fun `a running href that is not in the queue leaves Now empty`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j2", href = "c7.xhtml", isRunning = false)),
            running = null,
            runningChapterHref = "somewhere-else.xhtml",
        )
        assertNull(ui.now)
        assertEquals(listOf("j2"), ui.upNext.map { row -> row.jobId })
    }

    @Test fun `an empty queue is the empty state and nothing else`() {
        val ui = chapterAudioQueueUi(entries = emptyList(), running = null)
        assertTrue(ui.isEmpty)
        assertNull(ui.now)
        assertEquals(emptyList(), ui.upNext)
    }

    @Test fun `the running chapter is Now - with its counts and the time left`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j1", chapter = "4. Stocks and Sauces", isRunning = true)),
            running = ChapterAudioQueueProgress(done = 126, total = 300, remainingMs = 4 * 60_000L),
        )
        val now = checkNotNull(ui.now)
        assertEquals("j1", now.jobId)
        assertEquals("4. Stocks and Sauces", now.chapterTitle)
        assertEquals("The Winter Kitchen", now.bookTitle)
        assertEquals(126, now.done)
        assertEquals(300, now.total)
        assertEquals(126f / 300f, now.progress)
        assertEquals(StringRes.reader_tts_queue_now_progress, now.note)
        assertEquals(listOf<Any>(126, 300, 4), now.noteArgs)
    }

    @Test fun `a cloud download is marked on Now so its book can say from Parrot Cloud`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j1", isRunning = true, isDownloadingFromCloud = true)),
            running = null,
        )

        val now = checkNotNull(ui.now)
        assertTrue(now.isDownloadingFromCloud)
        assertEquals("The Winter Kitchen", now.bookTitle)
    }

    @Test fun `before a time left is known Now shows only the count`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j1", isRunning = true)),
            running = ChapterAudioQueueProgress(done = 2, total = 300, remainingMs = null),
        )
        val now = checkNotNull(ui.now)
        assertEquals(StringRes.reader_tts_queue_now_progress_plain, now.note)
        assertEquals(listOf<Any>(2, 300), now.noteArgs)
    }

    @Test fun `under a minute and over an hour have their own Now lines`() {
        val short = chapterAudioQueueUi(
            listOf(entry("j1", isRunning = true)),
            ChapterAudioQueueProgress(done = 299, total = 300, remainingMs = 20_000L),
        )
        assertEquals(StringRes.reader_tts_queue_now_progress_short, checkNotNull(short.now).note)
        val hours = chapterAudioQueueUi(
            listOf(entry("j1", isRunning = true)),
            ChapterAudioQueueProgress(done = 10, total = 3_000, remainingMs = 95 * 60_000L),
        )
        val note = checkNotNull(hours.now)
        assertEquals(StringRes.reader_tts_queue_now_progress_hours, note.note)
        // The shared estimate rounds to five-minute steps, so 95 minutes reads as 1 h 40.
        assertEquals(listOf<Any>(10, 3_000, 1, 40), note.noteArgs)
    }

    @Test fun `a running job with no progress yet is still Now`() {
        // The row exists the moment the job is claimed, before the first sentence is done.
        val ui = chapterAudioQueueUi(listOf(entry("j1", isRunning = true)), running = null)
        val now = checkNotNull(ui.now)
        assertEquals(0, now.done)
        assertEquals(0f, now.progress)
    }

    @Test fun `the waiting chapters are Up next - in the order they were given`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(
                entry("j1", chapter = "4. Stocks and Sauces", isRunning = true),
                entry("j2", chapter = "6. Grass hen with Wilted Greens and Chestnuts"),
                entry("j3", chapter = "7. The Long Table"),
                entry("j4", chapter = "12. The Return", book = "The Lantern Ferry"),
            ),
            running = ChapterAudioQueueProgress(126, 300, 4 * 60_000L),
        )
        assertEquals(listOf("j2", "j3", "j4"), ui.upNext.map { row -> row.jobId })
        assertEquals("12. The Return", ui.upNext.last().chapterTitle)
        assertEquals("The Lantern Ferry", ui.upNext.last().bookTitle)
        assertTrue(!ui.isEmpty)
    }

    @Test fun `a waiting chapter shows its starting part when the book title is unknown`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j1", book = null, startSentenceIndex = 135)),
            running = null,
        )
        assertEquals(listOf(136), ui.upNext.single().subArgs)
    }

    @Test fun `a waiting chapter says its book - and the sentence it starts from`() {
        val ui = chapterAudioQueueUi(
            entries = listOf(entry("j2", startSentenceIndex = 135), entry("j3")),
            running = null,
        )
        val fromSentence = ui.upNext.first()
        // The board: "The Winter Kitchen · from sentence 136" — a sentence *number*, so the
        // zero-based index the job carries is shown as the human one.
        assertEquals(StringRes.reader_tts_queue_row_from_sentence, fromSentence.sub)
        assertEquals(listOf<Any>("The Winter Kitchen", 136), fromSentence.subArgs)

        val wholeChapter = ui.upNext.last()
        assertEquals(StringRes.reader_tts_queue_row_book, wholeChapter.sub)
        assertEquals(listOf<Any>("The Winter Kitchen"), wholeChapter.subArgs)
    }

    @Test fun `a chapter the queue cannot name falls back to a plain one - never a blank row`() {
        val ui = chapterAudioQueueUi(listOf(entry("j2", chapter = null, book = null)), running = null)
        val row = ui.upNext.single()
        assertNull(row.chapterTitle)
        // Nothing to say about the book, so nothing is said: no "null", no empty bullet.
        assertNull(row.sub)
        assertEquals(emptyList(), row.subArgs)
    }

    @Test fun `a queue with no running job has no Now section`() {
        val ui = chapterAudioQueueUi(listOf(entry("j2"), entry("j3")), running = null)
        assertNull(ui.now)
        assertEquals(listOf("j2", "j3"), ui.upNext.map { row -> row.jobId })
    }

    // --- the Settings row -------------------------------------------------------------------

    @Test fun `the Settings row counts what is preparing and what is waiting`() {
        assertEquals(
            ChapterAudioQueueSummary(preparing = 1, waiting = 3),
            chapterAudioQueueSummary(
                listOf(
                    entry("j1", isRunning = true),
                    entry("j2"),
                    entry("j3"),
                    entry("j4"),
                ),
            ),
        )
    }

    @Test fun `the Settings row uses live preparation state before the queue row catches up`() {
        assertEquals(
            ChapterAudioQueueSummary(preparing = 1, waiting = 2),
            chapterAudioQueueSummary(
                entries = listOf(
                    entry("j1", href = "c2.xhtml"),
                    entry("j2"),
                    entry("j3"),
                ),
                runningChapterHref = "c2.xhtml",
            ),
        )
    }

    @Test fun `an empty queue counts nothing`() {
        assertEquals(ChapterAudioQueueSummary(0, 0), chapterAudioQueueSummary(emptyList()))
    }

    @Test fun `a queue with nothing running counts them all as waiting`() {
        assertEquals(
            ChapterAudioQueueSummary(preparing = 0, waiting = 2),
            chapterAudioQueueSummary(listOf(entry("j2"), entry("j3"))),
        )
    }
}

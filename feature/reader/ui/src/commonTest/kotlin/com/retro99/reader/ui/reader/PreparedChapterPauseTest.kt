package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.translations.StringRes
import resources.translations.reader_tts_prepared_chapter_paused_sub_ios
import resources.translations.reader_tts_prepared_chapter_paused_title
import resources.translations.reader_tts_prepared_chapter_preparing_sub
import resources.translations.reader_tts_prepared_chapter_preparing_sub_ios
import resources.translations.reader_tts_prepared_chapter_progress
import resources.translations.reader_tts_prepared_chapter_resuming_title
import resources.translations.reader_tts_queue_intro
import resources.translations.reader_tts_queue_intro_ios
import resources.translations.reader_tts_queue_now_progress_plain
import resources.translations.reader_tts_queue_paused_note_ios
import resources.translations.reader_tts_queue_row_book
import resources.translations.reader_tts_queue_row_paused
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Design D2: the iPhone's paused and picking-up states, its wording, and Android unchanged. */
class PreparedChapterPauseTest {
    private val chapter = "chapter-3.xhtml"
    private val head = PreparedChapterQueue(position = PreparedChapterQueuePosition(ahead = 0))

    private fun row(
        pause: PreparationPause = PreparationPause.NONE,
        deviceName: String? = "iPhone",
        audio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
        queue: PreparedChapterQueue = PreparedChapterQueue(),
        areNotificationsAllowed: Boolean = true,
    ) = derivePreparedChapterRow(
        isReadAloudAvailable = true,
        isNarrationSelected = false,
        chapterHref = chapter,
        audio = audio,
        preparation = preparation,
        voice = PreparedChapterVoice.USABLE,
        areNotificationsAllowed = areNotificationsAllowed,
        queue = queue,
        pause = pause,
        deviceName = deviceName,
    )

    @Test fun `iOS pausing the chapter at the head of the queue shows it paused with its count`() {
        assertEquals(
            PreparedChapterRowState.Paused(126, 300, "iPhone"),
            row(PreparationPause.PAUSED, audio = TtsPreparedChapterAudio.Partial(126, 300), queue = head),
        )
    }

    @Test fun `a paused run still marked running is paused too`() {
        assertEquals(
            PreparedChapterRowState.Paused(126, 300, "iPad"),
            row(
                PreparationPause.PAUSED,
                deviceName = "iPad",
                preparation = TtsChapterPreparationState.Running(chapter, 126, 300),
            ),
        )
    }

    @Test fun `a chapter further down the queue stays queued while paused`() {
        val queued = PreparedChapterQueue(position = PreparedChapterQueuePosition(ahead = 1))
        assertEquals(PreparedChapterRowState.Queued(ahead = 1), row(PreparationPause.PAUSED, queue = queued))
    }

    @Test fun `picking up shows resuming until the first new sentence`() {
        assertEquals(
            PreparedChapterRowState.Resuming(126, 300, "iPhone"),
            row(PreparationPause.RESUMING, preparation = TtsChapterPreparationState.Running(chapter, 126, 300)),
        )
        assertEquals(
            PreparedChapterRowState.Resuming(126, 300, "iPhone"),
            row(PreparationPause.RESUMING, audio = TtsPreparedChapterAudio.Partial(126, 300), queue = head),
        )
    }

    @Test fun `cancelling wins over paused`() {
        assertEquals(
            PreparedChapterRowState.Cancelling(126, 300),
            row(
                PreparationPause.PAUSED,
                preparation = TtsChapterPreparationState.Running(chapter, 126, 300, isCancelling = true),
            ),
        )
    }

    @Test fun `iOS preparing carries the device for its sub`() {
        val state = row(preparation = TtsChapterPreparationState.Running(chapter, 126, 300))
        assertEquals(PreparedChapterRowState.Preparing(126, 300, deviceName = "iPhone"), state)
        val ui = preparedChapterRowUi(state!!)
        assertEquals(StringRes.reader_tts_prepared_chapter_preparing_sub_ios, ui.sub)
        assertEquals(listOf<Any>("iPhone"), ui.subArgs)
    }

    @Test fun `iOS never asks for notifications`() {
        assertEquals(PreparedChapterRowState.NotPrepared(), row(areNotificationsAllowed = false))
    }

    @Test fun `Android is unchanged - no pause and the notification state`() {
        assertEquals(
            PreparedChapterRowState.NotificationsBlocked,
            row(deviceName = null, areNotificationsAllowed = false),
        )
        assertEquals(
            PreparedChapterRowState.Queued(ahead = 0),
            row(PreparationPause.NONE, deviceName = null, queue = head),
        )
        val preparing = row(deviceName = null, preparation = TtsChapterPreparationState.Running(chapter, 1, 2))
        assertEquals(PreparedChapterRowState.Preparing(1, 2), preparing)
        val ui = preparedChapterRowUi(preparing!!)
        assertEquals(StringRes.reader_tts_prepared_chapter_preparing_sub, ui.sub)
        assertTrue(ui.subArgs.isEmpty())
        assertFalse(ui.isProgressMuted)
    }

    @Test fun `the paused row is grey with a pause glyph a plain count and Cancel`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Paused(126, 300, "iPhone"))
        assertEquals(PreparedChapterIcon.PAUSE, ui.icon)
        assertEquals(StringRes.reader_tts_prepared_chapter_paused_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_paused_sub_ios, ui.sub)
        assertEquals(listOf<Any>("iPhone"), ui.subArgs)
        assertTrue(ui.isProgressMuted)
        assertEquals(StringRes.reader_tts_prepared_chapter_progress, ui.progressNote)
        assertEquals(listOf<Any>(126, 300), ui.progressNoteArgs)
        assertEquals(listOf(PreparedChapterAction.CANCEL), ui.buttons.map { button -> button.action })
    }

    @Test fun `the resuming row has the iPhone sub an accent bar and a plain count`() {
        val ui = preparedChapterRowUi(PreparedChapterRowState.Resuming(126, 300, "iPhone"))
        assertEquals(StringRes.reader_tts_prepared_chapter_resuming_title, ui.title)
        assertEquals(StringRes.reader_tts_prepared_chapter_preparing_sub_ios, ui.sub)
        assertFalse(ui.isProgressMuted)
        assertEquals(StringRes.reader_tts_prepared_chapter_progress, ui.progressNote)
        assertEquals(listOf(PreparedChapterAction.CANCEL), ui.buttons.map { button -> button.action })
    }

    private fun entry(jobId: String, isAutomatic: Boolean = false) = ChapterAudioQueueEntry(
        jobId = jobId,
        chapterHref = "c$jobId.xhtml",
        chapterTitle = "6. The Long Table",
        bookTitle = "The Winter Kitchen",
        startSentenceIndex = 0,
        isRunning = false,
        isAutomatic = isAutomatic,
        pausedProgress = ChapterAudioQueueProgress(126, 300, remainingMs = 240_000),
    )

    @Test fun `the queue sheet shows the paused head as Now with the note`() {
        val ui = chapterAudioQueueUi(
            listOf(entry("a"), entry("b")),
            running = null,
            pause = PreparationPause.PAUSED,
            deviceName = "iPhone",
        )
        val now = ui.now!!
        assertEquals("a", now.jobId)
        assertTrue(now.isPaused)
        assertEquals(StringRes.reader_tts_queue_row_paused, now.sub)
        assertEquals(listOf<Any>("The Winter Kitchen"), now.subArgs)
        assertEquals(StringRes.reader_tts_queue_now_progress_plain, now.note)
        assertEquals(listOf<Any>(126, 300), now.noteArgs)
        assertEquals(StringRes.reader_tts_queue_paused_note_ios, now.pausedNote)
        assertEquals(listOf<Any>("iPhone"), now.pausedNoteArgs)
        assertEquals(listOf("b"), ui.upNext.map { row -> row.jobId })
        assertEquals(StringRes.reader_tts_queue_intro_ios, ui.intro)
        assertEquals(listOf<Any>("iPhone"), ui.introArgs)
    }

    @Test fun `an automatic chapter that has not started is not shown paused`() {
        val ui = chapterAudioQueueUi(
            listOf(entry("a", isAutomatic = true)),
            running = null,
            pause = PreparationPause.PAUSED,
            deviceName = "iPhone",
        )
        assertNull(ui.now)
        assertEquals(listOf("a"), ui.whileCharging.map { row -> row.jobId })
    }

    @Test fun `the Android queue sheet is unchanged`() {
        val ui = chapterAudioQueueUi(
            listOf(entry("a").copy(isRunning = true)),
            running = ChapterAudioQueueProgress(1, 2, null),
        )
        assertEquals(StringRes.reader_tts_queue_intro, ui.intro)
        assertTrue(ui.introArgs.isEmpty())
        assertFalse(ui.now!!.isPaused)
        assertEquals(StringRes.reader_tts_queue_row_book, ui.now!!.sub)
        assertNull(ui.now!!.pausedNote)
    }
}

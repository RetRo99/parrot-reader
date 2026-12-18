package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The owner's decision 3, which overrides the design: the notification has a private and a
 * public version, and the public one — the one a locked screen shows — never names a book
 * or a chapter. Someone glancing at a phone on a table learns that audio is being
 * prepared, not what is being read.
 */
class TtsChapterPreparationNotificationPrivacyTest {

    private val chapter = "6. Grass hen with Wilted Greens and Chestnuts"

    private fun running(done: Int = 136, total: Int = 300, remainingMs: Long? = null, cancelling: Boolean = false) =
        TtsChapterPreparationState.Running(
            chapterHref = "c6.xhtml",
            done = done,
            total = total,
            remainingMs = remainingMs,
            isCancelling = cancelling,
        )

    // --- the running notification ----------------------------------------------------

    @Test fun `the public title says only that a chapter is being prepared`() {
        val text = chapterPreparationNotificationText(running(), chapter, isPublic = true)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC, text.title)
        assertEquals(emptyList(), text.titleArgs)
    }

    @Test fun `the private title is the design's and names the chapter`() {
        val text = chapterPreparationNotificationText(running(), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE, text.title)
        assertEquals(listOf(chapter), text.titleArgs)
    }

    @Test fun `both versions carry the same sentence count`() {
        val public = chapterPreparationNotificationText(running(), chapter, isPublic = true)
        val private = chapterPreparationNotificationText(running(), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO, public.line)
        assertEquals(listOf<Any>(136, 300), public.args)
        assertEquals(public.line, private.line)
        assertEquals(public.args, private.args)
    }

    @Test fun `no field of the public version holds the chapter title - whatever happens`() {
        val states = listOf(
            running(),
            running(remainingMs = 360_000),
            running(remainingMs = 20_000),
            running(remainingMs = 5_400_000),
            running(cancelling = true),
            null,
        )
        states.forEach { state ->
            val text = chapterPreparationNotificationText(state, chapter, isPublic = true)
            assertFalse(
                (text.titleArgs + text.args).any { argument -> argument.toString().contains("Grass hen") },
                "the public version leaked the chapter for $state",
            )
        }
    }

    @Test fun `a chapter with no title falls back to the public title rather than an empty one`() {
        val text = chapterPreparationNotificationText(running(), chapterTitle = null, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC, text.title)
        assertEquals(emptyList(), text.titleArgs)
    }

    // --- the time left, which is the same in both ------------------------------------

    @Test fun `the count stands alone until a time left is known`() {
        // The owner removed "working out how long is left…" from the notification too.
        val text = chapterPreparationNotificationText(running(done = 2), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO, text.line)
        assertEquals(listOf<Any>(2, 300), text.args)
    }

    @Test fun `minutes left are added once they are known`() {
        val text = chapterPreparationNotificationText(running(remainingMs = 360_000), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO_LEFT, text.line)
        assertEquals(listOf<Any>(136, 300, 6), text.args)
    }

    @Test fun `under a minute left`() {
        val text = chapterPreparationNotificationText(running(remainingMs = 20_000), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO_LEFT_SHORT, text.line)
        assertEquals(listOf<Any>(136, 300), text.args)
    }

    @Test fun `hours left`() {
        val text = chapterPreparationNotificationText(running(remainingMs = 5_400_000), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO_LEFT_HOURS, text.line)
        assertEquals(listOf<Any>(136, 300, 1, 30), text.args)
    }

    @Test fun `cancelling says so and drops the numbers`() {
        val text = chapterPreparationNotificationText(running(cancelling = true), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.CANCELLING, text.line)
        assertEquals(emptyList(), text.args)
    }

    @Test fun `nothing running still answers - with zeroes`() {
        assertEquals(listOf<Any>(0, 0), chapterPreparationNotificationText(null, chapter).args)
    }

    // --- the finished notification -----------------------------------------------------

    @Test fun `the public finished title says only that audio is ready`() {
        val text = chapterPreparationDoneText(chapter, isPublic = true)
        assertEquals(TtsChapterPreparationNotificationTitle.DONE_PUBLIC, text.title)
        assertEquals(emptyList(), text.titleArgs)
        assertNull(text.line, "the finished notification is one line")
    }

    @Test fun `the private finished title is the design's sentence`() {
        val text = chapterPreparationDoneText(chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.DONE_PRIVATE, text.title)
        assertEquals(listOf(chapter), text.titleArgs)
    }

    @Test fun `a finished chapter with no title keeps the public sentence`() {
        val text = chapterPreparationDoneText(chapterTitle = null, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.DONE_PUBLIC, text.title)
    }

    @Test fun `the public finished version never holds the chapter title`() {
        val text = chapterPreparationDoneText(chapter, isPublic = true)
        assertTrue((text.titleArgs + text.args).isEmpty())
    }
}

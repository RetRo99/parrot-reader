package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The notification once there is a queue behind the chapter being prepared.
 *
 * The owner's decision, kept: two versions, and the public one — the one a locked screen
 * shows — never names a book or a chapter. Private "Preparing <chapter> · <n> more in the
 * queue"; public "Preparing chapter audio · <n> more in the queue". A count names nobody,
 * so it is the same in both.
 */
class TtsChapterPreparationQueueNotificationTest {

    private val chapter = "6. Grass hen with Wilted Greens and Chestnuts"

    private fun running(queuedAhead: Int) = TtsChapterPreparationState.Running(
        chapterHref = "c6.xhtml",
        done = 136,
        total = 300,
        queuedAhead = queuedAhead,
    )

    @Test fun `with a queue behind it the public title adds the count and names nothing`() {
        val text = chapterPreparationNotificationText(running(2), chapter, isPublic = true)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC_QUEUE, text.title)
        assertEquals(listOf<Any>(2), text.titleArgs)
    }

    @Test fun `with a queue behind it the private title names the chapter and the count`() {
        val text = chapterPreparationNotificationText(running(2), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE_QUEUE, text.title)
        assertEquals(listOf(chapter, 2), text.titleArgs)
    }

    @Test fun `with nothing behind it the titles are the ones they already were`() {
        assertEquals(
            TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC,
            chapterPreparationNotificationText(running(0), chapter, isPublic = true).title,
        )
        assertEquals(
            TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE,
            chapterPreparationNotificationText(running(0), chapter, isPublic = false).title,
        )
    }

    @Test fun `a chapter with no title keeps the public sentence - queue and all`() {
        val text = chapterPreparationNotificationText(running(3), chapterTitle = null, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC_QUEUE, text.title)
        assertEquals(listOf<Any>(3), text.titleArgs)
    }

    @Test fun `no field of the public version holds the chapter title - whatever the queue`() {
        for (ahead in 0..3) {
            val text = chapterPreparationNotificationText(running(ahead), chapter, isPublic = true)
            val fields = text.titleArgs + text.args
            assertTrue(
                fields.none { field -> field.toString().contains("Grass hen") },
                "the public version leaked the chapter title with $ahead ahead",
            )
            assertFalse(
                text.title == TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE ||
                    text.title == TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE_QUEUE,
                "the public version used a private title with $ahead ahead",
            )
        }
    }

    @Test fun `both versions still carry the same progress line`() {
        val public = chapterPreparationNotificationText(running(2), chapter, isPublic = true)
        val private = chapterPreparationNotificationText(running(2), chapter, isPublic = false)
        assertEquals(TtsChapterPreparationNotificationLine.READY_TO, public.line)
        assertEquals(listOf<Any>(136, 300), public.args)
        assertEquals(public.line, private.line)
        assertEquals(public.args, private.args)
    }

    @Test fun `the notification offers Stop and Open queue`() {
        assertEquals(
            listOf(
                TtsChapterPreparationNotificationAction.STOP,
                TtsChapterPreparationNotificationAction.OPEN_QUEUE,
            ),
            chapterPreparationNotificationActions(),
        )
    }
}

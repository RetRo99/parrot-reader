package com.retro99.reader.ui.reader

import com.retro99.epub.api.ReadaloudTiming
import com.retro99.epub.api.TimedClip
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ListeningPreviewTest {
    @Test
    fun `a chapter only overlay and ambiguous markers provide no page start`() {
        val timestamp = timing(clip("chapter"), clip("chapter", 500), clip("other", 1_000))
        val chapter = assertNotNull(timestamp.resource("Text/ch.xhtml"))
        assertEquals(3, chapter.clips.size)
        assertTrue(chapter.pageSync.isEmpty())
    }

    @Test
    fun `multiple chapter starts in a shared document still provide chapter only sync`() {
        val first = clip("first")
        val second = clip("second", 1_000)
        val timestamp = ListeningNarrationTiming(
            ReadaloudTiming(listOf(first, second), emptyMap(), 2_000),
            listOf("${first.textHref}#first", "${second.textHref}#second"),
        )
        assertTrue(assertNotNull(timestamp.resource(first.textHref)).pageSync.isEmpty())
    }

    @Test
    fun `a visible fragment can identify an exact chapter offset across audio files`() {
        val chapterStart = clip("one", 2_000)
        val nextFile = clip("line%202", 1_000, "second.mp3")
        val timestamp = timing(chapterStart, nextFile)
        val chapter = assertNotNull(timestamp.resource("/some/reader/OPS/Text/ch.xhtml"))
        val page = assertNotNull(chapter.pageSync["line 2"])
        assertEquals(9_000L, timestamp.chapterTimeMs(chapterStart, page))
        assertNull(timestamp.chapterTimeMs(page, chapterStart))
    }

    @Test
    fun `a relative resource name cannot guess between two narration chapters`() {
        val first = clip("one")
        val other = first.copy(textHref = "Other/Text/ch.xhtml")
        assertNull(timing(first, other).resource("Text/ch.xhtml"))
        assertNotNull(timing(first, other).resource(first.textHref))
    }

    @Test
    fun `the quote is the first actual sentence and permits a missing excerpt`() {
        assertEquals("It was dark.", parseListeningSentence("\"It was dark. They waited.\""))
        assertNull(parseListeningSentence("null"))
    }

    private fun timing(vararg clips: TimedClip) =
        ListeningNarrationTiming(ReadaloudTiming(clips.toList(), mapOf("first.mp3" to 0L, "second.mp3" to 10_000L), 20_000))

    private fun clip(id: String, start: Long = 0, audio: String = "first.mp3") =
        TimedClip("OPS/Text/ch.xhtml", id, audio, start, start + 500)
}

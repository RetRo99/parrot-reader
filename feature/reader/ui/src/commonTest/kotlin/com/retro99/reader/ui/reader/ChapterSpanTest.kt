package com.retro99.reader.ui.reader

import com.retro99.epub.api.TimedClip
import com.retro99.reader.ui.model.TocItemUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The 2026-12-09 user report's book: Chapter 2 is chapter009 to chapter013, pictures in chapter010 and chapter012. */
class ChapterSpanTest {

    private val order = (8..14).map { "OEBPS/chapter0${it.toString().padStart(2, '0')}.xhtml" }
    private val toc = listOf(
        TocItemUiModel(href = "OEBPS/chapter008.xhtml", title = "Chapter 1", level = 0),
        TocItemUiModel(href = "OEBPS/chapter009.xhtml", title = "Chapter 2", level = 0),
        TocItemUiModel(href = "OEBPS/chapter014.xhtml", title = "Chapter 3", level = 0),
    )
    private val chapter2 = order.subList(1, 6)

    // One shared audio file, as in the report: chapter009 7071643..9212810, chapter011 9212810..12685594, chapter013 12685594..14022863.
    private fun clip(href: String, id: String, begin: Long, end: Long) = TimedClip(href, id, "audio.mp3", begin, end)
    private val clips = mapOf(
        "OEBPS/chapter008.xhtml" to listOf(clip("OEBPS/chapter008.xhtml", "mo-5-1-1", 5_049_240, 7_071_000)),
        "OEBPS/chapter009.xhtml" to listOf(clip("OEBPS/chapter009.xhtml", "mo-6-1-1", 7_071_643, 7_080_000), clip("OEBPS/chapter009.xhtml", "mo-6-216-3", 9_200_000, 9_210_000)),
        "OEBPS/chapter011.xhtml" to listOf(clip("OEBPS/chapter011.xhtml", "mo-7-1-1", 9_212_810, 9_220_000), clip("OEBPS/chapter011.xhtml", "mo-7-4-2", 9_280_000, 9_290_000)),
        "OEBPS/chapter013.xhtml" to listOf(clip("OEBPS/chapter013.xhtml", "mo-8-1-1", 12_685_594, 12_700_000)),
        "OEBPS/chapter014.xhtml" to listOf(clip("OEBPS/chapter014.xhtml", "mo-9-1-1", 14_022_863, 14_030_000)),
    )
    private val lengths = narrationFileLengths(order) { clips[it] }

    @Test
    fun `a picture in its own file is part of its Contents chapter`() {
        assertEquals(chapter2, contentsChapterFiles(toc, "OEBPS/chapter010.xhtml", 0.0, order))
        assertEquals(chapter2, contentsChapterFiles(toc, "OEBPS/chapter011.xhtml", 0.5, order))
    }

    @Test
    fun `a chapter of one file or one that starts inside a file keeps the file's own progress`() {
        assertNull(contentsChapterFiles(toc, "OEBPS/chapter008.xhtml", 0.5, order))
        val anchored = toc + TocItemUiModel(href = "OEBPS/chapter011.xhtml#part2", title = "Part 2", level = 1)
        assertNull(contentsChapterFiles(anchored, "OEBPS/chapter011.xhtml", 0.9, order))
    }

    @Test
    fun `chapter progress runs on across the picture`() {
        // Book fractions where each file starts: chapter009 at 0.30, picture 0.36, chapter011 0.364, picture 0.40, chapter013 0.402, chapter014 0.42.
        val starts = listOf(0.25, 0.30, 0.36, 0.364, 0.40, 0.402, 0.42)
        assertEquals(0.5, contentsChapterProgress(0.36, chapter2, order, starts)!!, 1e-9)
        assertEquals(0.0, contentsChapterProgress(0.30, chapter2, order, starts)!!, 1e-9)
        assertEquals(0.9, contentsChapterProgress(0.408, chapter2, order, starts)!!, 1e-9)
        assertNull(contentsChapterProgress(0.36, null, order, starts))
        assertNull(contentsChapterProgress(0.36, chapter2, order, starts.dropLast(1)))
    }

    @Test
    fun `each file's narration runs to the next narrated file and a picture has none`() {
        assertEquals(9_212_810L - 7_071_643L, lengths[1])
        assertEquals(0L, lengths[2])
        assertEquals(12_685_594L - 9_212_810L, lengths[3])
        assertEquals(14_022_863L - 12_685_594L, lengths[5])
        assertEquals(14_030_000L - 14_022_863L, lengths[6])
    }

    @Test
    fun `the chapter's narration before and after the file playing`() {
        val ch9 = 9_212_810L - 7_071_643L
        val ch11 = 12_685_594L - 9_212_810L
        val ch13 = 14_022_863L - 12_685_594L
        assertEquals(ch9 to ch13, narrationAround(chapter2, "OEBPS/chapter011.xhtml", order, lengths))
        assertEquals(0L to ch11 + ch13, narrationAround(chapter2, "OEBPS/chapter009.xhtml", order, lengths))
        assertNull(narrationAround(chapter2, "OEBPS/chapter014.xhtml", order, lengths))
    }

    @Test
    fun `a seek into another file of the chapter starts the sentence at that time there`() {
        val ch9 = 9_212_810L - 7_071_643L
        val clipsOf = { href: String -> clips[href] }
        assertEquals("OEBPS/chapter011.xhtml" to "mo-7-4-2", narrationSeekTarget(chapter2, order, lengths, clipsOf, ch9 + 70_000))
        assertEquals("OEBPS/chapter011.xhtml" to "mo-7-1-1", narrationSeekTarget(chapter2, order, lengths, clipsOf, ch9))
        assertEquals("OEBPS/chapter009.xhtml" to "mo-6-216-3", narrationSeekTarget(chapter2, order, lengths, clipsOf, ch9 - 5_000))
        assertEquals("OEBPS/chapter013.xhtml" to "mo-8-1-1", narrationSeekTarget(chapter2, order, lengths, clipsOf, Long.MAX_VALUE))
    }

    @Test
    fun `a seek on the chapter bar stays in the file playing only inside it`() {
        assertEquals(5_000L, fileSeekMs(105_000L, 100_000L, 50_000L))
        assertNull(fileSeekMs(99_999L, 100_000L, 50_000L))
        assertNull(fileSeekMs(150_000L, 100_000L, 50_000L))
    }

    @Test
    fun `the footer's chapter percent is the Contents chapter's when it spans files`() {
        val onPicture = com.retro99.reader.ui.model.PositionUiModel(
            createdAt = null, href = "OEBPS/chapter010.xhtml", type = "application/xhtml+xml", title = null,
            progression = 1.0, position = 95, totalProgression = 0.36, chapterIndex = null, totalChapters = null,
        )
        assertEquals(100, readerProgress(onPicture, null, null).chapterPercent)
        assertEquals(50, readerProgress(onPicture, null, null, contentsChapter = 0.5).chapterPercent)
    }
}


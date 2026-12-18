package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The designer's answer 12: "Next chapter" goes forward in reading order and is disabled on
 * the last chapter. It used to walk back to the book's start, because the reader's position
 * names a file ("pg-6.htm.html") while every Contents entry of such a book carries a
 * fragment ("pg-6.htm.html#id0224"), so an exact comparison never found where the reader was.
 */
class NextChapterTest {

    private val pride = listOf(
        "pg-1.htm.html#title" to "PRIDE AND PREJUDICE",
        "pg-2.htm.html#id0001" to "CHAPTER I.",
        "pg-2.htm.html#id0007" to "CHAPTER II.",
        "pg-3.htm.html#id0020" to "CHAPTER IV.",
        "pg-4.htm.html#id0040" to "CHAPTER V.",
    ).map { (href, title) -> TocItemUiModel(href, title) }

    private val readingOrder = listOf("cover.xhtml", "pg-1.htm.html", "pg-2.htm.html", "pg-3.htm.html", "pg-4.htm.html")

    @Test fun `from a file whose entries all carry a fragment - Next goes forward`() {
        assertEquals("pg-4.htm.html#id0040", nextChapterHref(pride, "pg-3.htm.html", 0.4, readingOrder))
    }

    @Test fun `within a file of several chapters - Next goes to the next one in it`() {
        assertEquals("pg-2.htm.html#id0007", nextChapterHref(pride, "pg-2.htm.html", 0.1, readingOrder))
        assertEquals("pg-3.htm.html#id0020", nextChapterHref(pride, "pg-2.htm.html", 0.9, readingOrder))
    }

    @Test fun `without the reading order it still goes forward`() {
        assertEquals("pg-4.htm.html#id0040", nextChapterHref(pride, "pg-3.htm.html", 0.4, emptyList()))
    }

    @Test fun `before the first Contents entry - the first chapter is next`() {
        assertEquals("pg-1.htm.html#title", nextChapterHref(pride, "cover.xhtml", 0.0, readingOrder))
    }

    @Test fun `Previous finds the chapter before in a book whose entries all carry a fragment`() {
        // An exact comparison of the file with the entries found nothing, so Previous did nothing.
        assertEquals("pg-2.htm.html#id0007", previousChapterHref(pride, "pg-3.htm.html", 0.4, readingOrder))
        assertEquals("pg-2.htm.html#id0001", previousChapterHref(pride, "pg-2.htm.html", 0.9, readingOrder))
    }

    @Test fun `on the first Contents entry there is no previous one`() {
        assertNull(previousChapterHref(pride, "pg-1.htm.html", 0.5, readingOrder))
        assertNull(previousChapterHref(pride, "cover.xhtml", 0.0, readingOrder))
    }

    @Test fun `on the last chapter there is no next one`() {
        assertNull(nextChapterHref(pride, "pg-4.htm.html", 0.5, readingOrder))
    }

    @Test fun `with no position or no Contents there is no next one`() {
        assertNull(nextChapterHref(pride, null, null, readingOrder))
        assertNull(nextChapterHref(emptyList(), "pg-2.htm.html", 0.1, readingOrder))
    }

    // RA-50: III and IV share c34.xhtml; IV starts at #iv, a quarter into the file.
    private val shared = listOf(
        "c1.xhtml" to "Chapter I",
        "c2.xhtml" to "Chapter II",
        "c34.xhtml" to "Chapter III",
        "c34.xhtml#iv" to "Chapter IV",
        "c5.xhtml" to "Chapter V",
    ).map { (href, title) -> TocItemUiModel(href, title) }
    private val sharedOrder = listOf("c1.xhtml", "c2.xhtml", "c34.xhtml", "c5.xhtml")
    private val ivAt = FileAnchorStarts("c34.xhtml", mapOf("iv" to 0.25))

    @Test fun `RA-50 from V Previous goes to IV at its fragment and the page there is IV`() {
        assertEquals("c34.xhtml#iv", previousChapterHref(shared, "c5.xhtml", 0.0, sharedOrder, ivAt))
        // Without the anchors IV's page reads as III: this half needs them.
        assertEquals("Chapter IV", findTocLocation(shared, "c34.xhtml", 0.25, sharedOrder, ivAt)?.item?.title)
    }

    @Test fun `RA-50 on IV's first page Previous goes to III and not II`() {
        assertEquals("c34.xhtml", previousChapterHref(shared, "c34.xhtml", 0.25, sharedOrder, ivAt))
        assertEquals("c34.xhtml", previousChapterHref(shared, "c34.xhtml", 0.4, sharedOrder, ivAt))
    }

    @Test fun `RA-50 in III Next goes to IV and the header names III`() {
        assertEquals("c34.xhtml#iv", nextChapterHref(shared, "c34.xhtml", 0.125, sharedOrder, ivAt))
        assertEquals("Chapter III", findTocLocation(shared, "c34.xhtml", 0.125, sharedOrder, ivAt)?.item?.title)
    }

    @Test fun `RA-50 on IV the header names IV and Next goes to V`() {
        assertEquals("Chapter IV", findTocLocation(shared, "c34.xhtml", 0.25, sharedOrder, ivAt)?.item?.title)
        assertEquals("c5.xhtml", nextChapterHref(shared, "c34.xhtml", 0.3, sharedOrder, ivAt))
    }

    @Test fun `RA-50 anchors read for another file are not used`() {
        val other = FileAnchorStarts("c2.xhtml", mapOf("iv" to 0.25))
        assertEquals("Chapter III", findTocLocation(shared, "c34.xhtml", 0.3, sharedOrder, other)?.item?.title)
    }

    // III, IV and V in one file.
    private val three = listOf(
        "c2.xhtml" to "Chapter II",
        "c345.xhtml" to "Chapter III",
        "c345.xhtml#iv" to "Chapter IV",
        "c345.xhtml#v" to "Chapter V",
    ).map { (href, title) -> TocItemUiModel(href, title) }
    private val threeOrder = listOf("c2.xhtml", "c345.xhtml")

    @Test fun `RA-50 anchors out of Contents order fall back to the spread rule`() {
        val outOfOrder = FileAnchorStarts("c345.xhtml", mapOf("iv" to 0.6, "v" to 0.3))
        assertEquals(
            findTocLocation(three, "c345.xhtml", 0.65, threeOrder)?.item?.title,
            findTocLocation(three, "c345.xhtml", 0.65, threeOrder, outOfOrder)?.item?.title,
        )
    }

    @Test fun `RA-50 two entries at the same start fall back to the spread rule`() {
        val same = FileAnchorStarts("c345.xhtml", mapOf("iv" to 0.25, "v" to 0.25))
        assertEquals(
            findTocLocation(three, "c345.xhtml", 0.3, threeOrder)?.item?.title,
            findTocLocation(three, "c345.xhtml", 0.3, threeOrder, same)?.item?.title,
        )
    }

    @Test fun `RA-50 nested Contents in one file go by their anchors`() {
        val nested = listOf(
            TocItemUiModel("c2.xhtml", "Part One"),
            TocItemUiModel("c345.xhtml", "Part Two"),
            TocItemUiModel("c345.xhtml#iii", "Chapter III", level = 1),
            TocItemUiModel("c345.xhtml#iv", "Chapter IV", level = 1),
        )
        val at = FileAnchorStarts("c345.xhtml", mapOf("iii" to 0.1, "iv" to 0.5))
        assertEquals("Part Two", findTocLocation(nested, "c345.xhtml", 0.0, threeOrder, at)?.item?.title)
        assertEquals("Chapter III", findTocLocation(nested, "c345.xhtml", 0.4, threeOrder, at)?.item?.title)
        assertEquals("Chapter IV", findTocLocation(nested, "c345.xhtml", 0.5, threeOrder, at)?.item?.title)
        assertEquals("c345.xhtml#iii", previousChapterHref(nested, "c345.xhtml", 0.5, threeOrder, at))
    }

    @Test fun `RA-50 right after landing on IV and before its starts are read the header and Previous use IV`() {
        val landed = FileAnchorStarts("c34.xhtml#iv", emptyMap())
        assertEquals("Chapter IV", findTocLocation(shared, "c34.xhtml", 0.0, sharedOrder, landed)?.item?.title)
        assertEquals("c34.xhtml", previousChapterHref(shared, "c34.xhtml", 0.0, sharedOrder, landed))
    }
}

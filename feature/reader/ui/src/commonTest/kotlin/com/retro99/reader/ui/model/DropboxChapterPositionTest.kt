package com.retro99.reader.ui.model

import com.retro99.base.book.DropboxChapterRef
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DropboxChapterPositionTest {
    private val book = "0123456789abcdef0123456789abcdef"
    private val order = listOf("OEBPS/cover.xhtml", "OEBPS/emma_ch05.xhtml")
    private fun place(href: String) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = null,
        progression = 0.2, position = 1, totalProgression = 0.4, chapterIndex = null, totalChapters = null,
    )

    @Test
    fun `a pulled place opens in the chapter file this copy has`() = runTest {
        val pulled = place("ch:1/2")

        val opened = pulled.withResolvedChapter { order }

        assertEquals(place("OEBPS/emma_ch05.xhtml"), opened)
    }

    @Test
    fun `a reference this copy cannot match opens by total progression`() = runTest {
        val opened = place("ch:7/2").withResolvedChapter { order }

        assertEquals("", opened?.href)
        assertEquals("", place(DropboxChapterRef.UNKNOWN).withResolvedChapter { order }?.href)
        assertEquals(0.4, opened?.totalProgression)
    }

    @Test
    fun `a PDF place resolves and any other place is left as it is without reading the book`() = runTest {
        // The reader gives a PDF copy's one place as its list.
        assertEquals(PdfPosition.HREF, place("ch:0/1").withResolvedChapter { listOf(PdfPosition.HREF) }?.href)
        val plain = place("OEBPS/emma_ch05.xhtml")
        assertEquals(plain, plain.withResolvedChapter { error("the book is not read") })
        assertNull(null.withResolvedChapter { error("the book is not read") })
    }

    @Test
    fun `an index past the end of an EPUB's reading order is no chapter and never the PDF place`() = runTest {
        // order holds two files: index 2 is out of range, not the PDF's `pdf`.
        assertEquals("", place("ch:2/2").withResolvedChapter { order }?.href)
        assertEquals("ch:2/2", highlight("ch:2/2").withResolvedChapter { order }.location.href)
    }

    @Test
    fun `an EPUB whose reading order came back empty resolves nothing and never the PDF place`() = runTest {
        assertEquals("", place("ch:0/1").withResolvedChapter { emptyList() }?.href)
        assertEquals("ch:0/1", highlight("ch:0/1").withResolvedChapter { emptyList() }.location.href)
    }

    private fun highlight(href: String) = SavedItem(
        id = "h-1", book = SavedBookRef("storyteller:$book", book, "Dropbox book", null), type = SavedItemType.Highlight,
        location = SavedLocation(href, "application/xhtml+xml", progression = 0.5, totalProgression = 0.6, position = null, chapterTitle = null),
        anchor = TextAnchor("before", "quote", "after"), color = null, note = null, audio = null, snippetPending = false,
        createdAt = Instant.parse("2026-11-15T10:00:00Z"), updatedAt = Instant.parse("2026-11-15T10:00:00Z"), remoteRevision = 3L,
    )

    @Test
    fun `a pulled Dropbox highlight opens in the chapter file this copy has`() = runTest {
        val opened = highlight("ch:1/2").withResolvedChapter { order }

        assertEquals("OEBPS/emma_ch05.xhtml", opened.location.href)
        assertEquals(0.5, opened.location.progression)
    }

    @Test
    fun `a highlight with a path or a reference this copy cannot match is left as it is`() = runTest {
        val plain = highlight("OEBPS/emma_ch05.xhtml")
        assertEquals(plain, plain.withResolvedChapter { error("the book is not read") })
        assertEquals("ch:9/2", highlight("ch:9/2").withResolvedChapter { order }.location.href)
    }
}

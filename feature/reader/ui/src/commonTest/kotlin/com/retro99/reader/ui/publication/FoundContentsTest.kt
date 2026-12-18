package com.retro99.reader.ui.publication

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.FoundChapter
import com.retro99.epub.api.FoundContents
import com.retro99.epub.api.FoundContentsMethod
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.TocPlace
import com.retro99.reader.ui.navigator.anchorPageStartsScript
import com.retro99.reader.ui.navigator.firstSentenceFromAnchorScript
import com.retro99.reader.ui.reader.FileAnchorStarts
import com.retro99.reader.ui.reader.tocLocator
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** toc-fallback: when Parrot's found chapters replace the book's own list, and how they read and jump. */
class FoundContentsTest {

    private class CountingFinder(private val answer: AppResult<FoundContents?>) : EpubContentsFinder {
        var calls = 0
        override suspend fun findContents(filePath: String): AppResult<FoundContents?> {
            calls++
            return answer
        }
    }

    private val goodToc = listOf(
        TocItemUiModel("OEBPS/cover.xhtml", "Cover"),
        TocItemUiModel("OEBPS/ch1.xhtml", "Chapter 1"),
        TocItemUiModel("OEBPS/ch1.xhtml#s2", "A Part of It", level = 1),
        TocItemUiModel("OEBPS/ch2.xhtml", "Chapter 2"),
    )

    private val found = FoundContents(
        FoundContentsMethod.CHAPTER_LINES,
        listOf(
            FoundChapter("OEBPS/text/a.html", "parrot-toc-p-3", "Part One", 0, 0.1, "before ", "PART ONE", " after"),
            FoundChapter("OEBPS/text/a.html", "parrot-toc-p-9", "1. The Start", 1, 0.4, "b ", "1", " a"),
            FoundChapter("OEBPS/text/b.html", "real-id", "2. The End", 1, 0.0, "", "2", " x"),
        ),
    )

    @Test
    fun `a list naming two or more places is the book's own and useful`() {
        assertTrue(ownContentsAreUseful(goodToc))
        assertTrue(ownContentsAreUseful(listOf(TocItemUiModel("a.xhtml", "A"), TocItemUiModel("a.xhtml#b", "B"))))
    }

    @Test
    fun `an empty list or one place only is useless`() {
        assertFalse(ownContentsAreUseful(emptyList()))
        assertFalse(ownContentsAreUseful(listOf(TocItemUiModel("titlepage.xhtml", "Start"))))
        assertFalse(ownContentsAreUseful(listOf(TocItemUiModel("a.xhtml", "A"), TocItemUiModel("a.xhtml", "Again"))))
    }

    private val longBook = (1..40).map { "text/f$it.xhtml" }

    @Test
    fun `two front matter entries in a long book are not a useful list`() {
        val frontOnly = listOf(TocItemUiModel("text/f1.xhtml", "Cover"), TocItemUiModel("text/f2.xhtml#start", "Start"))
        assertFalse(ownContentsAreUseful(frontOnly, longBook))
    }

    @Test
    fun `two entries that reach into the book or a short book stay useful`() {
        val spread = listOf(TocItemUiModel("text/f1.xhtml", "Part One"), TocItemUiModel("text/f25.xhtml", "Part Two"))
        assertTrue(ownContentsAreUseful(spread, longBook))
        assertTrue(ownContentsAreUseful(spread.take(1) + TocItemUiModel("text/f2.xhtml", "B"), longBook.take(5)))
        assertTrue(ownContentsAreUseful(goodToc, longBook))
    }

    @Test
    fun `front matter only list takes the found chapters`() = runTest {
        val items = foundContentsFor(
            listOf(TocItemUiModel("text/f1.xhtml", "Cover"), TocItemUiModel("text/f2.xhtml", "Start")),
            "/books/x.epub", longBook, CountingFinder(Ok(found)),
        ) { "Section $it" }
        assertNotNull(items)
    }

    @Test
    fun `a good list is kept and the text is never searched`() = runTest {
        val finder = CountingFinder(Ok(found))
        assertNull(foundContentsFor(goodToc, "/books/x.epub", listOf("OEBPS/ch1.xhtml"), finder) { "Section $it" })
        assertEquals(0, finder.calls)
    }

    @Test
    fun `a useless list takes the found chapters spelled as the reading order spells the file`() = runTest {
        val items = foundContentsFor(
            listOf(TocItemUiModel("titlepage.xhtml", "Start")),
            "/books/x.epub",
            listOf("titlepage.xhtml", "text/a.html", "text/b.html"),
            CountingFinder(Ok(found)),
        ) { "Section $it" }
        assertNotNull(items)
        assertEquals(listOf("text/a.html#parrot-toc-p-3", "text/a.html#parrot-toc-p-9", "text/b.html#real-id"), items.map { it.href })
        assertEquals(listOf("Part One", "1. The Start", "2. The End"), items.map { it.title })
        assertEquals(listOf(0, 1, 1), items.map { it.level })
        assertEquals(TocPlace(0.1, "before ", "PART ONE", " after"), items.first().place)
    }

    @Test
    fun `a file the reading order does not name keeps the archive path`() = runTest {
        val items = foundContentsFor(emptyList(), "/books/x.epub", emptyList(), CountingFinder(Ok(found))) { "Section $it" }
        assertEquals("OEBPS/text/a.html#parrot-toc-p-3", items?.first()?.href)
    }

    @Test
    fun `one entry per file is named Section with its number and has no fragment`() = runTest {
        val perFile = FoundContents(
            FoundContentsMethod.FILES,
            listOf(FoundChapter("a.html", null, null, 0, 0.0), FoundChapter("b.html", null, null, 0, 0.0)),
        )
        val items = foundContentsFor(emptyList(), "/x.epub", listOf("a.html", "b.html"), CountingFinder(Ok(perFile))) { "Section $it" }
        assertNotNull(items)
        assertEquals(listOf("a.html", "b.html"), items.map { it.href })
        assertEquals(listOf("Section 1", "Section 2"), items.map { it.title })
        assertEquals(listOf(null, null), items.map { it.place })
    }

    @Test
    fun `nothing found or an unreadable file keeps the book's own list`() = runTest {
        val start = listOf(TocItemUiModel("titlepage.xhtml", "Start"))
        assertNull(foundContentsFor(start, "/x.epub", emptyList(), CountingFinder(Ok(null))) { "Section $it" })
        assertNull(foundContentsFor(start, "/x.epub", emptyList(), CountingFinder(Err(AppError.NotFoundError("gone")))) { "Section $it" })
        assertNull(foundContentsFor(start, null, emptyList(), CountingFinder(Ok(found))) { "Section $it" })
        assertNull(foundContentsFor(start, "/x.epub", emptyList(), null) { "Section $it" })
    }

    @Test
    fun `a found chapter jumps to its title words with its place`() {
        val item = TocItemUiModel("text/a.html#parrot-toc-p-9", "1. The Start", 1, place = TocPlace(0.4, "b ", "1", " a"))
        val jump = foundChapterJump(item)
        assertNotNull(jump)
        assertEquals("text/a.html", jump.href)
        assertEquals(0.4, jump.progression)
        assertEquals("1", jump.match)
        assertTrue(jump.locatorJson.contains("\"progression\":0.4"))
        assertTrue(jump.locatorJson.contains("\"highlight\":\"1\""))
        assertTrue(jump.locatorJson.contains("\"href\":\"text/a.html\""))
        assertNull(foundChapterJump(TocItemUiModel("text/a.html#x", "Own entry")))
    }

    @Test
    fun `found chapters in one file are placed by their own progression before the page measures them`() {
        val toc = listOf(
            TocItemUiModel("a.html#parrot-toc-p-1", "Preface", place = TocPlace(0.02, "", "Preface", "")),
            TocItemUiModel("a.html#parrot-toc-p-80", "Part One", place = TocPlace(0.24, "", "PART ONE", "")),
            TocItemUiModel("a.html#parrot-toc-p-84", "1. A Start", 1, place = TocPlace(0.25, "", "1", "")),
            TocItemUiModel("a.html#parrot-toc-p-400", "2. More", 1, place = TocPlace(0.7, "", "2", "")),
        )
        val locate = tocLocator(toc, "a.html", listOf("a.html"))
        // spread evenly these would be Preface and Part One
        assertEquals("Part One", locate(0.245)?.item?.title)
        assertEquals("1. A Start", locate(0.3)?.item?.title)
        assertEquals("2. More", locate(0.9)?.item?.title)
        // the page's measured starts still win when it has them
        val measured = tocLocator(toc, "a.html", listOf("a.html"), FileAnchorStarts("a.html", mapOf("parrot-toc-p-1" to 0.0, "parrot-toc-p-80" to 0.5, "parrot-toc-p-84" to 0.6, "parrot-toc-p-400" to 0.95)))
        assertEquals("Preface", measured(0.3)?.item?.title)
    }

    @Test
    fun `page scripts find a found chapter's element by its tag and number`() {
        listOf(firstSentenceFromAnchorScript("parrot-toc-p-12"), anchorPageStartsScript(listOf("parrot-toc-p-12"))).forEach { script ->
            assertTrue(script.contains("getElementsByTagName"), script)
            assertTrue(script.contains("parrot-toc-"), script)
        }
    }
}

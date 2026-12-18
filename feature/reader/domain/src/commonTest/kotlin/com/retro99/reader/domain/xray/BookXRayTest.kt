package com.retro99.reader.domain.xray

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubTocEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookXRayTest {
    private class FakeReader(var chapters: Map<String, List<Pair<String, String?>>>) : EpubTextReader, EpubSpineReader {
        var reads = 0
        var failNext = false
        var fingerprint: String? = "v1"
        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = Err(AppError.NotFoundError("unused"))
        override suspend fun forEachChapterText(filePath: String, onChapter: suspend (href: String, text: String?) -> Unit): AppResult<Unit> {
            reads++
            if (failNext) { failNext = false; return Err(AppError.NotFoundError("cannot read")) }
            val book = chapters[filePath] ?: return Err(AppError.NotFoundError("no such book"))
            book.forEach { (href, text) -> onChapter(href, text) }
            return Ok(Unit)
        }
        override suspend fun readFileFingerprint(filePath: String): AppResult<String> = fingerprint?.let { Ok(it) } ?: Err(AppError.NotFoundError("no fingerprint"))
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("unused"))
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("unused"))
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
    }

    private val one = "We saw Darcy at the ball. Darcy danced. Then Darcy left. " + "Filler words go here.\n".repeat(30)
    private val two = "Darcy came back. Darcy wrote to us."
    private val reader = FakeReader(mapOf("a.epub" to listOf("ch1.xhtml" to one, "ch2.xhtml" to two)))

    @Test
    fun `the book is read once for several cards and the card stops before the page`() = runTest {
        val xray = BookXRay(reader, reader)
        val early = assertNotNull(xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0))
        assertEquals(3, early.count)
        val late = assertNotNull(xray.card("a.epub", "Darcy", "ch2.xhtml", 1.0))
        assertEquals(3, late.count) // still before the page start: margin keeps the page's own lines out
        assertEquals(1, reader.reads)
    }

    @Test
    fun `ask text stops at the bound and lists the names seen by it and shares the index with cards`() = runTest {
        val xray = BookXRay(reader, reader)
        val early = assertNotNull(xray.askText("a.epub", "ch2.xhtml", 0.0, "Darcy came back.", "Filler words go here."))
        assertEquals(early.index.text.indexOf("Darcy came back."), early.bound)
        assertEquals(listOf("Darcy"), early.names)
        // A name that first shows after the position is not offered.
        val book = FakeReader(mapOf("b.epub" to listOf("c1.xhtml" to "We met Alice and Bob. Later we saw Alice and Bob leave. " + "Filler words go here.\n".repeat(5), "c2.xhtml" to "Opening line.\nCarol spoke. Carol and Carol agreed.")))
        val ask = assertNotNull(BookXRay(book, book).askText("b.epub", "c2.xhtml", 0.0, "Carol spoke.", "Opening line."))
        assertTrue("Carol" !in ask.names)
        assertEquals(listOf("Alice", "Bob"), ask.names.sorted())
        assertNull(xray.askText("a.epub", "nowhere.xhtml", 0.5))
        assertNull(xray.askText("book.pdf", "ch1.xhtml", 0.5))
        assertEquals(emptyList(), assertNotNull(xray.askText("a.epub", "ch2.xhtml", 0.0, "Darcy came back.", "Filler words go here.", language = "de")).names)
        assertEquals(1, reader.reads)
    }

    @Test
    fun `an unreadable book is reported and an unknown chapter has no card`() = runTest {
        val xray = BookXRay(reader, reader)
        var failed = false
        try { xray.card("missing.epub", "Darcy", "ch1.xhtml", 0.5) } catch (error: XRayUnavailable) { failed = true }
        assertTrue(failed)
        assertNull(xray.card("a.epub", "Darcy", "nowhere.xhtml", 0.5))
    }

    @Test
    fun `a selection that is not a name never reads the book`() = runTest {
        val fresh = FakeReader(mapOf("a.epub" to listOf("ch1.xhtml" to one)))
        assertNull(BookXRay(fresh, fresh).card("a.epub", "went to the ball", "ch1.xhtml", 0.5))
        assertEquals(0, fresh.reads)
    }

    @Test
    fun `a failed build is not kept and the next lookup tries again`() = runTest {
        val xray = BookXRay(reader, reader)
        reader.failNext = true
        var failures = 0
        try { xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0) } catch (error: XRayUnavailable) { failures++ }
        assertEquals(1, failures)
        assertNotNull(xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0))
        assertEquals(2, reader.reads)
    }

    @Test
    fun `a replaced file under the same path is indexed again`() = runTest {
        val xray = BookXRay(reader, reader)
        assertEquals(3, xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)?.count)
        reader.chapters = mapOf("a.epub" to listOf("ch1.xhtml" to (one + "We met Darcy. We saw Darcy. Then Darcy left. "), "ch2.xhtml" to two))
        reader.fingerprint = "v2"
        assertEquals(6, xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)?.count)
        assertEquals(2, reader.reads)
    }

    @Test
    fun `German is skipped by the book's language and by its text when the language is missing`() = runTest {
        val german = "Der Mann sah Darcy nicht und die Kinder spielten mit dem Hund. Darcy war ein guter Mann, und ich glaube es ist so. ".repeat(12) + "Darcy kam. "
        val de = FakeReader(mapOf("g.epub" to listOf("ch1.xhtml" to german, "ch2.xhtml" to two)))
        assertNull(BookXRay(de, de).card("g.epub", "Darcy", "ch2.xhtml", 0.0, language = null))
        assertNull(BookXRay(de, de).card("g.epub", "Darcy", "ch2.xhtml", 0.0, language = "de-AT"))
        // The book says English, so the text is not second-guessed.
        assertNotNull(BookXRay(de, de).card("g.epub", "Darcy", "ch2.xhtml", 0.0, language = "en"))
        assertNotNull(BookXRay(reader, reader).card("a.epub", "Darcy", "ch2.xhtml", 0.0, language = null))
    }

    @Test
    fun `a PDF or a comic never builds an index`() = runTest {
        val xray = BookXRay(reader, reader)
        for (path in listOf("/books/a.pdf", "/books/A.PDF", "/books/a.cbz", "/books/a.cbr", "/books/a.cb7")) assertNull(xray.card(path, "Darcy", "ch1.xhtml", 0.5), path)
        assertEquals(0, reader.reads)
    }

    @Test
    fun `a located selection gives the card the text before the word itself`() = runTest {
        val chapter = "We saw Darcy. We met Darcy. Then Darcy spoke. Then Darcy left. " + "Filler words go here.\n".repeat(30)
        val own = FakeReader(mapOf("l.epub" to listOf("ch1.xhtml" to chapter)))
        val fourth = chapter.indexOf("Then Darcy left") + 5
        // The progression says the very end of the chapter; the selection's own text says the fourth Darcy.
        val card = assertNotNull(BookXRay(own, own).card("l.epub", "Darcy", "ch1.xhtml", 0.99, quote = "Darcy", before = "Darcy spoke. Then "))
        assertEquals(3, card.count)
        assertTrue(card.quotes.all { it.end <= fourth })
    }

    @Test
    fun `an unchanged file is read once`() = runTest {
        val xray = BookXRay(reader, reader)
        xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)
        xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)
        assertEquals(1, reader.reads)
    }

    @Test
    fun `a file whose fingerprint cannot be read is never cached`() = runTest {
        val xray = BookXRay(reader, reader)
        reader.fingerprint = null
        xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)
        reader.chapters = mapOf("a.epub" to listOf("ch1.xhtml" to (one + "We met Darcy. We saw Darcy. Then Darcy left. "), "ch2.xhtml" to two))
        assertEquals(6, xray.card("a.epub", "Darcy", "ch2.xhtml", 0.0)?.count)
        assertEquals(2, reader.reads)
    }
}

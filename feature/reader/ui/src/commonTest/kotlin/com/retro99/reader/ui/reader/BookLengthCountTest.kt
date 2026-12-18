package com.retro99.reader.ui.reader

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubTextReader
import com.retro99.reader.ui.model.PdfPosition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The length the reader stores for "finished": the book's words, or a PDF's pages. */
class BookLengthCountTest {

    private class Lengths : BookLengthsRepository {
        val saved = MutableStateFlow<Map<String, BookLength>>(emptyMap())
        override fun observeAll(): Flow<Map<String, BookLength>> = saved
        override suspend fun save(bookUuid: String, length: BookLength) {
            val old = saved.value[bookUuid]
            saved.value += bookUuid to length.copy(
                positions = length.positions?.takeIf { length.words == null && length.pages == null }
                    ?: old?.positions?.takeIf { old.words == null || old.words == length.words },
            )
        }
        override suspend fun savePositions(bookUuid: String, positions: Int) {
            saved.value += bookUuid to (saved.value[bookUuid] ?: BookLength()).copy(positions = positions)
        }
        override suspend fun delete(bookUuid: String) { saved.value -= bookUuid }
    }

    private class Chapters(private vararg val chapters: Pair<String, String>) : EpubTextReader {
        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> =
            Ok(chapters.map { (href, text) -> EpubChapterText(href, null, text, emptyList()) })
    }

    @Test fun `the reader saves the book's words when it counts them`() = runTest {
        val lengths = Lengths()
        val words = countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two three", "c2.xhtml" to "four five"), "book-1", lengths)
        assertEquals(5, words?.sumOf { it.words })
        assertEquals(mapOf("book-1" to BookLength(words = 5)), lengths.saved.value)
    }

    @Test fun `the reader's page count is kept beside the words and survives a recount of the same book`() = runTest {
        val lengths = Lengths()
        val reader = Chapters("c1.xhtml" to "one two three", "c2.xhtml" to "four five")
        countAndSaveBookLength("book.epub", reader, "book-1", lengths)
        saveBookPositions(lengths, "book-1", 357)
        assertEquals(BookLength(words = 5, positions = 357), lengths.saved.value["book-1"])
        countAndSaveBookLength("book.epub", reader, "book-1", lengths)
        assertEquals(357, lengths.saved.value["book-1"]?.positions)
    }

    @Test fun `a changed book file clears the stored page count`() = runTest {
        val lengths = Lengths()
        saveBookPositions(lengths, "book-1", 357)
        countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two three"), "book-1", lengths)
        assertEquals(357, lengths.saved.value["book-1"]?.positions)
        countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two three four"), "book-1", lengths)
        assertEquals(BookLength(words = 4), lengths.saved.value["book-1"])
    }

    @Test fun `a book with no honest count saves nothing`() = runTest {
        val lengths = Lengths()
        assertNull(countAndSaveBookLength("empty.epub", Chapters("c1.xhtml" to " "), "book-1", lengths))
        assertEquals(emptyMap(), lengths.saved.value)
    }

    @Test fun `the Gutenberg licence and what follows it are back matter`() = runTest {
        val reader = Chapters(
            "c1.xhtml" to "It is a truth",
            "footer.xhtml" to "\n  *** END OF THE PROJECT GUTENBERG EBOOK PRIDE AND PREJUDICE *** Updated editions will replace",
            "wrap.xhtml" to "cover",
        )
        val chapters = countBookWords("book.epub", reader)!!
        assertEquals(listOf(false, true, true), chapters.map { it.backMatter })
        assertEquals(BookLength(words = 4 + 15 + 1, backMatterWords = 15 + 1), chapters.toBookLength())
    }

    @Test fun `the licence words in the middle of a book are not back matter`() = runTest {
        val chapters = countBookWords("book.epub", Chapters("c1.xhtml" to "see *** END OF THE PROJECT GUTENBERG here", "c2.xhtml" to "more"))!!
        assertEquals(BookLength(words = 9), chapters.toBookLength())
    }

    @Test fun `a PDF's page count comes from a saved page past the first`() {
        assertEquals(120, PdfPosition.pageCount(PdfPosition.locator(37, 120, null).position, PdfPosition.locator(37, 120, null).totalProgression))
        assertEquals(10, PdfPosition.pageCount(10, 0.9))
        assertEquals(3, PdfPosition.pageCount(2, 1.0 / 3))
        // Page 1 is 0 whatever the count.
        assertNull(PdfPosition.pageCount(1, 0.0))
        assertNull(PdfPosition.pageCount(null, 0.5))
        assertNull(PdfPosition.pageCount(5, null))
    }

    // Fix round 1.

    @Test fun `only the last licence of a collection and what follows are back matter`() = runTest {
        val reader = Chapters(
            "s1.xhtml" to "first story",
            "l1.xhtml" to "*** END OF THE PROJECT GUTENBERG EBOOK ONE *** licence",
            "s2.xhtml" to "second story here",
            "l2.xhtml" to "*** END OF THE PROJECT GUTENBERG EBOOK TWO *** licence",
            "wrap.xhtml" to "cover",
        )
        val chapters = countBookWords("book.epub", reader)!!
        assertEquals(listOf(false, false, false, true, true), chapters.map { it.backMatter })
        assertEquals(BookLength(words = 2 + 10 + 3 + 10 + 1, backMatterWords = 10 + 1), chapters.toBookLength())
    }

    @Test fun `the older licence form is back matter whatever its case`() = runTest {
        for (marker in listOf("*** END OF THIS PROJECT GUTENBERG EBOOK", "*** End of this Project Gutenberg EBook", "*** end of the project gutenberg ebook")) {
            val chapters = countBookWords("book.epub", Chapters("c1.xhtml" to "story", "footer.xhtml" to " $marker X ***"))!!
            assertEquals(listOf(false, true), chapters.map { it.backMatter }, marker)
        }
    }

    @Test fun `the older licence words in the middle of a chapter are not back matter`() = runTest {
        val chapters = countBookWords("book.epub", Chapters("c1.xhtml" to "story", "c2.xhtml" to "see *** END OF THIS PROJECT GUTENBERG here"))!!
        assertEquals(listOf(false, false), chapters.map { it.backMatter })
    }

    @Test fun `a count that comes back empty removes the copy's earlier length`() = runTest {
        val lengths = Lengths()
        lengths.save("book-1", BookLength(words = 5))
        assertNull(countAndSaveBookLength("empty.epub", Chapters("c1.xhtml" to " "), "book-1", lengths))
        assertEquals(emptyMap(), lengths.saved.value)
    }

    @Test fun `a recount with no readable text retains the current reader page count`() = runTest {
        val lengths = Lengths()
        lengths.save("book-1", BookLength(words = 5, backMatterWords = 2))
        saveBookPositions(lengths, "book-1", 24)

        val words = countAndSaveBookLength(
            "empty.epub", Chapters("c1.xhtml" to " "), "book-1", lengths,
            positionCount = { 24 },
        )

        assertNull(words)
        assertEquals(BookLength(positions = 24), lengths.saved.value["book-1"])
    }

    /** The package's reading order (one Readium position per file of a fixed-layout book). */
    private fun pageList(files: Int, fixedLayout: Boolean) =
        CompletableDeferred(EpubPageList(readingOrder = List(files) { "p$it.xhtml" }, pages = emptyList(), fixedLayout = fixedLayout))

    @Test fun `a fixed-layout book stores no words`() = runTest {
        val lengths = Lengths()
        lengths.save("book-1", BookLength(words = 5))
        val chapters = countAndSaveBookLength("manga.epub", Chapters("c1.xhtml" to "one two"), "book-1", lengths, pageList(0, fixedLayout = true))
        assertEquals(2, chapters?.sumOf { it.words })
        assertEquals(emptyMap(), lengths.saved.value)
    }

    // Fix round 3: a fixed-layout book finishes on its last page.

    @Test fun `a fixed-layout book with no text still stores its pages`() = runTest {
        val lengths = Lengths()
        countAndSaveBookLength("manga.epub", Chapters("p1.xhtml" to ""), "book-1", lengths, pageList(24, fixedLayout = true))
        assertEquals(mapOf("book-1" to BookLength(pages = 24)), lengths.saved.value)
    }

    @Test fun `a 100-word reflowable picture book stores no pages and is finished at 98 percent`() = runTest {
        val lengths = Lengths()
        val text = List(10) { "ten words on this picture page of the little book" }
        countAndSaveBookLength("picture.epub", Chapters(*Array(10) { "c$it.xhtml" to text[it] }), "book-1", lengths, pageList(10, fixedLayout = false))
        val length = lengths.saved.value.getValue("book-1")
        assertEquals(BookLength(words = 100), length)
        assertFalse(BookFinish.reached(0.9, length))
        assertTrue(BookFinish.reached(0.98, length))
    }

    // Fix round 4: only a fixed-layout EPUB stores pages, its reading order's length; the words never wait.

    @Test fun `a reflowable book of files of 2 2 2 and 4 positions is not finished halfway`() = runTest {
        // Round 3 made 2 pages of it from its last file's start (0.6) and finished it at 0.5.
        val lengths = Lengths()
        countAndSaveBookLength("short.epub", Chapters("a.xhtml" to "a few", "b.xhtml" to "short", "c.xhtml" to "words", "d.xhtml" to "only"), "book-1", lengths, pageList(4, fixedLayout = false))
        val length = lengths.saved.value.getValue("book-1")
        assertEquals(BookLength(words = 5), length)
        assertFalse(BookFinish.reached(0.5, length))
        assertFalse(BookFinish.reached(0.7, length))
        assertTrue(BookFinish.reached(0.98, length))
    }

    @Test fun `a 24-page fixed-layout EPUB stores pages 24 and is finished on page 24 only`() = runTest {
        val lengths = Lengths()
        countAndSaveBookLength("manga.epub", Chapters("p1.xhtml" to "one two"), "book-1", lengths, pageList(24, fixedLayout = true))
        val length = lengths.saved.value.getValue("book-1")
        assertEquals(BookLength(pages = 24), length)
        assertFalse(BookFinish.reached(22.0 / 24, length))
        assertTrue(BookFinish.reached(23.0 / 24, length))
    }

    @Test fun `the words are shown while the page list has not arrived and a fixed layout then stores only its pages`() = runTest {
        val lengths = Lengths()
        val pages = CompletableDeferred<EpubPageList?>()
        val shown = CompletableDeferred<List<ChapterWords>?>()
        val job = launch {
            countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two three"), "book-1", lengths, pages) { shown.complete(it) }
        }
        assertEquals(3, shown.await()?.sumOf { it.words }) // the count runs on Dispatchers.Default
        assertEquals(emptyMap(), lengths.saved.value)
        assertTrue(job.isActive)
        pages.complete(EpubPageList(readingOrder = List(5) { "p$it.xhtml" }, pages = emptyList(), fixedLayout = true))
        job.join()
        assertEquals(mapOf("book-1" to BookLength(pages = 5)), lengths.saved.value)
    }

    @Test fun `a count closed before the page list arrives stores nothing`() = runTest {
        val lengths = Lengths()
        val shown = CompletableDeferred<List<ChapterWords>?>()
        val job = launch {
            countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two three"), "book-1", lengths, CompletableDeferred()) { shown.complete(it) }
        }
        shown.await()
        job.cancel()
        job.join()
        assertEquals(emptyMap(), lengths.saved.value)
    }

    @Test fun `a reflowable book stores its words once the page list says so`() = runTest {
        val lengths = Lengths()
        val list = EpubPageList(readingOrder = listOf("c1.xhtml"), pages = emptyList(), fixedLayout = false)
        countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two"), "book-1", lengths, CompletableDeferred<EpubPageList?>().apply { complete(list) })
        assertEquals(mapOf("book-1" to BookLength(words = 2)), lengths.saved.value)
    }

    @Test fun `a book with no page list keeps its words`() = runTest {
        val lengths = Lengths()
        countAndSaveBookLength("book.epub", Chapters("c1.xhtml" to "one two"), "book-1", lengths, CompletableDeferred<EpubPageList?>().apply { complete(null) })
        assertEquals(mapOf("book-1" to BookLength(words = 2)), lengths.saved.value)
    }

    // finished-everywhere item 3: the licence inside the story's own last file.

    @Test fun `a licence line inside the story's last file starts the back matter there`() = runTest {
        val reader = Chapters(
            "c1.xhtml" to "one two three",
            "c2.xhtml" to "end of story\n*** END OF THE PROJECT GUTENBERG EBOOK X ***\nlicence words here",
            "wrap.xhtml" to "cover",
        )
        val chapters = countBookWords("book.epub", reader)!!
        assertEquals(listOf(0, 12, 1), chapters.map { it.backMatterWords })
        assertEquals(BookLength(words = 3 + 15 + 1, backMatterWords = 12 + 1), chapters.toBookLength())
    }

    @Test fun `only the last licence line of a collection inside story files counts`() = runTest {
        val reader = Chapters(
            "s1.xhtml" to "first story\n*** END OF THE PROJECT GUTENBERG EBOOK ONE ***\nlicence",
            "s2.xhtml" to "second story\n  *** end of this project gutenberg ebook two ***\nlicence",
        )
        val chapters = countBookWords("book.epub", reader)!!
        assertEquals(listOf(0, 10), chapters.map { it.backMatterWords })
    }

    @Test fun `the phrase in running text stays story`() = runTest {
        val chapters = countBookWords(
            "book.epub",
            Chapters("c1.xhtml" to "story", "c2.xhtml" to "he wrote *** END OF THE PROJECT GUTENBERG in a letter\nand more"),
        )!!
        assertEquals(listOf(0, 0), chapters.map { it.backMatterWords })
    }
}

package com.retro99.reader.ui.reader

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.countWords
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubTextReader
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.publication.PublicationState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The book's time left is reading time: words left in the whole book at the chapter line's speed. */
class BookWordsLeftTest {
    private val book = listOf(
        ChapterWords("OEBPS/c1.xhtml", 5_000),
        ChapterWords("OEBPS/c2.xhtml", 6_000),
        ChapterWords("OEBPS/c3.xhtml", 4_000),
        ChapterWords("OEBPS/c4.xhtml", 7_000),
    )

    private fun time(remainingWords: Int, wpm: Int = 200) =
        ChapterReadingTimeInfo(remainingMinutes = remainingWords / wpm, remainingWords = remainingWords, totalWords = 6_000, wordsPerMinute = wpm)

    @Test fun `words left are the rest of this chapter plus every later chapter`() {
        // 1 000 left in c2, then c3 and c4: 12 000 words at 200 wpm.
        assertEquals(60, bookMinutesLeft(book, "OEBPS/c2.xhtml", time(1_000)))
    }

    @Test fun `the Gutenberg licence is not left to read`() {
        // c3 ends with 1 000 licence words and c4 is all licence: 1 000 story words in c2, 500 in c3.
        val gutenberg = listOf(
            ChapterWords("OEBPS/c2.xhtml", 6_000),
            ChapterWords("OEBPS/c3.xhtml", 1_500, backMatterWords = 1_000),
            ChapterWords("OEBPS/c4.xhtml", 3_000, backMatterWords = 3_000),
        )
        assertEquals(7, bookMinutesLeft(gutenberg, "OEBPS/c2.xhtml", time(1_000)))
        // At the licence's first line in c3 nothing of the story is left.
        assertEquals(0, bookMinutesLeft(gutenberg, "OEBPS/c3.xhtml", time(1_000)))
        assertEquals(0, bookMinutesLeft(gutenberg, "OEBPS/c4.xhtml", time(3_000)))
    }

    @Test fun `the locator's href matches the file's path however it is written`() {
        assertEquals(60, bookMinutesLeft(book, "OEBPS/./c2.xhtml#p4", time(1_000)))
    }

    @Test fun `the book's minutes are never fewer than the chapter's`() {
        for (wpm in listOf(90, 199, 250, 333)) for (left in listOf(0, 1, 199, 2_999, 6_000)) for (chapter in book) {
            val time = time(left, wpm)
            val minutes = bookMinutesLeft(book, chapter.href, time)
            assertTrue(minutes != null && minutes >= time.remainingMinutes, "wpm $wpm left $left in ${chapter.href}: $minutes")
        }
    }

    @Test fun `on the last chapter the book's minutes equal the chapter's`() {
        for (wpm in listOf(90, 199, 250, 333)) for (left in listOf(0, 1, 199, 2_999, 7_000)) {
            val time = time(left, wpm)
            assertEquals(time.remainingMinutes, bookMinutesLeft(book, "OEBPS/c4.xhtml", time))
        }
    }

    @Test fun `nothing until the words are counted`() {
        assertNull(bookMinutesLeft(null, "OEBPS/c2.xhtml", time(1_000)))
        assertNull(reader(position("OEBPS/c2.xhtml"), words = null).progress.bookMinutesLeft)
    }

    @Test fun `nothing without the chapter line or for a chapter the count does not know`() {
        assertNull(bookMinutesLeft(book, "OEBPS/c2.xhtml", null))
        assertNull(bookMinutesLeft(book, "OEBPS/notes.xhtml", time(1_000)))
    }

    @Test fun `the reader's progress carries the book's minutes beside the chapter's`() {
        val progress = reader(position("OEBPS/c3.xhtml"), words = book).progress
        assertEquals(5, progress.chapterMinutesLeft)
        assertEquals(40, progress.bookMinutesLeft)
    }

    @Test fun `a PDF or a comic shows nothing extra`() {
        assertNull(reader(position(PdfPosition.HREF), words = null, time = null).progress.bookMinutesLeft)
        assertNull(reader(position("page-001.jpg"), words = null, time = null).progress.bookMinutesLeft)
    }

    @Test fun `words are counted as the chapter line's script counts them`() {
        assertEquals(0, countWords(""))
        assertEquals(0, countWords(" \n\t "))
        assertEquals(5, countWords("  It is a truth\nuniversally\t"))
        assertEquals(3, countWords("well-known — truth"))
    }

    @Test fun `every chapter is counted once in reading order`() = runTest {
        val reader = FakeTextReader(Ok(listOf(chapter("OEBPS/c1.xhtml", "one two three"), chapter("OEBPS/c2.xhtml", "four five"))))
        assertEquals(listOf(ChapterWords("OEBPS/c1.xhtml", 3), ChapterWords("OEBPS/c2.xhtml", 2)), countBookWords("book.epub", reader))
        assertEquals(1, reader.reads)
    }

    @Test fun `a file with no readable text counts nothing`() = runTest {
        assertNull(countBookWords("book.pdf", FakeTextReader(Err(AppError.NotFoundError("not an EPUB")))))
        assertNull(countBookWords("empty.epub", FakeTextReader(Ok(listOf(chapter("OEBPS/c1.xhtml", " "))))))
    }

    @Test fun `a chapter that was skipped gives no estimate rather than a short one`() = runTest {
        val reader = StreamingTextReader(listOf("OEBPS/c1.xhtml" to "one two", "OEBPS/c2.xhtml" to null, "OEBPS/c3.xhtml" to "three"))
        assertNull(countBookWords("book.epub", reader))
    }

    @Test fun `an encrypted or unreadable book gives no estimate`() = runTest {
        val reader = StreamingTextReader(emptyList(), result = Err(AppError.NotFoundError("encrypted content")))
        assertNull(countBookWords("book.epub", reader))
    }

    @Test fun `closing the reader stops the count at the next chapter`() = runTest {
        lateinit var count: Job
        // Would hand out a thousand chapters; the reader closes after the first.
        val reader = StreamingTextReader(List(1_000) { "OEBPS/c$it.xhtml" to "word" }, afterFirst = { count.cancel() })
        var result: List<ChapterWords>? = emptyList()
        count = launch { result = countBookWords("book.epub", reader) }
        count.join()
        assertTrue(count.isCancelled)
        assertEquals(2, reader.handed, "chapters handed before the count stopped")
        assertEquals(emptyList(), result)
    }

    private fun chapter(href: String, text: String) = EpubChapterText(href, null, text, emptyList())

    /** Hands chapters over one at a time, as the real reader does; text null is a skipped chapter. */
    private class StreamingTextReader(
        private val chapters: List<Pair<String, String?>>,
        private val result: AppResult<Unit> = Ok(Unit),
        private val afterFirst: () -> Unit = {},
    ) : EpubTextReader {
        var handed = 0
        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = error("reads the whole book")
        override suspend fun forEachChapterText(filePath: String, onChapter: suspend (href: String, text: String?) -> Unit): AppResult<Unit> {
            if (result.isErr) return result
            chapters.forEach { (href, text) ->
                handed++
                onChapter(href, text)
                if (handed == 1) afterFirst()
            }
            return result
        }
    }

    private class FakeTextReader(private val result: AppResult<List<EpubChapterText>>) : EpubTextReader {
        var reads = 0
        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = result.also { reads++ }
    }

    private fun position(href: String) = PositionUiModel(
        createdAt = null, href = href, type = "application/xhtml+xml", title = "Chapter",
        progression = 0.4, position = 12, totalProgression = 0.34, chapterIndex = 2, totalChapters = 4,
    )

    private fun reader(position: PositionUiModel, words: List<ChapterWords>?, time: ChapterReadingTimeInfo? = time(1_000)) = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        bookWords = words,
        publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = position),
        chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        chapterReadingTimeInfo = time,
    )
}

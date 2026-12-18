package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The designer's answer 6: a file that covers several Contents entries is named by the
 * range from its first to its last entry, wherever a chapter is named for preparing.
 */
class PreparedChapterLabelTest {

    private fun label(contents: List<Pair<String, String>>, file: String) =
        preparedChapterLabel(
            contents = contents,
            chapterHref = file,
            range = { first, last -> "$first – $last" },
            more = { first, count -> "$first and $count more" },
        )

    private val pride = listOf(
        "pg-5.htm.html#id0200" to "CHAPTER XXX.",
        "pg-6.htm.html#id0224" to "CHAPTER XXXI.",
        "pg-6.htm.html#id0229" to "CHAPTER XXXII.",
        "pg-6.htm.html#id0233" to "CHAPTER XXXIII.",
        "pg-6.htm.html#id0240" to "CHAPTER XXXIV.",
        "pg-6.htm.html#id0245" to "CHAPTER XXXV.",
        "pg-7.htm.html#id0250" to "CHAPTER XXXVI.",
    )

    @Test fun `a file with one entry is named by it`() {
        assertEquals("The Long Table", label(listOf("a.xhtml" to "The Long Table"), "a.xhtml"))
    }

    @Test fun `a file with several entries is named from the first to the last - in title case`() {
        assertEquals("Chapter Xxxi – Chapter Xxxv", label(pride, "pg-6.htm.html"))
    }

    @Test fun `the href may carry a fragment or a leading slash`() {
        assertEquals("Chapter Xxxi – Chapter Xxxv", label(pride, "/pg-6.htm.html#id0233"))
    }

    @Test fun `a label that is not all capitals is kept as it is`() {
        val contents = listOf("b.xhtml#1" to "4. Stocks and Sauces", "b.xhtml#2" to "5. The Long Table")
        assertEquals("4. Stocks and Sauces – 5. The Long Table", label(contents, "b.xhtml"))
    }

    @Test fun `a single all-caps label is title-cased too`() {
        assertEquals("Chapter Xxx", label(pride, "pg-5.htm.html"))
    }

    @Test fun `a title longer than about 24 characters gives the first and a count`() {
        val contents = listOf(
            "c.xhtml#1" to "“MR. DARCY WITH HIM.” CHAPTER LIII.",
            "c.xhtml#2" to "CHAPTER LIV.",
            "c.xhtml#3" to "CHAPTER LV.",
            "c.xhtml#4" to "CHAPTER LVI.",
        )
        assertEquals("“Mr. Darcy With Him.” Chapter Liii and 3 more", label(contents, "c.xhtml"))
    }

    @Test fun `a file with no Contents entry has no name`() {
        assertNull(label(pride, "cover.xhtml"))
    }

    @Test fun `the Listening row finds its queued job by file when the job carries a range name`() {
        val state = ReaderViewState(
            bookType = com.retro99.books.domain.model.BookType.EBOOK,
            bookUuid = "pride",
            tableOfContents = pride.map { (href, title) -> TocItemUiModel(href, title) },
            chapterAudioQueue = listOf(
                ChapterAudioQueueEntry(
                    jobId = "other",
                    chapterHref = "pg-6.htm.html",
                    chapterTitle = "Chapter One",
                    bookTitle = "Another Book",
                    startSentenceIndex = 0,
                    isRunning = false,
                    bookId = "other-book",
                ),
                ChapterAudioQueueEntry(
                    jobId = "job-6",
                    chapterHref = "pg-6.htm.html",
                    chapterTitle = "Chapter Xxxi – Chapter Xxxv",
                    bookTitle = "Pride and Prejudice",
                    startSentenceIndex = 0,
                    isRunning = false,
                    bookId = "pride",
                ),
            ),
        )

        assertEquals("job-6", state.chapterAudioQueueJobFor("pg-6.htm.html"))
    }
}

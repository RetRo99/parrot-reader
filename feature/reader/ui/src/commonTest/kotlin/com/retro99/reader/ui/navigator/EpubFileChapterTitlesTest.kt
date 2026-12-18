package com.retro99.reader.ui.navigator

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.FoundChapter
import com.retro99.epub.api.FoundContents
import com.retro99.epub.api.FoundContentsMethod
import com.retro99.epub.api.EpubTocEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * RA-19: the iPhone's background preparation names a chapter from the EPUB file's own
 * Contents, as a chapter prepared by hand is named, instead of leaving it empty.
 */
class EpubFileChapterTitlesTest {
    private val reader = object : EpubSpineReader {
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Ok(emptyList())
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> =
            Ok(listOf("OEBPS/one.xhtml", "OEBPS/two.xhtml", "OEBPS/three.xhtml"))
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(
            listOf(
                EpubTocEntry("OEBPS/one.xhtml", "CHAPTER I."),
                EpubTocEntry("OEBPS/two.xhtml", "Chapter II"),
                EpubTocEntry("OEBPS/two.xhtml", "Chapter III"),
            ),
        )
    }

    @Test
    fun `chapters are named from the file's Contents and a range where a file holds several`() = runTest {
        val titles = EpubFileChapterText("book.epub", reader).chapterTitles(
            range = { first, last -> "$first – $last" },
            more = { first, count -> "$first and $count more" },
        )

        assertEquals(mapOf("OEBPS/one.xhtml" to "Chapter I", "OEBPS/two.xhtml" to "Chapter II – Chapter III"), titles)
    }

    /** QA-BUG-2665: a book whose own list is useless is named by the chapters Parrot found, as its Contents sheet is. */
    @Test
    fun `chapters Parrot found name the files when the own list is useless`() = runTest {
        val sparse = object : EpubSpineReader by reader {
            override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> =
                Ok(listOf(EpubTocEntry("OEBPS/one.xhtml", "Cover")))
        }
        val finder = object : EpubContentsFinder {
            override suspend fun findContents(filePath: String): AppResult<FoundContents?> = Ok(
                FoundContents(
                    FoundContentsMethod.CHAPTER_LINES,
                    listOf(
                        FoundChapter("OEBPS/two.xhtml", "parrot-toc-p-1", "1. Lantern Harbour", 0, 0.1, "", "1", ""),
                        FoundChapter("OEBPS/three.xhtml", "parrot-toc-p-2", "2. Saffron Quay", 0, 0.1, "", "2", ""),
                    ),
                ),
            )
        }
        val titles = EpubFileChapterText("book.epub", sparse).chapterTitles(
            range = { first, last -> "$first – $last" },
            more = { first, count -> "$first and $count more" },
            finder = finder,
        )

        assertEquals(mapOf("OEBPS/two.xhtml" to "1. Lantern Harbour", "OEBPS/three.xhtml" to "2. Saffron Quay"), titles)
    }
}

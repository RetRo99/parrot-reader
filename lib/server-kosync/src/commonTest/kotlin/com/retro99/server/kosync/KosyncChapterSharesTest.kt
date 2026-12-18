package com.retro99.server.kosync

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTocEntry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The reading order's stored file lengths, as the archive holds them. */
private class FakeSpine(
    private val lengths: List<Pair<String, Long>>,
    private val fails: Boolean = false,
) : EpubSpineReader {
    override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Ok(lengths.map { it.first })
    override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Ok(lengths.map { it.first })
    override suspend fun readReadingOrderEntryLengths(filePath: String): AppResult<List<Pair<String, Long>>> =
        if (fails) Err(AppError.UnknownError(RuntimeException("boom"))) else Ok(lengths)
    override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
    override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
}

/** QA-BUG-0205: the share a Parrot place has in the reader, by Readium's positions (EpubPositionsService and EpubNavigatorFragment, readium 3.4.0). */
class KosyncChapterSharesTest {
    // a: 100 bytes = 1 position, b: 3000 bytes = 3, c: 1025 bytes = 2; 6 in all.
    private val book = FakeSpine(listOf("a.xhtml" to 100L, "b.xhtml" to 3000L, "c.xhtml" to 1025L))

    @Test
    fun `a place is the reader's position count before it over all positions`() = runTest {
        val shares = ReadiumPositionShares(book)

        assertEquals(0.0, shares.totalProgression("/b.epub", "a.xhtml", 0.0))
        assertEquals(0.0, shares.totalProgression("/b.epub", "a.xhtml", 1.0), "a one-position chapter has only its first position")
        assertEquals(1.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", 0.0))
        assertEquals(2.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", 0.5))
        assertEquals(2.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", 0.2), "the position index rounds up, as the reader's does")
        assertEquals(3.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", 1.0))
        assertEquals(5.0 / 6, shares.totalProgression("/b.epub", "c.xhtml", 1.0))
    }

    @Test
    fun `one position per 1024 bytes rounded up and at least one`() = runTest {
        val shares = ReadiumPositionShares(FakeSpine(listOf("a.xhtml" to 1024L, "b.xhtml" to 1025L, "c.xhtml" to 0L, "d.xhtml" to 1L)))

        // 1 + 2 + 1 + 1 = 5 positions: b starts at 1, c at 3, d at 4.
        assertEquals(1.0 / 5, shares.totalProgression("/b.epub", "b.xhtml", 0.0))
        assertEquals(3.0 / 5, shares.totalProgression("/b.epub", "c.xhtml", 0.0))
        assertEquals(4.0 / 5, shares.totalProgression("/b.epub", "d.xhtml", 0.0))
    }

    @Test
    fun `no answer when the chapter is not in the reading order or the book has no files or the file cannot be read`() = runTest {
        assertNull(ReadiumPositionShares(book).totalProgression("/b.epub", "cover.xhtml", 0.5))
        assertNull(ReadiumPositionShares(FakeSpine(emptyList())).totalProgression("/b.epub", "a.xhtml", 0.5))
        assertNull(ReadiumPositionShares(FakeSpine(emptyList(), fails = true)).totalProgression("/b.epub", "a.xhtml", 0.5))
    }

    @Test
    fun `progression outside zero to one is held inside the chapter`() = runTest {
        val shares = ReadiumPositionShares(book)

        assertEquals(3.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", 3.0))
        assertEquals(1.0 / 6, shares.totalProgression("/b.epub", "b.xhtml", -1.0))
    }
}

package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubPageListReader
import com.retro99.epub.api.EpubPageTarget
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.ReadaloudTiming
import com.retro99.epub.api.ReadaloudTimingReader
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.fakes.FakeBookLengths
import com.retro99.reader.domain.model.BookFileLength
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The book page's length, read from the book's file before the reader ever opened it. */
class ReadBookFileLengthUseCaseTest {

    private class Files(
        val pages: Map<String, Int> = emptyMap(),
        val words: Map<String, Int> = emptyMap(),
        val durations: Map<String, Long> = emptyMap(),
    ) : EpubPageListReader, EpubTextReader, ReadaloudTimingReader {
        override suspend fun readPageList(filePath: String): AppResult<EpubPageList> =
            if (filePath in words || filePath in pages) Ok(EpubPageList(emptyList(),
                List(pages[filePath] ?: 0) { page -> EpubPageTarget("${page + 1}", "c.xhtml", null) }))
            else Err(AppError.NotFoundError(filePath))

        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> =
            words[filePath]?.let { count ->
                // Two chapters, so the count spans chapters; blank lines are not words.
                val half = count / 2
                Ok(listOf(chapter("word ".repeat(half) + "\n\n"), chapter(" word\n".repeat(count - half))))
            } ?: Err(AppError.NotFoundError(filePath))

        override suspend fun readTiming(filePath: String): AppResult<ReadaloudTiming> =
            durations[filePath]?.let { Ok(ReadaloudTiming(emptyList(), emptyMap(), it)) }
                ?: Err(AppError.NotFoundError(filePath))

        private fun chapter(text: String) = EpubChapterText("c.xhtml", null, text, emptyList())
    }

    private fun useCase(files: Files, cached: Map<BookType, String> = emptyMap(), lengths: Map<String, BookLength> = emptyMap()) =
        ReadBookFileLengthUseCase(CachedFiles(cached), files, files, files, FakeBookLengths(lengths))

    @Test
    fun theReadersCountStandsInWithoutTheGutenbergLicence() = runTest {
        // The reader counted 83,000 words, 3,000 of them the licence: 80,000 at 250 a page; the file is not read.
        val length = useCase(Files(words = mapOf("/b.epub" to 1_000)),
            lengths = mapOf("b" to BookLength(words = 83_000, backMatterWords = 3_000)))
            .invoke("b", mapOf(BookType.EBOOK to "/b.epub"))
        assertEquals(BookFileLength(pages = 320, pagesEstimated = true, audioDurationMs = null), length)
    }

    @Test
    fun theReadersPageCountIsShownAsExactAndNotAnEstimate() = runTest {
        val length = useCase(Files(words = mapOf("/b.epub" to 120_000)),
            lengths = mapOf("b" to BookLength(words = 120_000, positions = 357)))
            .invoke("b", mapOf(BookType.EBOOK to "/b.epub"))
        assertEquals(BookFileLength(pages = 357, pagesEstimated = false, audioDurationMs = null), length)
    }

    @Test
    fun theLengthSwitchesFromTheEstimateToTheExactCountWhenTheReaderStoresItWhileObserved() = runTest {
        val lengths = FakeBookLengths(mapOf("b" to BookLength(words = 80_000)))
        val seen = mutableListOf<BookFileLength?>()
        backgroundScope.launch {
            ReadBookFileLengthUseCase(CachedFiles(emptyMap()), Files(), Files(), Files(), lengths)
                .observe("b", mapOf(BookType.EBOOK to "/b.epub")).toList(seen)
        }
        runCurrent()
        lengths.savePositions("b", 314)
        runCurrent()
        assertEquals(listOf<BookFileLength?>(
            BookFileLength(pages = 320, pagesEstimated = true, audioDurationMs = null),
            BookFileLength(pages = 314, pagesEstimated = false, audioDurationMs = null),
        ), seen)
    }

    @Test
    fun recountingTheStoryRefreshesAnOpenEstimateWithoutAnExactPageCount() = runTest {
        val lengths = FakeBookLengths(mapOf("b" to BookLength(words = 80_000)))
        val files = Files()
        val estimates = mutableListOf<Int?>()
        backgroundScope.launch {
            ReadBookFileLengthUseCase(CachedFiles(emptyMap()), files, files, files, lengths)
                .observe("b", mapOf(BookType.EBOOK to "/b.epub"))
                .collect { estimates += it?.pages }
        }
        runCurrent()

        lengths.save("other", BookLength(words = 100_000))
        runCurrent()
        lengths.save("b", BookLength(words = 60_000, backMatterWords = 10_000))
        runCurrent()

        assertEquals(listOf<Int?>(320, 200), estimates)
    }

    @Test
    fun anEbookWithPrintedPagesShowsThatExactCount() = runTest {
        val length = useCase(Files(pages = mapOf("/b.epub" to 312), words = mapOf("/b.epub" to 1000)))
            .invoke("b", mapOf(BookType.EBOOK to "/b.epub"))
        assertEquals(BookFileLength(pages = 312, pagesEstimated = false, audioDurationMs = null), length)
    }

    @Test
    fun anEbookWithoutPrintedPagesShowsAnEstimateFromItsWords() = runTest {
        // 80,000 words at 250 a page.
        val length = useCase(Files(words = mapOf("/b.epub" to 80_000))).invoke("b", mapOf(BookType.EBOOK to "/b.epub"))
        assertEquals(BookFileLength(pages = 320, pagesEstimated = true, audioDurationMs = null), length)
    }

    @Test
    fun aShortBookIsAboutOnePageNotNone() = runTest {
        val length = useCase(Files(words = mapOf("/b.epub" to 40))).invoke("b", mapOf(BookType.EBOOK to "/b.epub"))
        assertEquals(1, length?.pages)
    }

    @Test
    fun aReadAlongGivesItsNarrationTimeAndItsPages() = runTest {
        val length = useCase(Files(words = mapOf("/r.epub" to 500), durations = mapOf("/r.epub" to 3_600_000)))
            .invoke("r", mapOf(BookType.READALOUD to "/r.epub"))
        assertEquals(BookFileLength(pages = 2, pagesEstimated = true, audioDurationMs = 3_600_000), length)
    }

    @Test
    fun aServerBookIsReadFromTheDownloadCache() = runTest {
        val length = useCase(Files(pages = mapOf("/cache/s" to 12)), cached = mapOf(BookType.EBOOK to "/cache/s"))
            .invoke("s", emptyMap())
        assertEquals(12, length?.pages)
    }

    @Test
    fun noFileOrAnUnreadableOneGivesNoLength() = runTest {
        assertNull(useCase(Files()).invoke("x", emptyMap()))
        assertNull(useCase(Files()).invoke("x", mapOf(BookType.EBOOK to "/broken.epub")))
    }

    private class CachedFiles(private val paths: Map<BookType, String>) : ReaderSettingsRepository {
        override suspend fun getCachedMediaPath(bookUuid: String, bookType: BookType): String? = paths[bookType]
        override suspend fun prepareEbook(bookUuid: String, ebookFilePath: String, bookType: BookType): AppResult<String> = error("unused")
        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = error("unused")
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel): CompletableResult = error("unused")
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = error("unused")
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>): CompletableResult = error("unused")
        override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = flowOf(null)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
    }
}

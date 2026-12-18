package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.get
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.books.domain.countWords
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubPageListReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.ReadaloudTimingReader
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.BookFileLength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** The book page's length, read from the book's file; null when it has no readable file here. */
@Factory
class ReadBookFileLengthUseCase(
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
    @Provided private val pageListReader: EpubPageListReader,
    @Provided private val textReader: EpubTextReader,
    @Provided private val timingReader: ReadaloudTimingReader,
    @Provided private val bookLengths: BookLengthsRepository,
) {
    /** [localFiles]: a library book's files on this device; a server book's come from the download cache. */
    suspend operator fun invoke(bookUuid: String, localFiles: Map<BookType, String>): BookFileLength? {
        suspend fun file(type: BookType) = localFiles[type] ?: readerSettingsRepository.getCachedMediaPath(bookUuid, type)
        val readaloud = file(BookType.READALOUD)
        val text = readaloud ?: file(BookType.EBOOK) ?: return null
        val printed = pageListReader.readPageList(text).get()?.pages?.size?.takeIf { it > 0 }
        // The reader's count leaves out a Gutenberg licence. shortcut: before the reader has counted, the
        // whole text is read on each page open, licence and all; store the count at import if big books feel slow.
        val counted = if (printed != null) null else bookLengths.observeAll().first()[bookUuid]?.positions?.takeIf { it > 0 }
        val estimated = if (printed != null || counted != null) null else (storyWords(bookUuid) ?: textReader.readChapters(text).get()
            ?.let { chapters -> withContext(Dispatchers.Default) { chapters.sumOf { countWords(it.text).toLong() } } })
            ?.takeIf { it > 0 }?.let { words -> ((words + WORDS_PER_PAGE / 2) / WORDS_PER_PAGE).toInt().coerceAtLeast(1) }
        val duration = readaloud?.let { timingReader.readTiming(it).get()?.totalDurationMs?.takeIf { ms -> ms > 0 } }
        if (printed == null && counted == null && estimated == null && duration == null) return null
        return BookFileLength(pages = printed ?: counted ?: estimated, pagesEstimated = printed == null && counted == null && estimated != null,
            audioDurationMs = duration)
    }

    /** Refreshes an open book page when either its estimate or its exact count can change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(bookUuid: String, localFiles: Map<BookType, String>): Flow<BookFileLength?> =
        bookLengths.observeAll().map { it[bookUuid] }.distinctUntilChanged().mapLatest { invoke(bookUuid, localFiles) }

    /** The words the reader counted for this copy, without the back matter; null before it counted. */
    private suspend fun storyWords(bookUuid: String): Long? =
        bookLengths.observeAll().first()[bookUuid]?.let { it.words?.minus(it.backMatterWords) }?.takeIf { it > 0 }

    private companion object {
        // The usual printed-page figure; the page labels it "about".
        const val WORDS_PER_PAGE = 250
    }
}

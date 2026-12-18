package com.retro99.reader.domain.usecase

import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.model.DownloadState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

data class DownloadedAudioBook(val book: BookDomainModel, val type: BookType, val paired: Boolean = false)

data class DownloadedAudioLibrary(val books: List<DownloadedAudioBook>, val allSourcesAnswered: Boolean)

@Factory
class ObserveDownloadedAudioBooksUseCase(
    @Provided private val getBooks: GetBooksUseCase,
    @Provided private val settings: ReaderSettingsRepository,
    @Provided private val downloads: BookDownloadManager,
) {
    operator fun invoke(): Flow<DownloadedAudioLibrary> = combine(
        getBooks.observeCopiesAsSourcesLoad().filter { it.localAnswered || it.allAnswered },
        downloads.observeAllDownloads().map { states ->
            states.filterValues { it == DownloadState.Cached }.keys
        }.distinctUntilChanged(),
    ) { load, _ ->
        val books = buildList {
            for (book in load.copies.sortedBy { it.title.lowercase() }) {
                val narrated = cachedPath(book, BookType.READALOUD)
                val audio = cachedPath(book, BookType.AUDIOBOOK)
                val paired = narrated != null && audio != null && audio != narrated
                if (narrated != null) {
                    add(DownloadedAudioBook(book, BookType.READALOUD, paired))
                } else if (cachedPath(book, BookType.EBOOK) != null) {
                    add(DownloadedAudioBook(book, BookType.EBOOK))
                }
                if (audio != null && audio != narrated) add(DownloadedAudioBook(book, BookType.AUDIOBOOK, paired))
            }
        }
        DownloadedAudioLibrary(books, load.allAnswered)
    }

    private suspend fun cachedPath(book: BookDomainModel, type: BookType): String? = when (book) {
        is BookDomainModel.LibraryBook -> book.mediaResources.firstOrNull {
            it.mediaType == type.value && !it.localFileMissing && it.localPath != null &&
                (type != BookType.EBOOK || it.kind == null || it.kind.equals("epub", ignoreCase = true))
        }?.localPath
        is BookDomainModel.StorytellerBook -> {
            val available = when (type) {
                BookType.READALOUD -> book.readaloud != null
                BookType.AUDIOBOOK -> book.audiobook != null
                BookType.EBOOK -> book.ebook?.let { it.kind == null || it.kind.equals("epub", ignoreCase = true) } == true
            }
            if (available) settings.getCachedMediaPath(book.uuid, type) else null
        }
    }
}

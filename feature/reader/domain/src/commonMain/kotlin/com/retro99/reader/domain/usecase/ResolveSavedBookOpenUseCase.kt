package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.getOrElse
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.copyKey
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase.SourcesLoad
import com.retro99.reader.domain.ReaderSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Duration.Companion.seconds

/** How to open a saved item's book on this device. */
sealed interface SavedBookOpenTarget {
    data class Open(val serverId: String, val bookUuid: String, val bookType: BookType) : SavedBookOpenTarget

    /** The book is known here but its file isn't downloaded. */
    data class Download(val serverId: String, val bookUuid: String, val title: String) : SavedBookOpenTarget

    /** No copy of this book on this device's servers. */
    data object Unavailable : SavedBookOpenTarget
}

/** What a saved list shows for a book: its title and cover, when this device knows it. */
data class SavedBookInfo(
    val key: String,
    val title: String,
    val coverUrl: String?,
    /** For the Markdown export's front matter. */
    val isbn: String? = null,
    /** The book's BCP 47 language where the server gave one (server books; null for files on this phone). */
    val language: String? = null,
    /** The book's file on this phone (a library book), whose package names its language when [language] is null. */
    val filePath: String? = null,
)

@Factory
class ResolveSavedBookOpenUseCase(
    @Provided private val getBooksUseCase: GetBooksUseCase,
    @Provided private val readerRepository: ReaderSettingsRepository,
) {
    suspend operator fun invoke(bookKey: String): SavedBookOpenTarget {
        val book = findBook(bookKey) ?: return SavedBookOpenTarget.Unavailable
        // Library books open directly from their device_files path; they aren't in the
        // reader's download cache. Server books, in contrast, use that reader cache.
        val openableType = when (book) {
            is BookDomainModel.LibraryBook -> listOf(BookType.READALOUD, BookType.EBOOK)
                .firstOrNull { type -> book.deviceFilePath(type) != null }
            is BookDomainModel.StorytellerBook -> listOf(BookType.READALOUD, BookType.EBOOK)
                .firstOrNull { type ->
                    runCatching { readerRepository.isEbookCached(book.uuid, type) }.getOrDefault(false)
                }
        }
        return if (openableType != null) {
            SavedBookOpenTarget.Open(book.serverId, book.uuid, openableType)
        } else {
            SavedBookOpenTarget.Download(book.serverId, book.uuid, book.title)
        }
    }

    /** Title and cover of every book this device knows, by copy key. */
    fun observeBookInfo(): Flow<Map<String, SavedBookInfo>> =
        getBooksUseCase(groupLinked = false).map { result ->
            result.getOrElse { emptyList() }.associate { book ->
                val key = book.copyKey().value
                key to SavedBookInfo(
                    key = key, title = book.title, coverUrl = book.coverUrl, isbn = book.isbn,
                    language = (book as? BookDomainModel.StorytellerBook)?.language,
                    filePath = (book as? BookDomainModel.LibraryBook)
                        ?.let { library -> listOf(BookType.EBOOK, BookType.READALOUD).firstNotNullOfOrNull { type -> library.deviceFilePath(type) } },
                )
            }
        }

    /**
     * A copy resolves the moment any source lists it (QA-BUG-2355): a slow server (Audiobookshelf,
     * OPDS, Parrot Cloud on a cold start) must not turn its only copy into Unavailable. Unavailable
     * is said once every source has answered or failed, or at [SOURCE_ANSWER_CAP] for a source
     * that never answers.
     */
    private suspend fun findBook(bookKey: String): BookDomainModel? = withTimeoutOrNull(SOURCE_ANSWER_CAP) {
        fun SourcesLoad.find() = copies.firstOrNull { candidate -> candidate.copyKey().value == bookKey }
        val libraryBookId = CopyKey.parse(bookKey)?.takeIf { it.source == CopySource.Library }?.id
        getBooksUseCase.observeCopiesAsSourcesLoad(libraryBookId)
            .first { load -> load.find() != null || load.allAnswered }
            .find()
    }

    internal companion object {
        /** A cold Parrot Cloud start takes 10 to 20 s and an HTTP timeout is 30 s, so 30 s waits out any server that will answer. */
        val SOURCE_ANSWER_CAP = 30.seconds
    }
}

package com.retro99.reader.domain.usecase

import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.fold
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.reader.domain.audio.chapterPlace
import com.retro99.reader.domain.audio.rememberedChapters
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.progress.RemotePositionStore
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Combined use case that returns a book with its progress information.
 * Provides reactive updates when local progress changes in the database.
 *
 * Combines book fetching with reactive progress observation in a single use case.
 */
@Factory
class ObserveBookWithProgressUseCase(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
    @Provided private val positionLocalSource: ServerPositionLocalSource,
    @Provided private val remotePositionStore: RemotePositionStore,
    @Provided private val getReadingProgressWithConflictUseCase: GetReadingProgressWithConflictUseCase,
    @Provided private val bookLengthsRepository: BookLengthsRepository,
    @Provided private val preferences: com.retro99.preferences.api.Preferences,
) {
    /**
     * Observes a book with its progress information.
     * The flow emits whenever the local progress changes.
     *
     * @param serverId The ID of the server
     * @param bookUuid The UUID of the book
     * @return Flow of book with progress, or error if book not found
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    operator fun invoke(serverId: String, bookUuid: String): Flow<AppResult<BookWithProgressDomainModel>> {
        return flow {
            val booksRepository = repositoryProvider.getBooksRepository(serverId)
            if (booksRepository == null) {
                emit(Err(AppError.NotFoundError("Server not found: $serverId")))
                return@flow
            }

            // Combine book data flow with position observation
            booksRepository.getBook(bookUuid).flatMapLatest { bookResult ->
                bookResult.fold(
                    success = { serverBook ->
                        // The copy's counted length rides with its progress, for "finished".
                        // Only this copy's: another book's count must not refresh this page's remote position.
                        val length = bookLengthsRepository.observeAll().map { lengths -> lengths[bookUuid] }.distinctUntilChanged()
                        combine(positionLocalSource.observeAllPositions(), length) { positions, counted ->
                            // For your library the uuid is the book id, which keys its position.
                            val localPosition = positions.firstOrNull { position ->
                                position.bookUuid == bookUuid
                            }
                            buildBookWithProgress(serverId, bookUuid, serverBook, localPosition, counted)
                        }
                    },
                    failure = { error ->
                        flowOf(Err(error))
                    }
                )
            }.collect { result ->
                emit(result)
            }
        }
    }

    private suspend fun buildBookWithProgress(
        serverId: String,
        bookUuid: String,
        serverBook: ServerBook,
        localPosition: ServerPosition?,
        length: BookLength?,
    ): AppResult<BookWithProgressDomainModel> {
        // Refresh the shared remote position store (once per emission) and read the remote
        // position back from it: the same value the library list shows for this book.
        remotePositionStore.refresh(serverId = serverId, bookUuid = bookUuid)
        val remotePosition = remotePositionStore.get(bookUuid)?.takeIf { remote ->
            getReadingProgressWithConflictUseCase.isOtherDevicePlace(serverId, bookUuid, localPosition, remote)
        }
        val progressInfo = readerSettingsRepository.progressInfo(
            serverBook = serverBook,
            localPosition = localPosition,
            remotePosition = remotePosition,
            bookUuid = bookUuid,
            withDetails = true,
        )?.copy(length = length)?.withChapterPlace(serverId, bookUuid)

        return Ok(
            BookWithProgressDomainModel(
                book = serverBook.toBookDomainModel(),
                progressInfo = progressInfo,
            )
        )
    }

    /**
     * An audiobook's saved place counts files; the page says chapters (QA-BUG-0425). The chapters the player kept
     * give the place in them. Without any, one file is no "Chapter 1 of 1": the page shows the percent alone.
     */
    private suspend fun BookProgressInfoDomainModel.withChapterPlace(serverId: String, bookUuid: String): BookProgressInfoDomainModel {
        val time = bookTimeMs ?: return this
        chapterPlace(rememberedChapters(preferences, serverId, bookUuid), time)?.let { (index, count) ->
            return copy(chapterIndex = index, totalChapters = count)
        }
        return if ((totalChapters ?: 0) <= 1) copy(chapterIndex = null, totalChapters = null) else this
    }
}

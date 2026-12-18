package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMarksRepository
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerPositionLocalSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Instant

/**
 * Use case for observing the currently reading book reactively.
 *
 * A book from your library counts only while the library still lists it, so deleting it
 * (or it leaving the library any other way) hides the continue-reading card.
 *
 * When no current book is saved and the reader did not clear it on purpose (an Android backup
 * restore leaves the setting out, QA-BUG-0103), the library book with the newest reading
 * position stands in.
 *
 * The progress comes from the book's newest saved reading position: the reader saves the
 * target itself only once a session, so its own progress is that of the first minute.
 *
 * A book of a server that was removed is treated like a deleted one; a server that is only signed out keeps its card.
 *
 * A book [BookFinish] calls finished (its hand mark, its position's time and its stored length,
 * as the library decides) is not offered: the most recently read unfinished library book stands
 * in, or none. Every Continue surface (card, bubble, widgets) reads this.
 */
@Factory
class ObserveCurrentlyReadingUseCase(
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val positionLocalSource: ServerPositionLocalSource,
    @Provided private val finishMarks: BookFinishMarksRepository,
    @Provided private val bookLengths: BookLengthsRepository,
    @Provided private val servers: ServerRegistry,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<CurrentlyReadingDomainModel?> =
        combine(
            readerSettingsRepository.observeCurrentlyReading(),
            readerSettingsRepository.observeCurrentlyReadingCleared(),
        ) { reading, cleared -> reading to cleared }
            .flatMapLatest { (reading, cleared) ->
                when {
                    reading == null && !cleared -> observeLastReadLibraryBook()
                    reading == null -> flowOf(null)
                    else -> {
                        val saved = if (reading.serverId != LOCAL_SERVER_ID) observeServerRegistered(reading) else observeStillInLibrary(reading)
                        saved.combine(observeFinish()) { book, finish -> book to (book != null && finish.isFinished(book.bookUuid, book.totalProgression)) }
                            .distinctUntilChanged()
                            .flatMapLatest { (book, finished) -> if (finished) observeLastReadLibraryBook() else flowOf(book) }
                    }
                }
            }
            .flatMapLatest { reading -> reading?.let(::withNewestProgress) ?: flowOf(null) }
            .combine(bookLengths.observeAll()) { reading, lengths -> reading?.copy(length = lengths[reading.bookUuid]) }
            .distinctUntilChanged()

    /** What [BookFinish.isFinished] needs per book, as the library reads it. */
    private class FinishInputs(
        val positions: Map<String, ServerPosition>,
        val marks: Map<String, com.retro99.books.domain.BookFinishMark>,
        val lengths: Map<String, com.retro99.books.domain.BookLength>,
    ) {
        /** [savedProgression]: used when this device has no position for the book, as [withNewestProgress] does. */
        fun isFinished(bookUuid: String, savedProgression: Double?): Boolean {
            val position = positions[bookUuid]
            return BookFinish.isFinished(
                position?.totalProgression ?: savedProgression,
                marks[bookUuid],
                position?.let { BookFinish.positionMillis(it.observedAt, it.timestamp, it.updatedAt) },
                lengths[bookUuid],
            )
        }
    }

    private fun observeFinish(): Flow<FinishInputs> =
        combine(positionLocalSource.observeAllPositions(), finishMarks.observeAll(), bookLengths.observeAll()) { positions, marks, lengths ->
            FinishInputs(positions.associateBy { it.bookUuid }, marks, lengths)
        }

    private fun withNewestProgress(reading: CurrentlyReadingDomainModel): Flow<CurrentlyReadingDomainModel> =
        positionLocalSource.observePosition(reading.bookUuid).map { position ->
            position?.totalProgression?.let { reading.copy(totalProgression = it) } ?: reading
        }

    // Registered is enough: a signed-out, offline or expired server keeps its card; only a removed one drops it.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeServerRegistered(reading: CurrentlyReadingDomainModel): Flow<CurrentlyReadingDomainModel?> =
        servers.observeAllServers().map { all -> all.any { it.id == reading.serverId } }.distinctUntilChanged()
            .flatMapLatest { registered -> if (registered) flowOf(reading) else observeLastReadLibraryBook() }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeStillInLibrary(reading: CurrentlyReadingDomainModel): Flow<CurrentlyReadingDomainModel?> =
        repositoryProvider.observeBooksRepositories().flatMapLatest { repositories ->
            val library = repositories.firstOrNull { it.serverId == LOCAL_SERVER_ID }
                ?: return@flatMapLatest flowOf(reading)
            library.getBook(reading.bookUuid).map { book ->
                reading.takeUnless { book.getError() is AppError.NotFoundError }
            }
        }

    // Library books and books of servers that answer from a cache on this device (Dropbox). A server that
    // needs the network to answer stays out; the cache-backed ones start empty so a slow sync never holds the card.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLastReadLibraryBook(): Flow<CurrentlyReadingDomainModel?> =
        repositoryProvider.observeBooksRepositories().flatMapLatest { repositories ->
            val shelves = repositories.filter { it.serverId == LOCAL_SERVER_ID || it.answersFromCache }
            if (shelves.none { it.serverId == LOCAL_SERVER_ID }) return@flatMapLatest flowOf(null)
            val books = combine(shelves.map { shelf ->
                val listed = shelf.getBooks().map { it.get().orEmpty() }
                if (shelf.serverId == LOCAL_SERVER_ID) listed else listed.onStart { emit(emptyList()) }
            }) { lists -> lists.flatMap { it } }
            combine(books, positionLocalSource.observeAllPositions(), observeFinish()) { all, positions, finish ->
                val byUuid = all.associateBy { it.uuid }
                positions
                    .filter { it.bookUuid in byUuid && !finish.isFinished(it.bookUuid, it.totalProgression) }
                    .mapNotNull { position -> position.readAtMillis()?.let { position to it } }
                    .maxByOrNull { it.second }
                    ?.let { (position, _) -> byUuid.getValue(position.bookUuid).toCurrentlyReading(position) }
            }
        }

    private fun ServerPosition.readAtMillis(): Long? =
        timestamp ?: updatedAt?.let { Instant.parseOrNull(it)?.toEpochMilliseconds() }

    private fun ServerBook.toCurrentlyReading(position: ServerPosition) = CurrentlyReadingDomainModel(
        serverId = serverId,
        bookUuid = uuid,
        bookType = when {
            hasReadaloud -> BookType.READALOUD
            hasEbook -> BookType.EBOOK
            else -> BookType.AUDIOBOOK
        },
        bookTitle = title,
        coverUrl = coverUrl,
        totalProgression = position.totalProgression,
    )
}

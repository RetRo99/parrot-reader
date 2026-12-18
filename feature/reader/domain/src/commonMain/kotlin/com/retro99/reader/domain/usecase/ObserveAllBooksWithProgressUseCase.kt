package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.AppResult
import com.retro99.base.result.AppError
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.books.domain.model.SeriesSourceFailure
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.copyKey
import com.retro99.books.domain.model.links.groupLinkedBooks
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.reader.domain.BookDownloadManager
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.DownloadKey
import com.retro99.reader.domain.model.DownloadState
import com.retro99.reader.domain.progress.RemotePositionStore
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.catch
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Instant

data class BooksProgressSnapshot(
    val books: List<BookWithProgressDomainModel>,
    val failures: List<SeriesSourceFailure>,
)

/**
 * Combined use case that observes all books with their progress information.
 * 
 * Combines book fetching from all servers with reactive progress observation.
 * Returns a list of [BookWithProgressDomainModel] that updates when:
 * - Books are added/removed from servers
 * - Local reading progress changes
 * - Books are linked or unlinked
 *
 * The copies of a linked book are one entry: its primary copy, with that copy's progress,
 * carrying the other copies as `linkedCopies`.
 *
 * Remote progress comes from the shared [RemotePositionStore], the same value book details
 * and the continue-reading card read, so no surface can show a staler number than another.
 * A remote position the user already turned down is hidden, as on book details.
 */
@Factory
class ObserveAllBooksWithProgressUseCase(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
    @Provided private val positionLocalSource: ServerPositionLocalSource,
    @Provided private val bookLinksRepository: BookLinksRepository,
    @Provided private val remotePositionStore: RemotePositionStore,
    @Provided private val getReadingProgressWithConflictUseCase: GetReadingProgressWithConflictUseCase,
    @Provided private val bookDownloadManager: BookDownloadManager,
    @Provided private val bookLengthsRepository: BookLengthsRepository,
) {
    private val lastKnownBooks = mutableMapOf<String, List<ServerBook>>()
    /**
     * Observes all books with their progress information.
     *
     * @return Flow of books with progress, sorted by title
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    operator fun invoke(groupLinked: Boolean = true): Flow<AppResult<List<BookWithProgressDomainModel>>> =
        observeSnapshot(groupLinked).map { Ok(it.books) }

    fun observeSnapshot(groupLinked: Boolean = true): Flow<BooksProgressSnapshot> {
        return repositoryProvider.observeBooksRepositories()
            .flatMapLatest { repositories ->
                val bookFlows = repositories.map { repo ->
                    repo.getBooks().catch { emit(Err(AppError.UnknownError(it))) }
                }

                if (bookFlows.isEmpty()) {
                    flowOf(BooksProgressSnapshot(emptyList(), emptyList()))
                } else {
                    // Combine all book flows with position observation and the shared remote
                    // progress store
                    combine(
                        combine(bookFlows) { results ->
                            val failures = mutableListOf<SeriesSourceFailure>()
                            results.forEachIndexed { index, result ->
                                result.onFailure { failures += SeriesSourceFailure(repositories[index].serverId, it) }
                            }
                            val books = results.flatMapIndexed { index, result ->
                                val serverId = repositories[index].serverId
                                val keepLastKnown = !groupLinked && serverId != LOCAL_SERVER_ID && serverId != PARROT_CLOUD_SERVER_ID
                                if (keepLastKnown) result.onSuccess { lastKnownBooks[serverId] = it }
                                result.getOrElse { if (keepLastKnown) lastKnownBooks[serverId].orEmpty() else emptyList() }
                            }
                            books to failures.toList()
                        },
                        positionLocalSource.observeAllPositions(),
                        remotePositionStore.observe(),
                        // Each copy's counted length rides with its progress, for "finished" on every screen.
                        bookLinksRepository.observeLinks().combine(bookLengthsRepository.observeAll()) { links, lengths -> links to lengths },
                        // A finished or deleted download changes what is on this phone; nothing else re-emits then.
                        observeCurrentlyReading().combine(observeCachedDownloads()) { reading, _ -> reading },
                    ) { books, localPositions, remotePositions, (links, lengths), currentlyReading ->
                        BooksProgressSnapshot(
                            buildBooksWithProgress(books.first, localPositions, remotePositions, if (groupLinked) links else emptyList(), currentlyReading, lengths)
                                .getOrElse { emptyList() },
                            books.second,
                        )
                    }
                }
            }
    }

    /**
     * Fetches remote progress for all books.
     * Should be called once when the book list is loaded or refreshed.
     * Triggers a re-emission of the flow after fetching.
     */
    suspend fun fetchRemoteProgress(books: List<BookWithProgressDomainModel>) {
        if (books.isEmpty()) return

        coroutineScope {
            books.map { bookWithProgress ->
                async {
                    val book = bookWithProgress.book
                    remotePositionStore.refresh(serverId = book.serverId, bookUuid = book.uuid)
                }
            }.awaitAll()
        }
    }

    /**
     * Clears the shared remote progress store.
     */
    fun clearCache() {
        remotePositionStore.clear()
    }

    private fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> =
        readerSettingsRepository.observeCurrentlyReading()
            .onStart { emit(readerSettingsRepository.getCurrentlyReading()) }
            .distinctUntilChanged()

    private fun observeCachedDownloads(): Flow<Set<DownloadKey>> =
        bookDownloadManager.observeAllDownloads()
            .map { downloads -> downloads.filterValues { it == DownloadState.Cached }.keys }
            .distinctUntilChanged()

    private suspend fun buildBooksWithProgress(
        books: List<ServerBook>,
        localPositions: List<ServerPosition>,
        remotePositions: Map<String, ServerPosition>,
        links: List<BookLink>,
        currentlyReading: CurrentlyReadingDomainModel?,
        lengths: Map<String, BookLength>,
    ): AppResult<List<BookWithProgressDomainModel>> {
        // Every book's position is keyed by its uuid; for your library that is the book id.
        val localPositionMap = localPositions.associateBy { position -> position.bookUuid }

        val booksWithProgress = books.map { serverBook ->
            val bookUuid = serverBook.uuid
            val remotePosition = remotePositions[bookUuid]?.takeIf { remote ->
                getReadingProgressWithConflictUseCase.isOtherDevicePlace(
                    serverBook.serverId, bookUuid, localPositionMap[bookUuid], remote,
                )
            }

            val progressInfo = readerSettingsRepository.progressInfo(
                serverBook = serverBook,
                localPosition = localPositionMap[bookUuid],
                remotePosition = remotePosition,
            )?.copy(length = lengths[bookUuid])

            BookWithProgressDomainModel(
                book = serverBook.toBookDomainModel(),
                progressInfo = progressInfo,
                lastOpenedMillis = serverBook.toBookDomainModel().lastOpenedMillis(localPositionMap[bookUuid]),
                currentlyReading = serverBook.serverId == currentlyReading?.serverId && serverBook.uuid == currentlyReading.bookUuid,
            )
        }

        val grouped = groupLinkedCopies(
            entries = booksWithProgress,
            links = links,
            localPositions = localPositionMap,
            currentlyReading = currentlyReading,
        )
        return Ok(grouped.sortedBy { book -> book.book.title.lowercase() })
    }

    /** One entry per linked book: its primary copy, keeping that copy's progress. */
    private fun groupLinkedCopies(
        entries: List<BookWithProgressDomainModel>,
        links: List<BookLink>,
        localPositions: Map<String, ServerPosition>,
        currentlyReading: CurrentlyReadingDomainModel?,
    ): List<BookWithProgressDomainModel> {
        if (links.isEmpty()) return entries
        val progressByBook = entries.associate { entry ->
            (entry.book.serverId to entry.book.uuid) to entry.progressInfo
        }
        val lastOpened = entries.mapNotNull { entry ->
            val openedAt = entry.book.lastOpenedMillis(localPositions[entry.book.uuid])
                ?: return@mapNotNull null
            entry.book.copyKey() to openedAt
        }.toMap()
        val reading = entries.firstOrNull { entry ->
            entry.book.serverId == currentlyReading?.serverId &&
                entry.book.uuid == currentlyReading.bookUuid
        }?.book?.copyKey()
        val downloaded = entries
            .filter { entry -> entry.progressInfo?.hasAnyCached == true }
            .mapTo(mutableSetOf()) { entry -> entry.book.copyKey() }
        return groupLinkedBooks(
            books = entries.map { entry -> entry.book },
            links = links,
            lastOpened = lastOpened,
            currentlyReading = reading,
            downloaded = downloaded,
        ).map { book ->
            BookWithProgressDomainModel(
                book = book,
                progressInfo = progressByBook[book.serverId to book.uuid],
                copyProgress = (listOf(book.serverId to book.uuid) + book.linkedCopies.map { it.serverId to it.uuid })
                    .associateWith { progressByBook[it] },
            )
        }
    }
}

/**
 * A book's progress: null when it has no saved place here or elsewhere and no copy on this
 * device. [withDetails] adds the shown place's chapter and time and the other device's
 * reading, which the book page shows and the library list does not.
 */
internal suspend fun ReaderSettingsRepository.progressInfo(
    serverBook: ServerBook,
    localPosition: ServerPosition?,
    remotePosition: ServerPosition?,
    bookUuid: String = serverBook.uuid,
    withDetails: Boolean = false,
): BookProgressInfoDomainModel? {
    val remoteProgression = remotePosition?.totalProgression
    // Library books are "cached" when they have a device copy; never ask the reader cache about them (I6).
    val cached = if (serverBook.isLocal) serverBook.deviceCopies() else cachedTypes(bookUuid)
    val localProgression = localPosition?.totalProgression
    // A saved position at 0 still means the book was opened (BookFinish.state's "opened").
    val hasLocalProgress = localProgression != null
    val hasRemoteProgress = remoteProgression != null && remoteProgression > 0.0
    if (!hasLocalProgress && !hasRemoteProgress && cached.isEmpty()) return null
    val shown = (if (localProgression != null) localPosition else remotePosition).takeIf { withDetails }
    return BookProgressInfoDomainModel(
        bookUuid = bookUuid,
        localProgression = localProgression,
        remoteProgression = remoteProgression,
        isEbookCached = BookType.EBOOK in cached,
        isAudiobookCached = BookType.AUDIOBOOK in cached,
        isReadaloudCached = BookType.READALOUD in cached,
        chapterIndex = shown?.chapterIndex,
        totalChapters = shown?.totalChapters,
        totalDurationMs = shown?.totalDurationMs,
        bookTimeMs = shown?.bookTimeMs,
        remoteObservedAt = if (withDetails) remotePosition?.observedAt ?: remotePosition?.updatedAt else null,
        remoteDeviceName = if (withDetails) remotePosition?.deviceName else null,
        positionAtMillis = shownPositionMillis(localPosition, remotePosition),
    )
}

/** Media types a library book has on this device, from its device files (I6). */
internal fun ServerBook.deviceCopies(): Set<BookType> = mediaResources
    .filter { resource -> resource.localPath != null }
    .mapNotNull { resource -> BookType.entries.firstOrNull { type -> type.value == resource.mediaType } }
    .toSet()

/** Media types of a server book that are in the reader cache. */
internal suspend fun ReaderSettingsRepository.cachedTypes(bookUuid: String): Set<BookType> =
    BookType.entries.filterTo(mutableSetOf()) { type -> isEbookCached(bookUuid, type) }

/** When the reading of the position a book shows happened: the local one, else the other device's. */
internal fun shownPositionMillis(local: ServerPosition?, remote: ServerPosition?): Long? =
    (if (local?.totalProgression != null) local else remote)
        ?.let { BookFinish.positionMillis(it.observedAt, it.timestamp, it.updatedAt) }

/** When a copy was last opened on this device: its saved position, or the library's record. */
internal fun BookDomainModel.lastOpenedMillis(position: ServerPosition?): Long? {
    val positionMillis = position?.timestamp
        ?: position?.updatedAt?.let { value -> Instant.parseOrNull(value)?.toEpochMilliseconds() }
    val libraryMillis = (this as? BookDomainModel.LibraryBook)?.lastOpenedAt
        ?.let { value -> Instant.parseOrNull(value)?.toEpochMilliseconds() }
    return listOfNotNull(positionMillis, libraryMillis).maxOrNull()
}

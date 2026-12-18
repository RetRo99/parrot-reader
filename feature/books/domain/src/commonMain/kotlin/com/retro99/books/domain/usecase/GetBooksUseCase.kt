package com.retro99.books.domain.usecase

import co.touchlab.kermit.Logger
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.getError
import com.github.michaelbull.result.map as resultMap
import com.retro99.base.result.AppResult
import com.retro99.base.result.AppError
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.copyKey
import com.retro99.books.domain.model.links.groupLinkedBooks
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.server.api.AuthenticatedRepositoryProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map as flowMap
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Use case for getting all books from all authenticated servers.
 * Local books are included via LocalBooksRepository (Local server type).
 * Automatically updates when servers are added/removed or auth state changes.
 */
@Factory
class GetBooksUseCase(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val bookLinksRepository: BookLinksRepository,
) {
    private val logger = Logger.withTag("čič")

    data class CatalogueSnapshot(
        val books: List<BookDomainModel>,
        val failures: Map<String, AppError> = emptyMap(),
    )

    /** Ungrouped catalogue for linking: a failed source is not an empty source. */
    fun observeCatalogue(): Flow<CatalogueSnapshot> = flow {
        val lastKnown = mutableMapOf<String, List<BookDomainModel>>()
        emitAll(repositoryProvider.observeBooksRepositories().flatMapLatest { repositories ->
            lastKnown.keys.retainAll(repositories.map { it.serverId }.toSet())
            val flows = repositories.map { repository ->
                repository.getBooks().flowMap { result ->
                    val error = result.getError()
                    val books = if (error == null) {
                        result.getOrElse { emptyList() }.map { it.toBookDomainModel() }
                            .also { lastKnown[repository.serverId] = it }
                    } else lastKnown[repository.serverId].orEmpty()
                    CatalogueSnapshot(books, error?.let { mapOf(repository.serverId to it) }.orEmpty())
                }
            }
            if (flows.isEmpty()) flowOf(CatalogueSnapshot(emptyList())) else combine(flows) { snapshots ->
                CatalogueSnapshot(
                    books = snapshots.flatMap { it.books }.sortedBy { it.title.lowercase() },
                    failures = snapshots.flatMap { it.failures.entries }.associate { it.toPair() },
                )
            }
        })
    }

    /**
     * @param groupLinked when true, the copies of a linked book are listed as one book: its
     * primary copy, carrying the others as `linkedCopies`. Pass false to get every copy.
     */
    operator fun invoke(groupLinked: Boolean = true): Flow<AppResult<List<BookDomainModel>>> {
        val books = observeAllCopies()
        if (!groupLinked) return books
        return combine(books, bookLinksRepository.observeLinks()) { result, links ->
            result.resultMap { copies ->
                groupLinkedBooks(
                    books = copies,
                    links = links,
                    lastOpened = copies.libraryLastOpened(),
                )
            }
        }
    }

    /** Copies known so far; [allAnswered] is true once every source has answered at least once (an error counts as an answer). */
    data class SourcesLoad(
        val copies: List<BookDomainModel>,
        val allAnswered: Boolean,
        val localAnswered: Boolean = false,
    )

    private companion object {
        val NO_SOURCES_GRACE = 2.seconds
    }

    /**
     * Every copy known so far, re-emitted as each source answers: one slow or unreachable
     * server does not hold back the books on this phone (QA-BUG-2355). A source that has not
     * answered yet counts as empty, so this is for lookups, not for showing a finished list.
     * An empty source list can be the placeholder before the servers load, so it counts as
     * "no sources" only after [NO_SOURCES_GRACE] without a real list replacing it.
     * For a known library copy, the direct lookup waits for Parrot Cloud session restoration
     * before declaring the copy absent.
     */
    fun observeCopiesAsSourcesLoad(libraryBookId: String? = null): Flow<SourcesLoad> =
        repositoryProvider.observeBooksRepositories().flatMapLatest { repositories ->
            if (repositories.isEmpty()) flow {
                emit(SourcesLoad(emptyList(), allAnswered = false))
                delay(NO_SOURCES_GRACE)
                emit(SourcesLoad(emptyList(), allAnswered = true))
            } else combine(
                repositories.map { repo ->
                    val books = if (libraryBookId != null && repo.serverId == LOCAL_SERVER_ID) {
                        repo.getBook(libraryBookId).flowMap { result -> result.resultMap { listOf(it) } }
                    } else {
                        repo.getBooks()
                    }
                    books.flowMap { result -> SourcesLoad(result.getOrElse { emptyList() }.map { it.toBookDomainModel() }, true, repo.serverId == LOCAL_SERVER_ID) }
                        .catch { emit(SourcesLoad(emptyList(), true, repo.serverId == LOCAL_SERVER_ID)) }
                        .onStart { emit(SourcesLoad(emptyList(), false)) }
                },
            ) { loads -> SourcesLoad(loads.flatMap { it.copies }, loads.all { it.allAnswered }, loads.any { it.localAnswered }) }
        }

    private fun observeAllCopies(): Flow<AppResult<List<BookDomainModel>>> {
        return repositoryProvider.observeBooksRepositories()
            .onEach { repositories ->
                logger.d { "Received ${repositories.size} repositories" }
            }
            .flatMapLatest { repositories ->
                val flows = repositories.map { repo ->
                    logger.d { "Getting books from repo: ${repo.serverId}" }
                    repo.getBooks().onEach { result ->
                        logger.d { "Repo ${repo.serverId} books result: $result" }
                    }.mapToFlow { books ->
                        logger.d { "Repo ${repo.serverId} returned ${books.size} books" }
                        books
                    }
                }

                if (flows.isEmpty()) {
                    logger.d { "No repositories, returning empty list" }
                    flowOf(Ok(emptyList()))
                } else {
                    combine(flows) { results ->
                        val aggregatedBooks = results
                            .flatMap { result -> result.getOrElse { emptyList() } }
                            .map { book -> book.toBookDomainModel() }
                            .sortedBy { book -> book.title.lowercase() }
                        logger.d {
                            "Combined ${aggregatedBooks.size} total books from ${results.size} sources"
                        }
                        Ok(aggregatedBooks)
                    }
                }
            }
    }

    private fun List<BookDomainModel>.libraryLastOpened(): Map<CopyKey, Long> =
        filterIsInstance<BookDomainModel.LibraryBook>().mapNotNull { book ->
            val openedAt = book.lastOpenedAt?.let { value -> Instant.parseOrNull(value) }
                ?: return@mapNotNull null
            book.copyKey() to openedAt.toEpochMilliseconds()
        }.toMap()

    private fun <T, R> Flow<AppResult<T>>.mapToFlow(
        transform: (T) -> R,
    ): Flow<AppResult<R>> = this.flowMap { result: AppResult<T> ->
        result.resultMap { value: T -> transform(value) }
    }
}

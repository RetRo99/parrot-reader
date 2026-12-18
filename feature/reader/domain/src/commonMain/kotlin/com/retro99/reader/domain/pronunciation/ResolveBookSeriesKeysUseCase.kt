package com.retro99.reader.domain.pronunciation

import com.github.michaelbull.result.get
import com.retro99.books.domain.model.seriesBrowseKey
import com.retro99.server.api.AuthenticatedRepositoryProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** The series keys of a book (the Library's own, by series name); empty for no series, null when the library cannot say. */
@Factory
class ResolveBookSeriesKeysUseCase(@Provided private val repositories: AuthenticatedRepositoryProvider) {
    suspend operator fun invoke(serverId: String, bookUuid: String): List<String>? =
        runCatching {
            withTimeoutOrNull(SERIES_WAIT_MS) {
                repositories.getBooksRepository(serverId)?.getBook(bookUuid)?.first()?.get()
                    ?.series?.map { series -> seriesBrowseKey(series.name) }?.distinct()
            }
        }.getOrNull()

    private companion object {
        const val SERIES_WAIT_MS = 4_000L
    }
}

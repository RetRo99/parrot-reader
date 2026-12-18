package com.retro99.server.implementation

import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.BooksRepositoryFactory
import com.retro99.server.api.ReaderRepositoryFactory
import com.retro99.server.api.SeriesRepositoryFactory
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.getCapabilities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single

@Single(binds = [AuthenticatedRepositoryProvider::class])
class AuthenticatedRepositoryProviderImpl(
    private val serverRegistry: ServerRegistry,
    private val booksRepositoryFactory: BooksRepositoryFactory,
    private val readerRepositoryFactory: ReaderRepositoryFactory,
    private val seriesRepositoryFactory: SeriesRepositoryFactory,
    private val bookOverrides: BookOverridesDatabase,
) : AuthenticatedRepositoryProvider {

    private val detailsSaved = MutableStateFlow(0)

    private fun booksRepository(server: ServerConfig): ServerBooksRepository =
        OverriddenBooksRepository(booksRepositoryFactory.create(server), bookOverrides, detailsSaved, server.type)

    override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> {
        return serverRegistry.observeAuthenticatedServers()
            .map { servers ->
                servers.filter { it.type.getCapabilities().contributesToLibrary }.map(::booksRepository)
            }
    }

    override suspend fun getBooksRepositories(): List<ServerBooksRepository> {
        val servers = serverRegistry.getAuthenticatedServers()
        return servers.filter { it.type.getCapabilities().contributesToLibrary }.map(::booksRepository)
    }

    override suspend fun getBooksRepository(serverId: String): ServerBooksRepository? =
        getOriginalBooksRepository(serverId)?.let {
            OverriddenBooksRepository(it, bookOverrides, detailsSaved, serverRegistry.getServer(serverId)?.type)
        }

    override suspend fun getOriginalBooksRepository(serverId: String): ServerBooksRepository? {
        if (!serverRegistry.isAuthenticated(serverId)) {
            return null
        }
        val server = serverRegistry.getServer(serverId) ?: return null
        if (!server.type.getCapabilities().contributesToLibrary) return null
        return booksRepositoryFactory.create(server)
    }

    override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? {
        if (!serverRegistry.isAuthenticated(serverId)) {
            return null
        }
        val server = serverRegistry.getServer(serverId) ?: return null
        if (!server.type.getCapabilities().supportsReaderRepository) return null
        return readerRepositoryFactory.create(server)
    }

    // ==================== Series Repositories ====================

    override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> {
        return serverRegistry.observeAuthenticatedServers()
            .map { servers ->
                servers.filter { server -> server.type.getCapabilities().supportsSeries }
                    .map { server -> seriesRepositoryFactory.create(server) }
            }
    }

    override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> {
        val servers = serverRegistry.getAuthenticatedServers()
        return servers.filter { server -> server.type.getCapabilities().supportsSeries }
            .map { server -> seriesRepositoryFactory.create(server) }
    }
}

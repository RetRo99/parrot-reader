package com.retro99.server.dropbox

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerBooksRepositoryFactory
import com.retro99.server.api.ServerConfig
import com.retro99.base.server.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Single

/** The shelf of one Dropbox server: the cache first (so it works offline), then what Dropbox says now. */
class DropboxBooksRepository(
    override val serverId: String,
    private val library: suspend () -> DropboxLibrary?,
) : ServerBooksRepository {
    override val answersFromCache = true

    constructor(library: DropboxLibrary) : this(library.serverId, { library })

    // Live: the flow stays open and reads the shelf again on every cache write, so a scan or a download
    // shows at once. (It used to answer once, so only a cold start showed what a scan found.)
    override fun getBooks(): Flow<AppResult<List<ServerBook>>> = channelFlow {
        val lib = library()
        if (lib == null) {
            send(Ok(emptyList()))
            return@channelFlow
        }
        val cached = lib.books()
        launch {
            val result = lib.sync()
            when (result) {
                DropboxSyncResult.Synced -> send(Ok(lib.books()))
                is DropboxSyncResult.Failed -> if (cached.isEmpty()) {
                    send(Err(AppError.NetworkError(result.error, isConnectivity = result.error is DropboxException.Network)))
                }
                else -> if (cached.isEmpty()) send(Ok(emptyList()))
            }
            // The shelf is shown: now the covers, apart from everything the reader does.
            if (result == DropboxSyncResult.Synced || result == DropboxSyncResult.Fresh) {
                try {
                    lib.enrichCovers()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        var sent = false
        lib.changes.collect {
            val books = lib.books()
            if (books.isNotEmpty() || sent) {
                sent = true
                send(Ok(books))
            }
        }
    }.distinctUntilChanged()

    override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow {
        val lib = library()
        if (lib == null) emit(Err(AppError.NotFoundError("Book not found"))) else emitAll(lib.changes.map {
            val book = lib.books().firstOrNull { it.uuid == uuid }
            if (book != null) Ok(book) else Err(AppError.NotFoundError("Book not found"))
        })
    }.distinctUntilChanged()

    override suspend fun saveBook(book: ServerBook): CompletableResult =
        Err(AppError.UnknownError(UnsupportedOperationException("Dropbox is read-only")))

    override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> =
        Ok(library()?.books().orEmpty().filter { it.title.contains(query, ignoreCase = true) })
}

@Single(binds = [ServerBooksRepositoryFactory::class])
class DropboxBooksRepositoryFactory(
    @Provided private val libraries: DropboxLibraries,
) : ServerBooksRepositoryFactory {
    override val serverType: ServerType = ServerType.Dropbox

    override fun create(serverConfig: ServerConfig): ServerBooksRepository {
        require(serverConfig.type == ServerType.Dropbox) { "DropboxBooksRepositoryFactory only creates Dropbox repositories" }
        return DropboxBooksRepository(serverConfig.id) { libraries.library(serverConfig.id) }
    }
}

package com.retro99.server.dropbox

import com.retro99.base.server.ServerType
import com.retro99.database.api.books.PositionDatabase
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerReaderRepositoryFactory
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Dropbox keeps no reading place of its own: positions live on this device and follow the person through Parrot Cloud. */
@Single(binds = [ServerReaderRepositoryFactory::class])
class DropboxReaderRepositoryFactory(
    @Provided private val localSource: ServerPositionLocalSource,
    @Provided private val positionDatabase: PositionDatabase,
) : ServerReaderRepositoryFactory {
    override val serverType: ServerType = ServerType.Dropbox

    override fun create(serverConfig: ServerConfig): ServerReaderRepository {
        require(serverConfig.type == ServerType.Dropbox) { "DropboxReaderRepositoryFactory only creates Dropbox repositories" }
        return DropboxReaderRepository(serverConfig.id, localSource, positionDatabase)
    }
}

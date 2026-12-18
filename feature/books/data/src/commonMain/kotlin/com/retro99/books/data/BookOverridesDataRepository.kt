package com.retro99.books.data

import com.retro99.books.domain.BookDetailsOverride
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.StoredBookOverride
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.base.BookEditKey
import com.retro99.server.api.ServerRegistry
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [BookOverridesRepository::class])
internal class BookOverridesDataRepository(
    @Provided private val database: BookOverridesDatabase,
    @Provided private val servers: ServerRegistry,
) : BookOverridesRepository {

    override suspend fun get(serverId: String, bookUuid: String): StoredBookOverride? {
        val key = servers.editKey(serverId, bookUuid)
        return database.observeOverrides().first().firstOrNull { it.key == key }
            ?.let { row ->
                StoredBookOverride(
                    BookDetailsOverride(row.title, row.authors, row.seriesName, row.seriesNumber, row.description),
                    hasCover = row.hasCover,
                )
            }
    }

    override suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit) {
        database.saveOverride(
            BookOverrideEntity(
                key = servers.editKey(serverId, bookUuid),
                title = override.title,
                authors = override.authors,
                seriesName = override.seriesName,
                seriesNumber = override.seriesNumber,
                description = override.description,
            ),
            when (cover) {
                CoverEdit.Keep -> CoverChange.Keep
                CoverEdit.Original -> CoverChange.Remove
                is CoverEdit.Picked -> CoverChange.Set(OverrideCover(cover.cover.bytes, cover.cover.mediaType))
            },
        )
    }

    override suspend fun reset(serverId: String, bookUuid: String) = database.deleteOverride(servers.editKey(serverId, bookUuid))
}

/** The key [serverId]'s book [bookUuid] is edited under: its copy key, the same on every device (R6). */
internal suspend fun ServerRegistry.editKey(serverId: String, bookUuid: String): String =
    BookEditKey.of(runCatching { getServer(serverId) }.getOrNull()?.type, serverId, bookUuid)

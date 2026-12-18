package com.retro99.books.data

import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookDetailsOverride
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.bookDetailsOverride
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerCoverUpload
import com.retro99.server.api.ServerRegistry
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [ServerBookDetailsRepository::class])
internal class ServerBookDetailsDataRepository(
    @Provided private val repositories: AuthenticatedRepositoryProvider,
    @Provided private val overrides: BookOverridesDatabase,
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val servers: ServerRegistry,
) : ServerBookDetailsRepository {

    override suspend fun permission(serverId: String): DetailsEditPermission =
        repositories.getOriginalBooksRepository(serverId)?.detailsEditPermission() ?: DetailsEditPermission.Unknown

    override suspend fun save(
        serverId: String,
        bookUuid: String,
        original: BookDetailsFields,
        edited: BookDetailsFields,
        cover: CoverEdit,
    ): ServerSaveFailure? {
        val upload = when (cover) {
            is CoverEdit.Picked -> OverrideCover(cover.cover.bytes, cover.cover.mediaType)
            // The cover this device's old edit shows is part of what the form keeps.
            CoverEdit.Keep -> overrides.getCover(servers.editKey(serverId, bookUuid))
            CoverEdit.Original -> null
        }
        return write(serverId, bookUuid, serverEdit(bookDetailsOverride(original, edited), upload))
    }

    override suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure? {
        val key = servers.editKey(serverId, bookUuid)
        val row = overrides.observeOverrides().first().firstOrNull { it.key == key } ?: return null
        val details = BookDetailsOverride(row.title, row.authors, row.seriesName, row.seriesNumber, row.description)
        val cover = if (row.hasCover) overrides.getCover(key) else null
        return write(serverId, bookUuid, serverEdit(details, cover))
    }

    private suspend fun write(serverId: String, bookUuid: String, edit: ServerBookDetailsEdit): ServerSaveFailure? {
        val repository = repositories.getOriginalBooksRepository(serverId) ?: return ServerSaveFailure.Offline
        if (edit != ServerBookDetailsEdit()) {
            // Through the provider's wrapper: on success it tells open book screens to read again.
            val saver = repositories.getBooksRepository(serverId) ?: repository
            val error = saver.saveDetails(bookUuid, edit).getError()
            if (error != null) return if (error is AppError.NetworkError) ServerSaveFailure.Offline else ServerSaveFailure.Refused
        }
        // Saved: the server holds the edit now, so this device's copy of it goes.
        runCatching { overrides.deleteOverride(servers.editKey(serverId, bookUuid)) }
        // Refresh the cached book, so lists show the server's values. A failed refresh keeps the old cache.
        // A cache-backed book flow (Dropbox) follows cache writes and never completes: its first answer is enough.
        runCatching { repository.getBook(bookUuid).let { if (repository.answersFromCache) it.first() else it.collect {} } }
        return null
    }

    override fun isSendOfferDeclined(serverId: String, bookUuid: String): Boolean =
        "$serverId|$bookUuid" in declined()

    override fun declineSendOffer(serverId: String, bookUuid: String) {
        preferences.putObject(declinedKey(), (declined() + "$serverId|$bookUuid").distinct())
    }

    private fun declined(): List<String> = preferences.getObject<List<String>>(declinedKey()).orEmpty()

    private fun declinedKey() = PreferencesKey.UserScoped(
        userId = userRegistry.getActiveProfileIdOrDefault(),
        key = PreferencesKey.DeclinedSendEdits.name,
    )
}

/** An edit as the server takes it: only what changed, authors as a list, one series. */
internal fun serverEdit(details: BookDetailsOverride, cover: OverrideCover?) = ServerBookDetailsEdit(
    title = details.title,
    authors = details.authors?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() },
    series = details.seriesName?.let { name ->
        if (name.isBlank()) emptyList() else listOf(ServerBookSeries(id = null, name = name, sequence = details.seriesNumber?.toFloatOrNull()))
    },
    description = details.description,
    cover = cover?.let { ServerCoverUpload(it.bytes, it.mediaType) },
)

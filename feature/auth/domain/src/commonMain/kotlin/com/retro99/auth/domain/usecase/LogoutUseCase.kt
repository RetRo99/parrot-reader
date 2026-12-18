package com.retro99.auth.domain.usecase

import com.github.michaelbull.result.Ok
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.ServerType
import com.retro99.database.api.DatabaseCleaner
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PositionChoiceKeys
import com.retro99.server.api.ServerRegistry
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class LogoutUseCase(
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val databaseCleaner: DatabaseCleaner,
    @Provided private val preferences: Preferences,
    @Provided private val bulkCloudLogout: BulkCloudLogout? = null,
) {
    /**
     * Logout from a specific server: its copies stop and go first, while its sign-in still
     * exists, as in [logoutAll]; copies that use other servers go on.
     * @param serverId The server to logout from.
     */
    suspend operator fun invoke(serverId: String): CompletableResult {
        try {
            databaseCleaner.clearDataForServer(serverId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Signing out must still work when a copy's staged file cannot be deleted.
        }
        PositionChoiceKeys.clear(preferences, serverId)
        serverRegistry.clearCredentials(serverId)
        return Ok(Unit)
    }

    /**
     * Logout from all remote servers (excludes local server). A catalogue stays registered;
     * one that had account details loses them, its unfinished downloads and its saved pages.
     */
    suspend fun logoutAll(
        confirmed: BulkLogoutTarget? = null,
        beforeClearingCredentials: suspend () -> Unit = {},
    ): CompletableResult {
        suspend fun clear() {
            beforeClearingCredentials()
            clearRemoteServers()
        }
        val scoped = bulkCloudLogout
        if (scoped == null) {
            check(confirmed == null)
            clear()
        } else {
            scoped.finish(confirmed, ::clear)
        }
        return Ok(Unit)
    }

    private suspend fun clearRemoteServers() {
        // The same for every profile, with or without a catalogue. The cleaner does not know
        // where a library book came from: a catalogue download and a picked file lose the
        // same things. It leaves the catalogue tables and the import journal alone.
        // First, so copies stop while their sign-ins still exist and a failed sign-out below
        // (Parrot Cloud offline) cannot leave them running.
        databaseCleaner.clearAllData()
        PositionChoiceKeys.clear(preferences)

        // Get all servers and clear credentials only for non-local servers
        val servers = serverRegistry.getAllServers()
        servers
            .filter { it.type != ServerType.Local }
            .forEach { server ->
                serverRegistry.clearCredentials(server.id)
            }
    }
}

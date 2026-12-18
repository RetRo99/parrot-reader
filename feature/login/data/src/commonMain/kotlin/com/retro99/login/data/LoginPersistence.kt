package com.retro99.login.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.DuplicateServerException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Persists a server only as authenticated after its credentials have been stored. */
internal suspend fun persistLoginCredentials(
    credentials: ServerCredentials,
    addServer: suspend () -> ServerConfig,
    saveCredentials: suspend (ServerCredentials) -> Unit,
    removeServer: suspend (String) -> Unit,
    existingServerId: String? = null,
): CompletableResult {
    var registeredServer: ServerConfig? = null
    return try {
        val serverId = existingServerId ?: addServer().also { registeredServer = it }.id
        saveCredentials(credentials.copy(serverId = serverId))
        Ok(Unit)
    } catch (cancellation: CancellationException) {
        registeredServer?.let { server ->
            withContext(NonCancellable) {
                runCatching { removeServer(server.id) }
            }
        }
        throw cancellation
    } catch (duplicate: DuplicateServerException) {
        // Refused before anything was saved, so there is nothing to roll back.
        Err(AppError.AuthError(duplicate.message, duplicateOfServerId = duplicate.existingServerId))
    } catch (failure: Throwable) {
        val rollbackFailed = registeredServer?.let { server ->
            try {
                removeServer(server.id)
                false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                true
            }
        } ?: false
        Err(
            AppError.DatabaseError(
                throwable = LoginPersistenceException(failure),
                table = if (rollbackFailed) "server_registry_rollback" else "server_registry",
            ),
        )
    }
}

/**
 * Keeps the installation ids a sign-in returned on an entry that was already there, so entries
 * added before they were kept are recognised by them too. Never fails the sign-in.
 */
internal suspend fun backfillInstanceIds(
    instanceIds: List<String>,
    getServer: suspend () -> ServerConfig?,
    updateServer: suspend (ServerConfig) -> Unit,
) {
    if (instanceIds.isEmpty()) return
    val server = getServer() ?: return
    if (server.instanceIds == instanceIds) return
    try {
        updateServer(server.copy(instanceIds = instanceIds))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        // The sign-in is saved; the ids come again with the next one.
    }
}

private class LoginPersistenceException(cause: Throwable) :
    Exception("Login could not be saved on this device. Please retry.", cause)

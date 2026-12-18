package com.retro99.server.dropbox

import com.retro99.base.result.AppError
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.network.implementation.HttpClientProvider
import com.retro99.server.api.ServerRegistry
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * One [DropboxLibrary] per saved Dropbox server, built from the stored refresh token (the only
 * secret kept) and the account id the server was added under. A new token (a reconnect) builds it again.
 */
@Single(binds = [DropboxLibraries::class, DropboxAccessTokens::class])
class DropboxLibraries(
    @Provided private val registry: ServerRegistry,
    @Provided private val httpClients: HttpClientProvider,
    @Provided private val configuration: DropboxConfiguration,
    @Provided private val files: DropboxFilesDatabase,
    @Provided private val cache: DropboxBookCache,
    @Provided private val states: DropboxStateStore,
    @Provided private val device: DropboxDevice,
    @Provided private val network: DropboxNetwork,
    @Provided private val storage: DropboxTokenStorage,
) : DropboxAccessTokens {
    private class Entry(val stored: String, val tokens: DropboxTokens, val api: DropboxApi, val library: DropboxLibrary)

    private val mutex = Mutex()
    private val entries = mutableMapOf<String, Entry>()
    private val http: HttpClient by lazy { httpClients.provide() }

    /** Null when the server is gone, is not a Dropbox one or holds no refresh token. */
    suspend fun library(serverId: String): DropboxLibrary? = entry(serverId)?.library

    /** The folders under [path] for the picker; null when the server has no usable Dropbox sign-in. */
    suspend fun folders(serverId: String, path: String): List<DropboxFolder>? = library(serverId)?.folders(path)

    override suspend fun accessToken(serverId: String): String? = try {
        entry(serverId)?.tokens?.accessToken()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Ends the sign-in at Dropbox (the refresh token with it). Best effort: false when it could not. */
    suspend fun revoke(serverId: String): Boolean = try {
        entry(serverId)?.api?.revokeToken() != null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** A reconnect (a new token for the same account) clears the flag so the shelf follows Dropbox again. */
    suspend fun reconnected(serverId: String) {
        states.update(serverId) { it.copy(needsReconnect = false) }
    }

    /** Whether this server's token can write, as far as is known (the Dropbox screens and the sheet's offer). */
    suspend fun writeState(serverId: String): DropboxServerState = states.get(serverId)

    suspend fun wroteScope(serverId: String, granted: Boolean?) = states.noteWriteScope(serverId, granted)

    /** Runs a read call on this server's API. Never touches the needs-write flag: only a write says anything about it. */
    suspend fun <T> reading(serverId: String, block: suspend (DropboxApi) -> T): T {
        val api = entry(serverId)?.api ?: throw DropboxException.ReconnectRequired()
        return block(api)
    }

    /** Runs a write call on this server's API; a missing_scope answer sets needs-write. */
    suspend fun <T> writing(serverId: String, block: suspend (DropboxApi) -> T): T {
        val api = entry(serverId)?.api ?: throw DropboxException.ReconnectRequired()
        return states.markingMissingScope(serverId) { block(api) }
    }

    private suspend fun entry(serverId: String): Entry? = mutex.withLock {
        val config = registry.getServer(serverId)?.takeIf { it.type == com.retro99.base.server.ServerType.Dropbox } ?: return null
        val account = config.instanceIds.firstOrNull() ?: return null
        val stored = registry.getCredentials(serverId)?.refreshToken?.takeIf { it.isNotBlank() } ?: return null
        entries[serverId]?.takeIf { it.stored == stored }?.let { return it }
        val refresh = storage.open(stored)?.takeIf { it.isNotBlank() }
        if (refresh == null) {
            // Sealed by another browser, or its key is gone: the shelf offers Reconnect, as for an expired sign-in.
            states.update(serverId) { it.copy(needsReconnect = true) }
            return null
        }
        val clock = { Clock.System.now().toEpochMilliseconds() }
        val tokens = DropboxTokens(DropboxOAuth(configuration, http), refresh)
        val api = DropboxApi(configuration, tokens, http)
        Entry(stored, tokens, api, DropboxLibrary(serverId, account, api, files, cache, states, device, network = network, nowMs = clock)).also { entries[serverId] = it }
    }
}

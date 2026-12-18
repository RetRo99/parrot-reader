package com.retro99.server.dropbox

import kotlin.coroutines.cancellation.CancellationException

sealed interface DropboxFolders {
    class Loaded(val folders: List<DropboxFolder>) : DropboxFolders
    /** Dropbox no longer accepts the sign-in; the server is marked so the shelf and Settings say so too. */
    data object Reconnect : DropboxFolders
    data object Failed : DropboxFolders
}

/** The picker's folder list. [DropboxLibraries.folders] throws; the screen needs a state, not an exception. */
class DropboxPickerSource(
    private val library: suspend (String) -> DropboxLibrary?,
    private val states: DropboxStateStore,
) {
    suspend fun list(serverId: String, path: String): DropboxFolders = try {
        val lib = library(serverId) ?: return DropboxFolders.Reconnect
        DropboxFolders.Loaded(lib.folders(path))
    } catch (e: CancellationException) {
        throw e
    } catch (_: DropboxException.ReconnectRequired) {
        states.update(serverId) { it.copy(needsReconnect = true) }
        DropboxFolders.Reconnect
    } catch (_: DropboxException) {
        DropboxFolders.Failed
    }
}

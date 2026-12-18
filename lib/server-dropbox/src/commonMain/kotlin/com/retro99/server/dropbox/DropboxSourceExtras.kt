package com.retro99.server.dropbox

import kotlin.random.Random
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import com.retro99.server.api.SourceExtras
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * What a Dropbox library adds to its Parrot Cloud definition (audit item 24): "linked" is the definition itself, the chosen folder rides
 * in it. The refresh token never does (Dropbox consent is per device): a phone that takes the definition marks it "needs reconnecting",
 * so the card offers Reconnect, one tap, and the folder is scanned once it is signed in.
 */
@Single(binds = [SourceExtras::class])
class DropboxSourceExtras(@Provided private val states: DropboxStateStore) : SourceExtras {
    override val type = ServerType.Dropbox

    override suspend fun read(server: ServerConfig): JsonObject? = portableFolder(states.get(server.id))

    private fun portableFolder(state: DropboxServerState): JsonObject? {
        val path = state.folderPath ?: return null
        return JsonObject(buildMap {
            put("folderPath", JsonPrimitive(path))
            state.folderName?.let { put("folderName", JsonPrimitive(it)) }
        })
    }

    override suspend fun adopted(server: ServerConfig, extras: JsonObject?, signedIn: Boolean) {
        states.update(server.id) { it.withPulledFolder(extras, signedIn) }
    }

    override suspend fun adoptedIfHeld(
        server: ServerConfig,
        extras: JsonObject?,
        signedIn: Boolean,
        held: JsonObject?,
        saveServer: suspend () -> Boolean,
    ): Boolean = states.updateIf(server.id) { state ->
        // Folder choice and registry update are decided before releasing the same folder lock.
        if (portableFolder(state) != held || !saveServer()) null
        else state.withPulledFolder(extras, signedIn)
    }

    private fun DropboxServerState.withPulledFolder(extras: JsonObject?, signedIn: Boolean): DropboxServerState {
        val path = (extras?.get("folderPath") as? JsonPrimitive)?.contentOrNull
        val name = (extras?.get("folderName") as? JsonPrimitive)?.contentOrNull
        val folder = if (path == null || path == folderPath) this else {
            // Another folder: the scan lists everything again, as a change of folder here does.
            copy(folderPath = path, folderName = name, cursor = null, firstScanDone = false, rescan = true, folderMissing = false, folderEpoch = Random.nextLong())
        }
        return if (signedIn || folder.needsReconnect) folder else folder.copy(needsReconnect = true)
    }
}

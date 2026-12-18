package com.retro99.base

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.server.ServerType

/**
 * The key of a book's edited details (R6): the book's copy key (`library:<id>`,
 * `storyteller:<uuid>`, `audiobookshelf:<itemId>`, as `CopyKey.value`), the same on every device,
 * so edits sync through Parrot Cloud. A book from any other source gets a `device:` key that
 * never leaves this device.
 */
object BookEditKey {
    private const val DEVICE_PREFIX = "device:"

    fun of(serverType: ServerType?, serverId: String, bookUuid: String): String = when {
        serverId == LOCAL_SERVER_ID || serverId == PARROT_CLOUD_SERVER_ID ||
            serverType == ServerType.Local || serverType == ServerType.ParrotCloud -> "library:$bookUuid"
        serverType == ServerType.Storyteller -> "storyteller:$bookUuid"
        serverType == ServerType.Audiobookshelf -> "audiobookshelf:$bookUuid"
        else -> device(serverId, bookUuid)
    }

    /** The key an edit gets when its book's source is unknown (also what migration 57 gives such rows). */
    fun device(serverId: String, bookUuid: String): String = "$DEVICE_PREFIX$serverId:$bookUuid"

    fun syncs(key: String): Boolean = !key.startsWith(DEVICE_PREFIX) && ':' in key

    /** The book uuid in [key]: everything after the source (and, for a device key, the server id). */
    fun bookUuid(key: String): String =
        if (key.startsWith(DEVICE_PREFIX)) key.removePrefix(DEVICE_PREFIX).substringAfter(':') else key.substringAfter(':')
}

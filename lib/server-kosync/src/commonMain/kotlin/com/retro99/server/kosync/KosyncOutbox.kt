package com.retro99.server.kosync

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.SyncJson
import com.retro99.server.api.toServerPosition
import kotlinx.serialization.encodeToString

/** The queued row for one kosync account: the stored place in the shape every `reading_position` row has. */
internal fun PositionEntity.toKosyncOutboxEntry(accountId: String): SyncOutboxEntry = SyncOutboxEntry.new(
    entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
    entityId = bookUuid,
    operation = SyncOutboxEntry.OPERATION_UPSERT,
    payload = SyncJson.encodeToString(
        LocalReadingPositionMutation(
            bookUuid = bookUuid,
            position = toServerPosition(),
            sourceDevice = sourceDeviceId?.let { id -> SourceDeviceIdentity(id = id, name = deviceName) },
        ),
    ),
    cloudUserId = accountId,
    localGeneration = localGeneration,
)

/** The person's own ebook or PDF reading: not an audiobook place, and not one that came from a server or a restore. */
internal fun PositionEntity.isOwnEbookPlace(): Boolean =
    (origin == PositionEntity.ORIGIN_USER || origin == PositionEntity.ORIGIN_MANUAL) && locatorHref != null

/**
 * A row that replaces a held one (its server wanted a wait: a refused login, a server that is down) carries the hold over, or
 * the next close would ask the server again at once. Only a hold still in the future counts.
 */
internal fun SyncOutboxEntry.keepingHoldOf(queued: List<SyncOutboxEntry>): SyncOutboxEntry {
    val now = kotlin.time.Clock.System.now().toString()
    val held = queued.filter { it.entityType == entityType && it.entityId == entityId && (it.nextAttemptAt ?: "") > now }
        .maxByOrNull { it.nextAttemptAt.orEmpty() } ?: return this
    return copy(attemptCount = held.attemptCount, nextAttemptAt = held.nextAttemptAt, lastError = held.lastError)
}

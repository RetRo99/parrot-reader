package com.retro99.server.api

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import kotlinx.serialization.Serializable

/** A stored position as a [ServerPosition]. The database keeps no server id: callers say it. */
fun PositionEntity.toServerPosition(
    bookUuid: String = this.bookUuid,
    serverId: String = "",
): ServerPosition = ServerPosition(
    bookUuid = bookUuid,
    serverId = serverId,
    libraryBookId = libraryBookId,
    timestamp = timestamp,
    createdAt = createdAt,
    updatedAt = updatedAt,
    locatorHref = locatorHref,
    locatorType = locatorType,
    locatorTitle = locatorTitle,
    locatorTarget = locatorTarget,
    cssSelector = cssSelector,
    audioTimestampMs = audioTimestampMs,
    chapterIndex = chapterIndex,
    progression = progression,
    totalChapters = totalChapters,
    totalDurationMs = totalDurationMs,
    totalProgression = totalProgression,
    bookTimeMs = bookTimeMs,
    ebookLocationRaw = ebookLocationRaw,
    position = position,
    remoteRevision = remoteRevision,
    origin = PositionOrigin.fromValue(origin),
    observedAt = observedAt,
    textAnchor = TextAnchor.fromJson(textAnchor),
    deviceName = deviceName,
    sourceDeviceId = sourceDeviceId,
    localGeneration = localGeneration,
)

/** This position as a row to store, with the stored revision and generation it goes with. */
fun ServerPosition.toPositionEntity(
    remoteRevision: Long?,
    localGeneration: Long = 0L,
): PositionRecord = PositionRecord(
    bookUuid = bookUuid,
    libraryBookId = libraryBookId,
    localGeneration = localGeneration,
    remoteRevision = remoteRevision,
    timestamp = timestamp,
    createdAt = createdAt,
    updatedAt = updatedAt,
    locatorHref = locatorHref,
    locatorType = locatorType,
    locatorTitle = locatorTitle,
    locatorTarget = locatorTarget,
    cssSelector = cssSelector,
    audioTimestampMs = audioTimestampMs,
    chapterIndex = chapterIndex,
    progression = progression,
    totalChapters = totalChapters,
    totalDurationMs = totalDurationMs,
    totalProgression = totalProgression,
    bookTimeMs = bookTimeMs,
    ebookLocationRaw = ebookLocationRaw,
    position = position,
    origin = origin.value,
    observedAt = observedAt,
    textAnchor = textAnchor?.toJson(),
    sourceDeviceId = sourceDeviceId,
    deviceName = deviceName,
)

/**
 * The `reading_position` outbox payload of local and server reading. Its field names are
 * stored in queued rows and read by Parrot Cloud's outbox mapper: never rename them.
 */
@Serializable
data class LocalReadingPositionMutation(
    val bookUuid: String,
    val position: ServerPosition,
    val sourceDevice: SourceDeviceIdentity? = null,
)

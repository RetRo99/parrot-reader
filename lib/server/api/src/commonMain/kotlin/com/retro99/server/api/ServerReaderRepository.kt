package com.retro99.server.api

import com.github.michaelbull.result.fold
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Server-aware reader repository interface for reading progress.
 * Each server type implements this with its own API and local caching strategy.
 *
 * This interface owns both local and remote position data:
 * - Remote operations sync with the server (Storyteller, etc.)
 * - Local operations manage the local cache
 * - Combined operations coordinate between local and remote
 */
interface ServerReaderRepository {
    /**
     * The server ID this repository is associated with.
     */
    val serverId: String

    // ==================== Read Operations ====================

    /**
     * Gets the reading position for a book.
     * Uses remote-first with local cache fallback strategy.
     *
     * @param bookUuid The UUID of the book
     * @return The position (preferring remote, falling back to local cache)
     */
    suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?>

    /**
     * Gets the locally cached reading position for a book.
     *
     * @param bookUuid The UUID of the book
     * @return The local position or null if not cached
     */
    suspend fun getLocalPosition(bookUuid: String): AppResult<ServerPosition?>

    /**
     * Saves the reading position only to local cache, without syncing to remote.
     * Used when accepting a remote position to avoid re-posting it to the server.
     *
     * @param position The position to save locally
     */
    suspend fun saveLocalPosition(position: ServerPosition): CompletableResult

    /**
     * Commits the local position and durable delivery intent together.
     * Remote delivery is performed later by the shared sync destination.
     */
    suspend fun saveLocalPositionWithSync(
        bookUuid: String,
        position: ServerPosition,
    ): CompletableResult

    // ==================== Remote-only Operations ====================

    /**
     * Gets the reading position for a book directly from the remote server.
     * Does not use or update the local cache.
     *
     * @param bookUuid The UUID of the book
     * @return The position from the server, or null if not found
     */
    suspend fun getRemotePosition(bookUuid: String): AppResult<ServerPosition?>

    /**
     * [getRemotePosition] for many books. A book is in the map when its answer is known: its position, or
     * null when the server has none. A book whose fetch failed is left out. The default asks per book;
     * a server that returns every position in one request overrides it.
     */
    suspend fun getRemotePositions(bookUuids: Collection<String>): Map<String, ServerPosition?> = coroutineScope {
        bookUuids.map { uuid -> async { uuid to getRemotePosition(uuid) } }.awaitAll()
            .mapNotNull { (uuid, result) -> result.fold(success = { position -> uuid to position }, failure = { null }) }
            .toMap()
    }
}

/**
 * A reading position associated with a specific server.
 * This is a server-agnostic representation that each server implementation
 * converts to/from its own API format.
 */
@Serializable
data class ServerPosition(
    val bookUuid: String,
    val serverId: String,
    val libraryBookId: String? = null,
    val timestamp: Long?,
    val createdAt: String?,
    val updatedAt: String?,
    // Locator fields
    val locatorHref: String?,
    val locatorType: String?,
    val locatorTitle: String?,
    val locatorTarget: Int?,
    // Location fields
    val audioTimestampMs: Long?,
    val chapterIndex: Int?,
    val progression: Double?,
    val totalChapters: Int?,
    val totalDurationMs: Long?,
    val totalProgression: Double?,
    val position: Int?,
    val cssSelector: String? = null,
    val remoteRevision: Long? = null,
    /**
     * Audiobooks: time from the start of the book. [audioTimestampMs] and [chapterIndex] are the
     * offset in the current file and its index; [totalDurationMs] and [totalProgression] are
     * whole-book. Null when the files' lengths aren't known.
     */
    val bookTimeMs: Long? = null,
    // Local-only fields. @Transient keeps them out of every payload sent to a server.
    @Transient
    val origin: PositionOrigin = PositionOrigin.User,
    /** When the reading happened, which isn't necessarily when it was saved. */
    @Transient
    val observedAt: String? = null,
    @Transient
    val textAnchor: TextAnchor? = null,
    /**
     * Audiobookshelf's raw `ebookLocation` (a CFI or a JSON locator), kept so a push writes
     * the same shape back. Read from storage when pushing, so never part of a payload.
     */
    @Transient
    val ebookLocationRaw: String? = null,
    @Transient
    val deviceName: String? = null,
    @Transient
    val sourceDeviceId: String? = null,
    @Transient
    val localGeneration: Long = 0L,
)

/** A persistent, installation-scoped identity used only to label reading-position metadata. */
@Serializable
data class SourceDeviceIdentity(
    val id: String,
    val name: String? = null,
)

fun interface InstallationDeviceIdentity {
    /** Returns the locally persisted UUID and the current display-only platform/model label. */
    fun getOrCreate(): SourceDeviceIdentity

    /**
     * What this device calls itself in position wording: "This phone", "This iPhone" or
     * "This tablet"; "This device" when the platform can't say more. Companion to
     * [getOrCreate], whose label stays provenance ("Google Pixel 7") while this one is
     * spoken position ("This phone · 12 minutes ago").
     */
    fun selfReferenceName(): String = "This device"
}
